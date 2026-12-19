import contextlib
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from dataclasses import replace
from unittest.mock import patch, Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import chth_context as contexts
from chth_store import CredentialStore, StorageError
from chth_native import SecretService


class ContextTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = contexts.home_dir({"X_CHTH_HOME": str(Path(temp.name) / "home")})
        self.store = CredentialStore(self.home, file_store=True)

    def select(self, name=None, **env):
        return contexts.select(self.home, name, env)

    def command(self, *args):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            contexts.command(self.home, args, {})
        return out.getvalue()

    def configure(self, name):
        self.command("set", name, "--iam", "https://id.example/iam", "--realm", "test",
                     "--app", name, "--audience", "https://service.example/" + name,
                     "--cli", "https://cli.example/cli/")

    def test_override_keeps_default(self):
        self.configure("compute")
        self.configure("dev")
        self.command("use", "dev")
        ctx = self.select("compute")
        self.assertEqual("compute", ctx.name)
        self.assertEqual("dev", self.select().name)
        self.assertEqual("https://id.example/iam/realms/test", ctx.issuer)
        self.store.replace(ctx.key("alice"), b"secret-token")
        ctx.remember("alice", True)
        listing = self.command("list")
        for value in ["alice", "* dev", ctx.audience]:
            self.assertIn(value, listing)
        self.assertNotIn("secret-token", listing)
        with patch("socket.socket") as network:
            with self.assertRaises(ValueError):
                self.select("missing")
            network.assert_not_called()
        self.assertTrue(self.select("compute").file_store)
        self.select("compute").forget()
        self.assertIsNone(self.select("compute").account)

    def test_binding(self):
        ctx = self.select()
        self.assertEqual("http://localhost:8080/cli/", ctx.cli)
        self.assertEqual("http://localhost:8080/iam/realms/default", ctx.issuer)
        self.assertEqual("https://service-iac-v1.dev.chthonios.org", ctx.audience)
        ctx.remember("alice", False)
        for field in ["name", "iam", "realm", "client", "app", "audience", "cli"]:
            self.assertNotEqual(ctx.key("alice"), replace(ctx, **{field: "other"}).key("alice"))
        self.assertNotEqual(ctx.key("alice"), ctx.key("bob"))
        self.configure("dev")
        for key in ["X_CHTH_BASE_URL", "X_CHTH_BASE_AUTH_URL"]:
            env = {key: "https://other.example"}
            self.assertIsNone(self.select(**env).account)
            self.assertEqual(self.select("dev"), self.select("dev", **env))
        self.assertEqual("alice", self.select().account)

    def test_untrusted_endpoints(self):
        for url in ["http://remote.example", "https://bad@host", "https://a#b",
                    "https://a?q", "https://a\n", "http://localhost:wrong"]:
            with self.assertRaises(ValueError):
                self.select(X_CHTH_BASE_URL=url)

    def test_private_atomic_file(self):
        self.assertIsNone(self.store.read("test"))
        self.store.replace("test", b"initial")
        if os.name != "nt":
            self.assertEqual(0o700, self.home.stat().st_mode & 0o777)
            for path in self.home.iterdir():
                self.assertEqual(0o600, path.stat().st_mode & 0o777)
        with patch("os.replace", side_effect=OSError):
            with self.assertRaises(OSError):
                self.store.replace("test", b"new")
        self.assertEqual(b"initial", self.store.read("test"))
        self.store.delete("test")
        self.assertIsNone(self.store.read("test"))

    @unittest.skipIf(os.name == "nt", "POSIX permissions")
    def test_unsafe_paths(self):
        self.store.replace("test", b"initial")
        path = next(self.home.iterdir())
        path.chmod(0o644)
        with self.assertRaises(OSError):
            self.store.read("test")
        path.unlink()
        path.symlink_to(self.home.parent / "target")
        for fn in [self.store.read, self.store.delete, lambda k: self.store.replace(k, b"x")]:
            with self.assertRaises(OSError):
                fn("test")
        link = self.home.parent / "link"
        link.symlink_to(self.home)
        with self.assertRaises(OSError):
            CredentialStore(link, file_store=True)
        self.home.chmod(0o755)
        with self.assertRaises(OSError):
            self.store.replace("test", b"x")

    def test_competing_lock(self):
        script = """from chth_store import CredentialStore
from pathlib import Path
import sys
store = CredentialStore(Path(sys.argv[1]), file_store=True)
print('ready', flush=True)
with store.locked('same'):
    print('done')
"""
        with self.store.locked("same"):
            child = subprocess.Popen([sys.executable, "-c", script, str(self.home)],
                                     cwd=Path(__file__).resolve().parents[1], stdout=subprocess.PIPE)
            self.assertEqual(b"ready", child.stdout.readline().rstrip(b"\r\n"))
            with self.assertRaises(subprocess.TimeoutExpired):
                child.wait(timeout=.15)
        self.assertEqual(b"done", child.communicate(timeout=5)[0].strip())

    @patch("chth_store.native_store")
    def test_native(self, factory):
        backend = factory.return_value
        store = CredentialStore(self.home)
        backend.read.return_value = b"test"
        store.replace("key", b"test")
        self.assertEqual(b"test", store.read("key"))
        store.delete("key")
        backend.delete.assert_called_once()
        self.assertFalse(list(self.home.iterdir()))
        factory.side_effect = OSError("secret")
        with self.assertRaisesRegex(StorageError, "--file-store"):
            CredentialStore(self.home)

    @patch("chth_native.subprocess.run")
    def test_secret_service(self, run):
        run.return_value = Mock(returncode=0, stdout=b"")
        backend = SecretService()
        backend.replace("key", b"secret-value")
        args, kwargs = run.call_args
        self.assertNotIn("secret-value", str(args))
        run.return_value.stdout = kwargs["input"] + b"\n"
        self.assertEqual(b"secret-value", backend.read("key"))

    def test_audience_is_a_uri(self):
        self.command("set", "demo", "--iam", "https://id.example/iam", "--realm", "test",
                     "--app", "demo", "--audience", "urn:example:demo",
                     "--cli", "https://cli.example/cli/")
        self.assertEqual("urn:example:demo", self.select("demo").audience)

    @unittest.skipIf(os.name == "nt", "POSIX symlink")
    def test_rejects_link_in_parent(self):
        link = self.home.parent / "link"
        link.symlink_to(self.home)
        with self.assertRaises(OSError):
            CredentialStore(link / "other", file_store=True)
        self.assertFalse((self.home / "other").exists())

    @patch("chth_native.sys.platform", "darwin")
    @patch("chth_native.Keychain")
    def test_native_probe_failure(self, fake):
        fake.return_value.read.return_value = None
        with self.assertRaisesRegex(StorageError, "--file-store"):
            CredentialStore(self.home)
        fake.return_value.delete.assert_called_once()

    @patch("chth_store.native_store")
    def test_native_credentials_are_isolated_by_home(self, factory):
        records = {}
        backend = factory.return_value
        backend.read.side_effect = records.get
        backend.replace.side_effect = records.__setitem__
        backend.delete.side_effect = records.__delitem__
        first = CredentialStore(self.home)
        second = CredentialStore(self.home.parent / "other")
        key = self.select().key("alice")
        first.replace(key, b"first")
        self.assertIsNone(second.read(key))
        second.replace(key, b"second")
        self.assertEqual(b"first", CredentialStore(self.home.resolve()).read(key))
        second.delete(key)
        self.assertEqual(b"first", first.read(key))

    def test_legacy_credential_only_trusts_the_builtin_default_implicitly(self):
        path = self.home / "credential"
        path.write_text("private-robot")
        path.chmod(0o600)
        with patch.dict(os.environ, {}, clear=True):
            for key in ["X_CHTH_BASE_URL", "X_CHTH_BASE_AUTH_URL"]:
                self.assertIsNone(contexts.automation(self.select(**{key: "https://other.example"})))
            self.assertEqual(b"private-robot", contexts.automation(self.select()))
