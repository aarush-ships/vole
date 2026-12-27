"""Command risk classification and path-jail enforcement for the Vole Termux bridge."""

from __future__ import annotations

import ipaddress
import os
import re
import shlex
import socket
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Sequence
from urllib.parse import urlparse


class RiskTier(str, Enum):
    SAFE = "safe"
    CONFIRM = "confirm"
    BLOCKED = "blocked"


@dataclass(frozen=True)
class PolicyDecision:
    tier: RiskTier
    reason: str
    argv: tuple[str, ...] = ()


READ_ONLY_BINS = frozenset({
    "ls", "pwd", "whoami", "uname", "date", "uptime", "df", "free",
    "cat", "head", "tail", "wc", "stat", "file", "du", "which",
    "grep", "rg", "find", "tree", "jq", "ps", "id",
})

SAFE_TERMUX_API = frozenset({
    "termux-battery-status",
    "termux-wifi-connectioninfo",
    "termux-volume",
    "termux-brightness",
})

# Read-only, but these can return OTPs, private messages or banking alerts,
# which would then be sent to the model provider. Always ask first.
SENSITIVE_READ_TERMUX_API = frozenset({
    "termux-clipboard-get",
    "termux-notification-list",
})

CONFIRM_TERMUX_API = frozenset({
    "termux-clipboard-set",
    "termux-notification",
    "termux-toast",
    "termux-tts-speak",
    "termux-torch",
    "termux-vibrate",
    "termux-sms-send",
    "termux-sms-list",
    "termux-contact-list",
    "termux-call-log",
    "termux-location",
    "termux-camera-photo",
    "termux-microphone-record",
    "termux-telephony-call",
    "termux-open-url",
    "termux-share",
})

CONFIRM_BINS = frozenset({
    "python", "python3", "node", "npm", "npx", "pip", "pip3",
    "git", "curl", "wget", "mkdir", "cp", "mv", "touch", "echo",
    "sed", "awk", "tar", "unzip", "zip", "sqlite3", "ffmpeg",
    "claude", "codex", "crush", "opencode", "grok",
})

HARD_BLOCKED_BINS = frozenset({
    "su", "sudo", "tsu", "doas", "rm", "dd", "mkfs", "fdisk",
    "chmod", "chown", "mount", "umount", "reboot", "shutdown",
    "iptables", "nc", "ncat", "netcat", "socat", "ssh", "scp",
    "telnet", "passwd", "killall", "ln",
})

SHELL_META_RE = re.compile(r"[;&|`$><\n\r\x00\u0085\u2028\u2029]")
CONTROL_CHAR_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")
SENSITIVE_PATH_FRAGMENTS = (
    ".ssh", ".gnupg", ".vole_secret", "bridge_token",
    "/proc/", "/sys/", "/etc/shadow", "/data/data/",
)
ALLOWED_NET_SCHEMES = frozenset({"http", "https"})

BLOCKED_FIND_FLAGS = frozenset({
    "-exec", "-execdir", "-delete", "-ok", "-okdir",
    "-fprint", "-fprintf", "-fprint0", "-fls",
    "-L", "-H", "-follow",
})
BLOCKED_RG_FLAGS = ("--pre", "--pre-glob", "-z", "--search-zip", "-L", "--follow")
BLOCKED_CURL_FILE_FLAGS = ("-K", "--config", "-T", "--upload-file")


def resolve_jailed_path(raw_path: str, workspace_root: Path) -> Path:
    root = workspace_root.resolve()
    candidate = Path(raw_path)
    target = (root / candidate).resolve() if not candidate.is_absolute() else candidate.resolve()
    try:
        target.relative_to(root)
    except ValueError as exc:
        raise PermissionError(f"path escapes workspace jail: {raw_path}") from exc
    return target


def _contains_sensitive_target(tokens: Sequence[str]) -> bool:
    for tok in tokens:
        lower = tok.lower()
        if any(frag in lower for frag in SENSITIVE_PATH_FRAGMENTS):
            return True
    return False


