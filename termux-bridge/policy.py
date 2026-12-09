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

SHELL_META_RE = re.compile(r"[;&|`$><\n\r]")
SENSITIVE_PATH_FRAGMENTS = (
    ".ssh", ".gnupg", ".vole_secret", "bridge_token",
    "/proc/", "/sys/", "/etc/shadow", "/data/data/",
)
ALLOWED_NET_SCHEMES = frozenset({"http", "https"})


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
        return None  # unresolvable here; curl will fail on its own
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


def evaluate_command(raw_cmd: str, workspace_root: Path) -> PolicyDecision:
    cmd = raw_cmd.strip()
    if not cmd:
        return PolicyDecision(RiskTier.BLOCKED, "empty command")
    if len(cmd) > 2048:
        return PolicyDecision(RiskTier.BLOCKED, "command exceeds 2048-char cap")
    if SHELL_META_RE.search(cmd):
        return PolicyDecision(
            RiskTier.BLOCKED,
            "shell metacharacters (;, &, |, `, $, >, <, newline) are blocked; pass a single argv command",
        )

    try:
        argv = tuple(shlex.split(cmd))
    except ValueError as exc:
        return PolicyDecision(RiskTier.BLOCKED, f"malformed shell quoting: {exc}")
    if not argv:
        return PolicyDecision(RiskTier.BLOCKED, "empty argv")

    exe = os.path.basename(argv[0])
    if exe in HARD_BLOCKED_BINS:
        return PolicyDecision(RiskTier.BLOCKED, f"binary '{exe}' is permanently blocked")

    if _contains_sensitive_target(argv[1:]):
        return PolicyDecision(RiskTier.BLOCKED, "command references a protected secret or system path")

    # Enforce the workspace jail on every path-like argument. Resolving each one follows
    # symlinks at any depth (e.g. "link/passwd" where link -> /etc), not just the last part.
    for arg in argv[1:]:
        if "://" in arg:
            continue
        if arg.startswith("-"):
            # --file=/etc/passwd style flags carry a path after the "="
            if "=" not in arg:
                continue
            arg = arg.split("=", 1)[1]
            if not arg:
                continue
        expanded = os.path.expanduser(arg) if arg.startswith("~") else arg
        try:
            resolve_jailed_path(expanded, workspace_root)
        except (PermissionError, OSError, RuntimeError, ValueError):
            return PolicyDecision(RiskTier.BLOCKED, f"argument escapes workspace jail: {arg}")

    if exe == "find" and any(flag in argv[1:] for flag in ("-exec", "-execdir", "-delete", "-ok")):
        return PolicyDecision(RiskTier.BLOCKED, "find -exec/-delete is blocked")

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
                target = arg
                if not arg.startswith("-") and "://" not in arg:
                    # curl/wget treat a bare "host/path" as http://host/path
                    target = f"http://{arg}"
                ssrf_err = _is_blocked_ssrf_url(target)
                if ssrf_err:
                    return PolicyDecision(RiskTier.BLOCKED, ssrf_err)
        return PolicyDecision(RiskTier.CONFIRM, f"command '{exe}' requires human approval", argv)

    return PolicyDecision(RiskTier.BLOCKED, f"binary '{exe}' is not in the allowlist")
