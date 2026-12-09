"""Unit and live-server integration tests for Vole Termux Bridge."""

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

from policy import RiskTier, evaluate_command, resolve_jailed_path
from vole_bridge import BridgeRuntime, make_handler, sign_request


class BridgeUnitTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.ws = Path(self.tmp.name) / "workspace"
        self.ws.mkdir()
        (self.ws / "notes.txt").write_text("hello vole\n", encoding="utf-8")
        self.secret = secrets.token_hex(32)
        self.rt = BridgeRuntime(self.ws, self.secret)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_safe_read_only_exec(self) -> None:
        res = self.rt.run_command("cat notes.txt", approved=False)
        self.assertTrue(res["ok"])
        self.assertEqual(res["stdout"].strip(), "hello vole")
        self.assertEqual(res["tier"], "safe")

    def test_confirm_command_requires_approval(self) -> None:
        res = self.rt.run_command("python3 -c 'print(42)'", approved=False)
        self.assertFalse(res["ok"])
        self.assertTrue(res["needs_approval"])

        ok_res = self.rt.run_command("python3 -c 'print(42)'", approved=True)
        self.assertTrue(ok_res["ok"])
        self.assertEqual(ok_res["stdout"].strip(), "42")

    def test_batch_execution_coalesces_steps(self) -> None:
        steps = [
            {"command": "pwd"},
            {"command": "cat notes.txt"},
            {"command": "wc -l notes.txt"},
        ]
        res = self.rt.run_batch(steps, approved=False)
        self.assertTrue(res["ok"])
        self.assertEqual(len(res["results"]), 3)
        self.assertIn("hello vole", res["results"][1]["stdout"])

    def test_batch_halts_on_unapproved_confirm_step(self) -> None:
        steps = [
            {"command": "pwd"},
            {"command": "mkdir sub_dir"},
            {"command": "ls"},
        ]
        res = self.rt.run_batch(steps, approved=False)
        self.assertFalse(res["ok"])
        self.assertTrue(res["needs_approval"])
        self.assertEqual(res["halted_at"], 1)

    def test_kill_switch_blocks_and_resets(self) -> None:
        self.rt.trigger_kill_switch()
        res = self.rt.run_command("pwd")
        self.assertFalse(res["ok"])
        self.assertIn("kill switch", res["error"])
        self.rt.reset_kill_switch()
        res2 = self.rt.run_command("pwd")
        self.assertTrue(res2["ok"])

    def test_path_jail(self) -> None:
        p = resolve_jailed_path("notes.txt", self.ws)
        self.assertEqual(p, (self.ws / "notes.txt").resolve())
        with self.assertRaises(PermissionError):
            resolve_jailed_path("../../etc/passwd", self.ws)


class BridgeHttpTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.ws = Path(self.tmp.name) / "workspace"
        self.ws.mkdir()
        (self.ws / "hello.txt").write_text("vole-http-ok\n", encoding="utf-8")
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

    def _request(self, method: str, path: str, body: dict | None = None, *, secret: str | None = None, nonce: str | None = None, ts: str | None = None) -> tuple[int, dict]:
        raw = json.dumps(body).encode("utf-8") if body is not None else b""
        req_ts = ts or str(int(time.time()))
        req_nonce = nonce or secrets.token_hex(16)
        sig = sign_request(secret or self.secret, method, path, req_ts, req_nonce, raw)
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}{path}",
            data=raw if method == "POST" else None,
            method=method,
            headers={
                "Content-Type": "application/json",
                "X-Vole-Timestamp": req_ts,
                "X-Vole-Nonce": req_nonce,
                "X-Vole-Signature": sig,
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            return err.code, json.loads(err.read().decode("utf-8"))

    def test_health_and_exec_roundtrip(self) -> None:
        status, data = self._request("GET", "/v1/health")
        self.assertEqual(status, 200)
        self.assertTrue(data["ok"])

        status2, data2 = self._request("POST", "/v1/exec", {"command": "cat hello.txt"})
        self.assertEqual(status2, 200)
        self.assertEqual(data2["stdout"].strip(), "vole-http-ok")

    def test_replay_nonce_rejected(self) -> None:
        fixed_nonce = secrets.token_hex(16)
        s1, _ = self._request("GET", "/v1/health", nonce=fixed_nonce)
        s2, d2 = self._request("GET", "/v1/health", nonce=fixed_nonce)
        self.assertEqual(s1, 200)
        self.assertEqual(s2, 401)
        self.assertIn("nonce", d2["error"])


if __name__ == "__main__":
    unittest.main()
