import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch
from urllib.parse import parse_qs

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import chth_auth as auth
import chth_context as contexts
from chth_store import CredentialStore


class DeviceTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.script = self.home / "link"
        self.script.symlink_to(Path(__file__).resolve().parents[3] / "chth")
        (self.home / "chth_auth.py").write_text("raise SystemExit(45)")
        self.requests = []
        self.output = []
        self.status = 200
        self.error = None
        self.response = b'formatted\n\n'
        test = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
                test.requests.append((self.path, self.headers, body))
                if self.path.endswith("openid-configuration"):
                    value = test.discovery
                elif self.path.endswith("/device_authorization"):
                    value = test.device
                elif self.path.endswith("/token"):
                    time.sleep(.1)
                    value = {"error": test.error} if test.error else test.tokens
                elif self.path.endswith("/revoke"):
                    value = b""
                else:
                    value = test.response
                self.send_response(400 if isinstance(value, dict) and "error" in value else test.status)
                self.end_headers()
                self.wfile.write(value if isinstance(value, bytes) else json.dumps(value).encode())

            do_POST = do_GET

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, kwargs={"poll_interval": .01}, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.base = "http://127.0.0.1:%s" % server.server_port
        self.issuer = issuer = self.base + "/iam/realms/demo"
        self.discovery = dict(issuer=issuer, token_endpoint=issuer + "/oauth2/token",
                              device_authorization_endpoint=issuer + "/oauth2/device_authorization",
                              revocation_endpoint=issuer + "/oauth2/revoke")
        self.device = dict(user_code="ABCDE-23456", device_code="private-device",
                           verification_uri=issuer + "/device", expires_in=600, interval=1)
        self.tokens = dict(subject="alice", token_type="Bearer", access_token="private-access",
                           refresh_token="private-refresh", expires_in=3600)
        wrapper = self.home / "curl"
        wrapper.write_text('#!/bin/bash\nprintf "%s\\n" "$@" >> "$HOME/argv"\nexec /usr/bin/curl "$@"\n')
        wrapper.chmod(0o700)
        self.env = dict(HOME=temp.name, PATH=temp.name + ":" + os.environ["PATH"],
                        X_CHTH_BASE_AUTH_URL=issuer, X_CHTH_BASE_URL=self.base + "/cli/",
                        X_CHTH_HOME=temp.name)
        self.ctx = contexts.select(self.home, None, self.env)
        self.files = CredentialStore(self.home, True)

    def start(self, *args, **env):
        return subprocess.Popen([self.script, *args], cwd=self.home, env=dict(self.env, **env),
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def finish(self, proc, ok=True):
        out, err = proc.communicate(timeout=15)
        self.output.extend([out, err])
        self.assertEqual(ok, proc.returncode == 0, err)
        return out if ok else err

    def run_cli(self, *args, ok=True, **env):
        return self.finish(self.start(*args, **env), ok)

    def seed(self, expires=0):
        self.ctx.remember("alice", True)
        self.files.replace(self.ctx.key("alice"), json.dumps(dict(
            subject="alice", access_token="private-old", refresh_token="private-original",
            expires_at=expires, binding=self.ctx.binding)).encode())

    def test_launcher_rejects_old_python_before_loading_helpers(self):
        interpreter = self.home / "python3"
        interpreter.write_text('#!/bin/bash\n[[ "$2" == "-c" && "$3" == *"sys.version_info"* ]] && exit 1\nexit 42\n')
        interpreter.chmod(0o700)
        self.assertIn(b"Python 3.9+", self.run_cli("login", ok=False))
        self.assertFalse(self.requests)

    def test_two_processes_rotate_once(self):
        self.seed()
        first, second = self.start("ctl"), self.start("ctl")
        for proc in [first, second]:
            self.assertEqual(self.response, self.finish(proc))
        refresh = [parse_qs(b) for p, _, b in self.requests if p.endswith("/token")]
        self.assertEqual(1, len(refresh))
        self.assertEqual([b"private-original"], refresh[0][b"refresh_token"])
        self.assertEqual([self.ctx.audience.encode()], refresh[0][b"resource"])
        self.assertEqual(["Bearer private-access"] * 2, [
            h["Authorization"] for p, h, _ in self.requests if p == "/cli/"])
        self.assertIn(b"private-refresh", self.files.read(self.ctx.key("alice")))
        self.assertNotIn(b"private-", b"".join(self.output) + (self.home / "argv").read_bytes())
        self.run_cli("ctl", X_CHTH_BASE_URL=self.base + "/other")
        self.assertIsNone(self.requests[-1][1]["Authorization"])

    def test_named_login_and_logout(self):
        self.seed()
        self.run_cli("context", "set", "work", "--iam", self.base + "/iam", "--realm", "demo",
                     "--app", "iam", "--audience", "urn:iam", "--cli", self.base + "/work")
        out = self.run_cli("login", "--context", "work", "--file-store", "--remember-me")
        self.assertEqual([self.issuer + "/device", "ABCDE-23456"], out.decode().splitlines())
        form = parse_qs(self.requests[1][2])
        self.assertEqual([b"iam:tokens"], form[b"scope"])
        self.assertEqual([b"true"], form[b"remember"])
        self.assertEqual([b"urn:iam"], form[b"resource"])
        self.assertIn(b"alice", self.run_cli("context", "list"))
        self.run_cli("--context", "work", "ctl")
        self.assertEqual("/work", self.requests[-1][0])
        self.assertEqual("Bearer private-access", self.requests[-1][1]["Authorization"])
        self.run_cli("logout", "--context", "work")
        self.assertEqual([b"private-refresh"], parse_qs(self.requests[-1][2])[b"token"])
        self.assertIsNone(contexts.select(self.home, "work", self.env).account)
        self.assertIn(b"private-original", self.files.read(self.ctx.key("alice")))
        self.assertNotIn(b"private-", b"".join(self.output) + (self.home / "argv").read_bytes())

    def test_upload_and_legacy_automation_no_retry(self):
        (self.home / "robot").write_text("private-automation")
        (self.home / "robot").chmod(0o600)
        (self.home / "a b.yml").write_bytes(b"one\n")
        self.status = 401
        self.response = b"denied"
        err = self.run_cli("ctl", "apply", "-f=a b.yml", "--output=json",
                           ok=False, X_CHTH_CREDENTIAL_FILE="robot", X_CHTH_CLI_CHANNEL="chat")
        self.assertEqual(b"denied", err)
        [(path, headers, body)] = self.requests
        self.assertEqual(b"one\n", body)
        self.assertEqual("application/yaml", headers["Content-Type"])
        self.assertEqual("Bearer private-automation", headers["Authorization"])
        self.assertEqual("chat", headers["x-chth-cli-channel"])
        self.assertEqual("-f=a b.yml", headers["x-chth-cli-arg3"])
        self.assertEqual("json", headers["accept"])

    def test_rejections_before_network(self):
        for args, env in [(("--context", "missing", "ctl"), {}),
                          (("ctl",), {"X_CHTH_BASE_URL": "http://example.org/"})]:
            self.run_cli(*args, ok=False, **env)
        (self.home / "credential").write_text("12345678-1234-1234-1234-123456789abc")
        self.assertIn(b"login", self.run_cli("ctl", ok=False))
        self.assertEqual([], self.requests)

    def test_revoked_family_and_logout_failure_clear_local_grant(self):
        self.seed()
        self.error = "invalid_grant"
        self.assertIn(b"login", self.run_cli("ctl", ok=False))
        self.assertIsNone(self.files.read(self.ctx.key("alice")))
        self.seed()
        self.status = 503
        self.assertIn(b"revocation", self.run_cli("logout", ok=False))
        self.assertIsNone(self.files.read(self.ctx.key("alice")))

    def test_refuse_misdirected_discovery(self):
        self.seed()
        for key in ["issuer", "token_endpoint"]:
            with patch.dict(self.discovery, {key: self.base + "/wrong"}):
                self.run_cli("ctl", ok=False)
        self.assertEqual(2, len(self.requests))
        self.assertTrue(all(not b and not h.get("Authorization") for _, h, b in self.requests))

    def test_headless_before_network(self):
        with patch.dict(os.environ, self.env, clear=True), patch("chth_store.native_store", side_effect=OSError):
            with self.assertRaisesRegex(OSError, "--file-store"):
                auth.login(self.ctx, False)
        self.assertFalse(self.requests)

    def test_polling_waits_and_stops(self):
        with patch("chth_auth.time.sleep") as sleep, patch("chth_auth._request") as request:
            request.side_effect = [{"error": "authorization_pending"}, {"error": "slow_down"}, self.tokens]
            self.assertEqual(self.tokens, auth._poll(self.ctx, self.device))
            self.assertEqual([1, 1, 6], [c.args[0] for c in sleep.call_args_list])
            for code in ["access_denied", "expired_token"]:
                request.side_effect = [{"error": code}]
                with self.assertRaises(auth.AuthError):
                    auth._poll(self.ctx, self.device)
            sleep.side_effect = KeyboardInterrupt
            with self.assertRaises(KeyboardInterrupt):
                auth._poll(self.ctx, self.device)

    def test_explicit_stdin_never_includes_headers(self):
        self.seed(time.time() + 300)
        result = subprocess.run([self.script, "ctl", "-f", "-"], input=b"payload",
                                cwd=self.home, env=self.env, capture_output=True, timeout=10)
        self.assertEqual(0, result.returncode)
        self.assertEqual(b"payload", self.requests[-1][2])

    def test_no_implicit_robot_after_logout_or_on_endpoint_change(self):
        path = self.home / "credential"
        path.write_text("private-robot")
        path.chmod(0o600)
        self.run_cli("ctl", X_CHTH_CREDENTIAL_FILE="credential")
        self.assertEqual("Bearer private-robot", self.requests[-1][1]["Authorization"])
        self.run_cli("ctl", X_CHTH_BASE_URL=self.base + "/other")
        self.assertIsNone(self.requests[-1][1]["Authorization"])
        self.seed()
        self.run_cli("logout")
        self.run_cli("ctl")
        self.assertIsNone(self.requests[-1][1]["Authorization"])

    def test_tls_handshake_failure_does_not_fall_back(self):
        err = self.run_cli("ctl", X_CHTH_BASE_URL=self.base.replace("http:", "https:"), ok=False)
        self.assertIn(b"TLS", err)
        self.assertFalse(self.requests)

    def test_explicit_automation_precedes_interactive_and_never_uses_named_account(self):
        self.seed()
        robot = self.home / "robot"
        robot.write_text("private-robot")
        robot.chmod(0o600)
        self.run_cli("ctl", X_CHTH_CREDENTIAL_FILE="robot")
        self.assertEqual(["Bearer private-robot"], [h["Authorization"] for _, h, _ in self.requests])
        self.run_cli("ctl", ok=False, X_CHTH_CREDENTIAL_FILE="missing")
        self.run_cli("ctl", ok=False, X_CHTH_CREDENTIAL_FILE="robot", X_CHTH_BASE_URL=self.base + "/other")
        self.run_cli("context", "set", "work", "--iam", self.base + "/iam", "--realm", "demo",
                     "--app", "iam", "--audience", "urn:iam", "--cli", self.base + "/work")
        work = contexts.select(self.home, "work", self.env)
        work.remember("alice", True)
        self.files.replace(work.key("alice"), json.dumps(dict(
            subject="alice", access_token="private-work", refresh_token="private-original",
            expires_at=time.time() + 300, binding=work.binding)).encode())
        err = self.run_cli("--context", "work", "ctl", ok=False, X_CHTH_CREDENTIAL_FILE="robot")
        self.assertIn(b"default context", err)
        self.assertEqual(1, len(self.requests))
        self.assertIn(b"private-original", self.files.read(self.ctx.key("alice")))

    def test_first_invocation_with_override_cannot_claim_legacy_bearer(self):
        path = self.home / "credential"
        path.write_text("private-robot")
        path.chmod(0o600)
        self.run_cli("ctl", X_CHTH_BASE_URL=self.base + "/other")
        self.assertIsNone(self.requests[-1][1]["Authorization"])
        self.run_cli("ctl", X_CHTH_CREDENTIAL_FILE="credential")
        self.assertEqual("Bearer private-robot", self.requests[-1][1]["Authorization"])
