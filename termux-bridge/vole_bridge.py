#!/usr/bin/env python3
"""Vole Termux Bridge — hardened loopback-only local agent execution daemon.

Zero external dependencies (Python 3.11 stdlib only).
Binds strictly to 127.0.0.1 with HMAC-SHA256 + timestamp + nonce replay protection.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import secrets
import shutil
import signal
import subprocess
import sys
import threading
import time
from collections import OrderedDict
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

from policy import RiskTier, evaluate_command, resolve_jailed_path

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8765
MAX_BODY_BYTES = 128 * 1024
MAX_OUTPUT_CHARS = 12_000
MAX_TIMEOUT_SEC = 30
TIMESTAMP_SKEW_SEC = 60
NONCE_TTL_SEC = TIMESTAMP_SKEW_SEC * 2 + 10  # Covers full [-60, +60] skew window
MAX_NONCES = 2048


class NonceCache:
    """Thread-safe bounded replay cache with TTL eviction."""

    def __init__(self, ttl_sec: int = NONCE_TTL_SEC, max_size: int = MAX_NONCES) -> None:
        self._ttl = ttl_sec
        self._max_size = max_size
        self._lock = threading.Lock()
        self._seen: OrderedDict[str, float] = OrderedDict()

    def check_and_record(self, nonce: str, now: float | None = None) -> bool:
        if not nonce or len(nonce) < 16 or len(nonce) > 128:
            return False
        ts = time.time() if now is None else now
        with self._lock:
            cutoff = ts - self._ttl
            while self._seen:
                oldest_key, oldest_ts = next(iter(self._seen.items()))
                if oldest_ts >= cutoff:
                    break
                self._seen.popitem(last=False)

            if nonce in self._seen:
                return False
            if len(self._seen) >= self._max_size:
                self._seen.popitem(last=False)
            self._seen[nonce] = ts
            return True


def sign_request(secret: str, method: str, path: str, timestamp: str, nonce: str, body: bytes) -> str:
    body_hash = hashlib.sha256(body).hexdigest()
    canonical = f"{method.upper()}\n{path}\n{timestamp}\n{nonce}\n{body_hash}".encode("utf-8")
    return hmac.new(secret.encode("utf-8"), canonical, hashlib.sha256).hexdigest()


def verify_signature(
    secret: str,
    method: str,
    path: str,
    timestamp: str,
    nonce: str,
    signature: str,
    body: bytes,
    nonce_cache: NonceCache,
    now: float | None = None,
) -> tuple[bool, str]:
    if not timestamp or not nonce or not signature:
        return False, "missing auth headers"
    try:
        req_ts = int(timestamp)
    except ValueError:
        return False, "invalid timestamp"

    cur = time.time() if now is None else now
    if abs(cur - req_ts) > TIMESTAMP_SKEW_SEC:
        return False, "timestamp outside allowed skew window"

    expected = sign_request(secret, method, path, timestamp, nonce, body)
    if not hmac.compare_digest(expected, signature.strip().lower()):
        return False, "invalid HMAC signature"

    if not nonce_cache.check_and_record(nonce, now=cur):
        return False, "replayed or invalid nonce"

    return True, "ok"


def truncate_output(text: str, limit: int = MAX_OUTPUT_CHARS) -> str:
    if len(text) <= limit:
        return text
    head = text[: int(limit * 0.7)]
    tail = text[-int(limit * 0.25):]
    dropped = len(text) - len(head) - len(tail)
    return f"{head}\n...[truncated {dropped} chars to preserve LLM quota]...\n{tail}"


def _safe_int(value: Any, default: int) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _kill_process_group(proc: subprocess.Popen[str]) -> None:
    try:
        os.killpg(proc.pid, signal.SIGKILL)
    except OSError:
        try:
            proc.kill()
        except OSError:
            pass


class BridgeRuntime:
    def __init__(self, workspace_root: Path, secret: str) -> None:
        self.workspace_root = workspace_root.resolve()
        self.workspace_root.mkdir(parents=True, exist_ok=True)
        self.secret = secret
        self.nonces = NonceCache()
        self.kill_event = threading.Event()
        self._active_lock = threading.Lock()
        self._active_procs: set[subprocess.Popen[str]] = set()

    def trigger_kill_switch(self) -> int:
        self.kill_event.set()
        killed = 0
        with self._active_lock:
            for proc in list(self._active_procs):
                _kill_process_group(proc)
                killed += 1
            self._active_procs.clear()
        return killed

    def reset_kill_switch(self) -> None:
        self.kill_event.clear()

    def run_command(self, raw_cmd: str, approved: bool = False, timeout_sec: int = 15) -> dict[str, Any]:
        if self.kill_event.is_set():
            return {"ok": False, "error": "kill switch active; reset before running commands", "tier": "blocked"}

        decision = evaluate_command(raw_cmd, self.workspace_root)
        if decision.tier == RiskTier.BLOCKED:
            return {"ok": False, "error": decision.reason, "tier": decision.tier.value}
        if decision.tier == RiskTier.CONFIRM and not approved:
            return {
                "ok": False,
                "needs_approval": True,
                "tier": decision.tier.value,
                "reason": decision.reason,
                "argv": list(decision.argv),
            }

        clamped_timeout = max(1, min(_safe_int(timeout_sec, 15), MAX_TIMEOUT_SEC))
        trusted_path = os.environ.get("PATH", "/data/data/com.termux/files/usr/bin:/usr/bin:/bin")
        resolved_bin = shutil.which(decision.argv[0], path=trusted_path)
        if not resolved_bin:
            return {"ok": False, "error": f"binary not installed in Termux: {decision.argv[0]}", "tier": decision.tier.value}

        # Minimal scrubbed env so bridge secret never leaks into child processes.
        child_env = {
            "PATH": trusted_path,
            "HOME": str(self.workspace_root),
            "LANG": "en_US.UTF-8",
            "TERM": "dumb",
        }

        argv = [resolved_bin, *decision.argv[1:]]
        with self._active_lock:
            if self.kill_event.is_set():
                return {"ok": False, "error": "kill switch active; reset before running commands", "tier": "blocked"}
            try:
                proc = subprocess.Popen(
                    argv,
                    cwd=str(self.workspace_root),
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    text=True,
                    shell=False,
                    start_new_session=True,
                    env=child_env,
                )
                self._active_procs.add(proc)
            except FileNotFoundError:
                return {"ok": False, "error": f"binary not installed in Termux: {decision.argv[0]}", "tier": decision.tier.value}
            except (OSError, ValueError) as exc:
                return {"ok": False, "error": f"exec failed: {exc}", "tier": decision.tier.value}

        try:
            stdout, stderr = proc.communicate(timeout=clamped_timeout)
        except subprocess.TimeoutExpired:
            _kill_process_group(proc)
            stdout, stderr = proc.communicate()
            return {
                "ok": False,
                "error": f"timed out after {clamped_timeout}s",
                "exit_code": -1,
                "stdout": truncate_output(stdout),
                "stderr": truncate_output(stderr),
                "tier": decision.tier.value,
            }
        finally:
            with self._active_lock:
                self._active_procs.discard(proc)

        return {
            "ok": proc.returncode == 0,
            "exit_code": proc.returncode,
            "stdout": truncate_output(stdout),
            "stderr": truncate_output(stderr),
            "tier": decision.tier.value,
        }

    def run_batch(self, steps: list[dict[str, Any]], approved: bool = False) -> dict[str, Any]:
        """Execute a coalesced multi-step plan in one HTTP round-trip to conserve LLM quota."""
        if not isinstance(steps, list) or len(steps) == 0 or len(steps) > 12:
            return {"ok": False, "error": "batch must contain 1..12 steps"}

        results = []
        for idx, step in enumerate(steps):
            if not isinstance(step, dict):
                return {"ok": False, "halted_at": idx, "error": "each batch step must be an object", "results": results}
            cmd = str(step.get("command", ""))
            on_error = str(step.get("on_error", "stop"))
            timeout = _safe_int(step.get("timeout_sec"), 15)
            res = self.run_command(cmd, approved=approved, timeout_sec=timeout)
            res["step_index"] = idx
            results.append(res)
            if res.get("needs_approval"):
                return {"ok": False, "needs_approval": True, "halted_at": idx, "results": results}
            if not res.get("ok") and on_error == "stop":
                return {"ok": False, "halted_at": idx, "results": results}
        return {"ok": True, "results": results}

    def list_workspace_files(self, rel_dir: str = ".") -> dict[str, Any]:
        target = resolve_jailed_path(rel_dir, self.workspace_root)
        if not target.is_dir():
            return {"ok": False, "error": "not a directory"}
        entries = []
        for item in sorted(target.iterdir())[:200]:
            entries.append({
                "name": item.name,
                "is_dir": item.is_dir(),
                "size": item.stat().st_size if item.is_file() else 0,
            })
        return {"ok": True, "path": str(target.relative_to(self.workspace_root)), "entries": entries}

    def health(self) -> dict[str, Any]:
        return {
            "ok": True,
            "service": "vole-termux-bridge",
            "version": "1.0.0",
            "kill_switch": self.kill_event.is_set(),
            "termux_api_available": shutil.which("termux-battery-status") is not None,
            "workspace": str(self.workspace_root),
        }


def make_handler(runtime: BridgeRuntime) -> type[BaseHTTPRequestHandler]:
    class VoleHandler(BaseHTTPRequestHandler):
        server_version = "VoleBridge/1.0"
        sys_version = ""
        timeout = 10

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            # Avoid logging auth headers or payloads.
            return

        def _send_json(self, status: int, payload: dict[str, Any]) -> None:
            raw = json.dumps(payload, separators=(",", ":")).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(raw)

        def _read_and_auth(self, method: str) -> tuple[dict[str, Any] | None, bool]:
            # Reject non-loopback peers even if misconfigured upstream.
            if self.client_address[0] not in ("127.0.0.1", "::1"):
                self._send_json(HTTPStatus.FORBIDDEN, {"ok": False, "error": "loopback only"})
                return None, False

            try:
                length = int(self.headers.get("Content-Length", "0") or "0")
            except ValueError:
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "invalid content-length"})
                return None, False
            if length < 0 or length > MAX_BODY_BYTES:
                self._send_json(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, {"ok": False, "error": "payload too large"})
                return None, False
            body = self.rfile.read(length) if length > 0 else b""

            ok, reason = verify_signature(
                secret=runtime.secret,
                method=method,
                path=self.path,
                timestamp=self.headers.get("X-Vole-Timestamp", ""),
                nonce=self.headers.get("X-Vole-Nonce", ""),
                signature=self.headers.get("X-Vole-Signature", ""),
                body=body,
                nonce_cache=runtime.nonces,
            )
            if not ok:
                self._send_json(HTTPStatus.UNAUTHORIZED, {"ok": False, "error": reason})
                return None, False

            if not body:
                return {}, True
            try:
                parsed = json.loads(body.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "invalid json"})
                return None, False
            if not isinstance(parsed, dict):
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "json body must be an object"})
                return None, False
            return parsed, True

        def do_GET(self) -> None:  # noqa: N802
            _, authed = self._read_and_auth("GET")
            if not authed:
                return
            if self.path == "/v1/health":
                self._send_json(HTTPStatus.OK, runtime.health())
                return
            self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": "not found"})

        def do_POST(self) -> None:  # noqa: N802
            data, authed = self._read_and_auth("POST")
            if not authed or data is None:
                return

            if self.path == "/v1/exec":
                res = runtime.run_command(
                    raw_cmd=str(data.get("command", "")),
                    approved=(data.get("approved") is True),
                    timeout_sec=_safe_int(data.get("timeout_sec"), 15),
                )
                self._send_json(HTTPStatus.OK, res)
                return

            if self.path == "/v1/batch":
                res = runtime.run_batch(
                    steps=data.get("steps", []),
                    approved=(data.get("approved") is True),
                )
                self._send_json(HTTPStatus.OK, res)
                return

            if self.path == "/v1/files/list":
                try:
                    res = runtime.list_workspace_files(str(data.get("path", ".")))
                    self._send_json(HTTPStatus.OK, res)
                except (PermissionError, OSError) as exc:
                    self._send_json(HTTPStatus.FORBIDDEN, {"ok": False, "error": str(exc)})
                return

            if self.path == "/v1/kill":
                killed = runtime.trigger_kill_switch()
                self._send_json(HTTPStatus.OK, {"ok": True, "killed": killed, "kill_switch": True})
                return

            if self.path == "/v1/reset":
                runtime.reset_kill_switch()
                self._send_json(HTTPStatus.OK, {"ok": True, "kill_switch": False})
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": "not found"})

    return VoleHandler


def load_or_create_secret(secret_file: Path) -> str:
    if secret_file.exists():
        os.chmod(secret_file, 0o600)
        existing = secret_file.read_text(encoding="utf-8").strip()
        if len(existing) >= 32:
            return existing
    secret_file.parent.mkdir(parents=True, exist_ok=True)
    token = secrets.token_hex(32)
    fd = os.open(str(secret_file), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as fh:
        fh.write(token + "\n")
    return token


def main() -> int:
    data_dir = Path(os.environ.get("VOLE_DATA_DIR", Path.home() / ".vole")).resolve()
    workspace = Path(os.environ.get("VOLE_WORKSPACE", data_dir / "workspace")).resolve()
    port = int(os.environ.get("VOLE_PORT", str(DEFAULT_PORT)))

    secret = os.environ.get("VOLE_SECRET") or load_or_create_secret(data_dir / ".vole_secret")
    if len(secret) < 32:
        print("Error: VOLE_SECRET must be at least 32 characters.", file=sys.stderr)
        return 1
    runtime = BridgeRuntime(workspace_root=workspace, secret=secret)
    server = ThreadingHTTPServer((DEFAULT_HOST, port), make_handler(runtime))

    print(f"Vole Termux Bridge listening on http://{DEFAULT_HOST}:{port}", flush=True)
    print(f"Workspace jail: {workspace}", flush=True)
    print(f"Secret file: {data_dir / '.vole_secret'} (mode 0600)", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