def _is_blocked_ssrf_url(raw_arg: str) -> str | None:
    parsed = urlparse(raw_arg)
    if not parsed.scheme:
        return None
    if parsed.scheme.lower() not in ALLOWED_NET_SCHEMES:
        return f"disallowed URL scheme '{parsed.scheme}'"

    host = (parsed.hostname or "").strip().lower().rstrip(".")
    if not host:
        return "missing URL host"
    if host in ("localhost", "localhost.localdomain") or host.endswith(".local"):
        return f"SSRF to local host '{host}' blocked"

    # Catch decimal/octal/hex/IPv6-mapped IP literals (e.g. 2130706433, 0x7f000001, ::ffff:127.0.0.1).
    try:
        ip_obj = ipaddress.ip_address(int(host, 0)) if host.isdigit() or host.startswith("0x") else ipaddress.ip_address(host)
        if ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_private or ip_obj.is_unspecified:
            return f"SSRF to internal IP '{ip_obj}' blocked"
        if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
            v4 = ip_obj.ipv4_mapped
            if v4.is_loopback or v4.is_link_local or v4.is_private or v4.is_unspecified:
                return f"SSRF to IPv4-mapped internal IP '{v4}' blocked"
    except ValueError:
        return _resolves_to_internal(host)
    return None


def _resolves_to_internal(host: str) -> str | None:
    """Catch hostnames like 127.0.0.1.nip.io that resolve to internal addresses."""
    try:
        infos = socket.getaddrinfo(host, None)
    except (OSError, UnicodeError):
        return None  # unresolvable hostnames cannot connect to loopback/LAN without DNS
    for info in infos:
        try:
            ip_obj = ipaddress.ip_address(info[4][0].split("%", 1)[0])
        except ValueError:
            continue
        if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
            ip_obj = ip_obj.ipv4_mapped
        if ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_private or ip_obj.is_unspecified:
            return f"SSRF: host '{host}' resolves to internal IP '{ip_obj}'"
    return None


def _extract_attached_path(flag: str) -> str | None:
    """Return any embedded path in short attached flags like -f/etc/passwd or -d@/etc/passwd."""
    if "@" in flag:
        return flag.split("@", 1)[1] or None
    for marker in ("/", "..", "~"):
        idx = flag.find(marker)
        if idx > 0:
            return flag[idx:]
    return None


def _has_short_flag(args: Sequence[str], letter: str) -> bool:
    """True when a short-flag cluster such as -rRn contains ``letter``."""
    return any(a.startswith("-") and not a.startswith("--") and letter in a[1:] for a in args)


def _symlink_or_write_flag(exe: str, args: Sequence[str]) -> str | None:
    """Read-only binaries must not follow symlinks out of the jail or write files.

    Short flags are checked inside clusters too, so ``grep -rR`` and ``tree -alo``
    are caught, not just the exact strings ``-R`` and ``-o``.
    """
    if exe == "grep":
        if _has_short_flag(args, "R") or "--dereference-recursive" in args:
            return "grep -R follows symlinks out of the workspace"
    elif exe == "tree":
        if _has_short_flag(args, "o") or any(a.startswith("--output") for a in args):
            return "tree -o writes a file; read-only commands cannot write"
        if _has_short_flag(args, "l") or _has_short_flag(args, "R") or "--follow" in args:
            return "tree -l/-R follows symlinks or writes files"
    elif exe in ("du", "ls"):
        if _has_short_flag(args, "L") or "--dereference" in args:
            return f"{exe} -L follows symlinks out of the workspace"
    return None


