"""Named targets and account references. Credential data lives separately."""
import argparse
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import re
from urllib.parse import urlsplit

from chth_store import CredentialStore, StorageError, _check


def home_dir(env):
    return Path(env.get("X_CHTH_HOME") or Path.home() / ".chth").expanduser()


def _url(value):
    parsed = urlsplit(value)
    if (not parsed.hostname or parsed.username is not None or parsed.port == 0
            or re.search(r"[\s\\?#\x00-\x1f\x7f]", value)
            or (parsed.scheme != "https" and not (
                parsed.scheme == "http" and parsed.hostname in ("localhost", "127.0.0.1", "::1")))):
        raise ValueError("Use HTTPS or a local development URL without credentials, query or fragment")
    return value


@dataclass(frozen=True)
class Context:
    home: Path
    name: str
    iam: str
    realm: str
    app: str
    audience: str
    cli: str
    client: str = "chth-cli"
    account: str = None
    file_store: bool = False

    @property
    def issuer(self):
        return self.iam.rstrip("/") + "/realms/" + self.realm

    @property
    def binding(self):
        data = [self.name, self.iam, self.realm, self.issuer, self.client, self.app, self.audience, self.cli]
        return hashlib.sha256(json.dumps(data).encode()).hexdigest()

    def key(self, account):
        if not isinstance(account, str) or not account or not account.isprintable():
            raise ValueError("Invalid account")
        return self.binding + "/" + account

    def remember(self, account, file_store):
        self.key(account)

        def save(data):
            data["references"][self.binding] = [account, file_store]
            if self.name == "default":
                # Never silently resume a pre-login automation identity after logout.
                data["interactive_default"] = True

        _update(self.home, save)

    def forget(self):
        _update(self.home, lambda data: data["references"].pop(self.binding, None))


def _load(files):
    raw = files.read("contexts")
    if raw is None:
        return {"current": "default", "targets": {}, "references": {}}
    return json.loads(raw)


def _update(home, change):
    files = CredentialStore(home, file_store=True)
    with files.locked("contexts"):
        data = _load(files)
        change(data)
        files.replace("contexts", json.dumps(data).encode())


def _resolve(home, name, env, data):
    if name == "default":
        iam = (env.get("X_CHTH_BASE_AUTH_URL") or "http://localhost:8080/iam").rstrip("/")
        realm = "default"
        if "/realms/" in iam:
            iam, realm = iam.rsplit("/realms/", 1)
        target = dict(iam=iam, realm=realm, app="iac",
                      audience="https://service-iac-v1.dev.chthonios.org",
                      cli=env.get("X_CHTH_BASE_URL") or "http://localhost:8080/cli/")
    else:
        target = data["targets"].get(name)
        if not target:
            raise ValueError("Unknown context")
    if (not all(re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]*", v) for v in (name, target["realm"]))
            or not re.fullmatch(r"[a-z0-9-]+", target["app"])):
        raise ValueError("Invalid context, realm or application")
    audience = target["audience"]
    if (not re.fullmatch(r"[A-Za-z][A-Za-z0-9+.-]*:[^\s#]+", audience)
            or not audience.isprintable() or urlsplit(audience).username is not None):
        raise ValueError("An absolute audience URI is required")
    for field in ("iam", "cli"):
        _url(target[field])
    context = Context(home, name, **target)
    account, file_store = data["references"].get(context.binding, (None, False))
    if account is not None:
        context.key(account)
    if type(file_store) is not bool:
        raise ValueError("Invalid storage preference")
    return Context(home, name, **target, account=account, file_store=file_store)


def select(home, name, env):
    data = _load(CredentialStore(home, file_store=True))
    return _resolve(home, data["current"] if name is None else name, env, data)


def command(home, argv, env):
    parser = argparse.ArgumentParser(prog="chth context")
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("list")
    sub.add_parser("use").add_argument("name")
    setting = sub.add_parser("set")
    setting.add_argument("name")
    for field in ("iam", "realm", "app", "audience", "cli"):
        setting.add_argument("--" + field, required=True)
    args = vars(parser.parse_args(argv))
    action = args.pop("action")
    if action == "list":
        data = _load(CredentialStore(home, file_store=True))
        for name in ["default", *sorted(data["targets"])]:
            ctx = _resolve(home, name, env, data)
            print("*" if name == data["current"] else " ", name, ctx.app, ctx.audience,
                  ctx.issuer, ctx.cli, ctx.account or "-")
        return

    name = args.pop("name")

    def change(data):
        if action == "set":
            if name == "default":
                raise ValueError("The implicit default is reserved")
            data["targets"][name] = args
        _resolve(home, name, env, data)
        if action == "use":
            data["current"] = name

    _update(home, change)


def automation(context):
    """An explicit automation file takes precedence only on the default target."""
    explicit = os.environ.get("X_CHTH_CREDENTIAL_FILE")
    if context.name != "default":
        if explicit:
            raise StorageError("X_CHTH_CREDENTIAL_FILE requires the default context.")
        return None
    if context.account and not explicit:
        return None
    name = explicit or "credential"
    files = CredentialStore(context.home, True)
    data = _load(files)
    if not explicit and data.get("interactive_default"):
        return None
    if Path(name).name != name:
        raise ValueError("Invalid automation filename")
    path = context.home / name
    try:
        info = path.lstat()
    except FileNotFoundError:
        if explicit:
            raise
        return None
    _check(path, info)
    with os.fdopen(files._open(path, os.O_RDONLY), "rb") as f:
        token = f.read().rstrip(b"\r\n")
    if not re.fullmatch(rb"[A-Za-z0-9._~+/-]+=*", token):
        raise ValueError("Invalid automation credential")
    if re.fullmatch(rb"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", token):
        raise StorageError("Legacy UUID credentials are unsupported.")
    # An implicit legacy file has no provenance. Never infer trust from an override.
    if not explicit and context.binding != _resolve(context.home, "default", {}, data).binding:
        return None
    # Serialize first use across different targets as their grant locks are independent.
    with files.locked("contexts"):
        data = _load(files)
        bindings = data.setdefault("automation", {})
        if name not in bindings:
            bindings[name] = context.binding
            files.replace("contexts", json.dumps(data).encode())
        if bindings[name] != context.binding:
            if explicit:
                raise ValueError("Automation target changed")
            return None
    return token