def evaluate_command(raw_cmd: str, workspace_root: Path) -> PolicyDecision:
    cmd = raw_cmd.strip()
    if not cmd:
        return PolicyDecision(RiskTier.BLOCKED, "empty command")
    if len(cmd) > 2048:
        return PolicyDecision(RiskTier.BLOCKED, "command exceeds 2048-char cap")
    if SHELL_META_RE.search(cmd) or CONTROL_CHAR_RE.search(cmd):
        return PolicyDecision(
            RiskTier.BLOCKED,
            "shell metacharacters or control bytes are blocked; pass a single argv command",
        )

    try:
        argv = tuple(shlex.split(cmd))
    except ValueError as exc:
        return PolicyDecision(RiskTier.BLOCKED, f"malformed shell quoting: {exc}")
    if not argv:
        return PolicyDecision(RiskTier.BLOCKED, "empty argv")

    if "/" in argv[0] or "\\" in argv[0]:
        return PolicyDecision(RiskTier.BLOCKED, "explicit binary paths are blocked; pass a bare binary name")

    exe = argv[0]
    if exe in HARD_BLOCKED_BINS:
        return PolicyDecision(RiskTier.BLOCKED, f"binary '{exe}' is permanently blocked")

    if _contains_sensitive_target(argv[1:]):
        return PolicyDecision(RiskTier.BLOCKED, "command references a protected secret or system path")

    is_net_bin = exe in ("curl", "wget", "git", "pip", "pip3", "npm", "npx", "python", "python3", "node")

    # Enforce the workspace jail on every path-like argument, including --flag=val and attached -f/path.
    for arg in argv[1:]:
        if "://" in arg:
            if not is_net_bin:
                return PolicyDecision(RiskTier.BLOCKED, f"URL argument not allowed for '{exe}'")
            url_candidate = arg.split("=", 1)[1] if arg.startswith("-") and "=" in arg else arg
            ssrf_err = _is_blocked_ssrf_url(url_candidate)
            if ssrf_err:
                return PolicyDecision(RiskTier.BLOCKED, ssrf_err)
            continue

        check_arg = arg
        if arg.startswith("-"):
            if "=" in arg:
                check_arg = arg.split("=", 1)[1]
                if not check_arg:
                    continue
            else:
                attached = _extract_attached_path(arg)
                if attached is None:
                    continue
                check_arg = attached

        if check_arg.startswith("@"):
            check_arg = check_arg[1:]
        expanded = os.path.expanduser(check_arg) if check_arg.startswith("~") else check_arg
        try:
            resolve_jailed_path(expanded, workspace_root)
        except (PermissionError, OSError, RuntimeError, ValueError):
            return PolicyDecision(RiskTier.BLOCKED, f"argument escapes workspace jail: {arg}")

    if exe == "find" and any(flag in BLOCKED_FIND_FLAGS for flag in argv[1:]):
        return PolicyDecision(RiskTier.BLOCKED, "find -exec/-delete/-ok/-L is blocked")

    if exe == "rg" and any(
        flag in BLOCKED_RG_FLAGS or flag.startswith("--pre=") or flag.startswith("--pre-glob=")
        or (flag.startswith("-") and not flag.startswith("--") and ("z" in flag[1:] or "L" in flag[1:]))
        for flag in argv[1:]
    ):
        return PolicyDecision(RiskTier.BLOCKED, "rg --pre/--follow/-z is blocked")

    flag_problem = _symlink_or_write_flag(exe, argv[1:])
    if flag_problem:
        return PolicyDecision(RiskTier.BLOCKED, flag_problem)

    if exe in SENSITIVE_READ_TERMUX_API:
        return PolicyDecision(RiskTier.CONFIRM, f"'{exe}' can expose OTPs or private messages; approval required", argv)

    if exe in SAFE_TERMUX_API:
        return PolicyDecision(RiskTier.SAFE, "read-only Termux:API query", argv)
    if exe in READ_ONLY_BINS:
        return PolicyDecision(RiskTier.SAFE, "read-only workspace inspection", argv)
    if exe in CONFIRM_TERMUX_API:
        return PolicyDecision(RiskTier.CONFIRM, f"Termux:API action '{exe}' requires approval", argv)

    if exe in CONFIRM_BINS:
        if exe in ("curl", "wget"):
            for arg in argv[1:]:
                if arg in ("-L", "--location", "--location-trusted") or (
                    exe == "curl" and arg.startswith("-") and not arg.startswith("--") and "L" in arg[1:]
                ) or (
                    exe == "wget" and arg.startswith("--max-redirect") and arg != "--max-redirect=0"
                ):
                    return PolicyDecision(RiskTier.BLOCKED, "HTTP redirects (-L/--location) disabled to prevent SSRF bypass")
                if exe == "curl" and (
                    arg in BLOCKED_CURL_FILE_FLAGS
                    or arg.startswith("-K")
                    or arg.startswith("-T")
                    or arg.startswith("--config=")
                    or arg.startswith("--upload-file=")
                ):
                    return PolicyDecision(RiskTier.BLOCKED, f"curl file flag '{arg}' is blocked")
                target = arg.split("=", 1)[1] if arg.startswith("--url=") else arg
                if not target.startswith("-") and "://" not in target:
                    # curl/wget treat a bare "host/path" as http://host/path
                    target = f"http://{target}"
                if not target.startswith("-"):
                    ssrf_err = _is_blocked_ssrf_url(target)
                    if ssrf_err:
                        return PolicyDecision(RiskTier.BLOCKED, ssrf_err)
            if exe == "wget" and "--max-redirect=0" not in argv[1:]:
                argv = (argv[0], "--max-redirect=0", *argv[1:])
        return PolicyDecision(RiskTier.CONFIRM, f"command '{exe}' requires human approval", argv)

    return PolicyDecision(RiskTier.BLOCKED, f"binary '{exe}' is not in the allowlist")
