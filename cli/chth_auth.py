"""Device authorization and single-attempt CLI dispatch for the Bash launcher."""
import argparse
import contextlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import urlencode

if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parent))

import chth_context as contexts
from chth_context import Context
from chth_store import CredentialStore, StorageError


class AuthError(Exception):
    """A safe message for the terminal."""


SIGN_IN = "Run chth login for this target."


def _curl(url, data, *options, pass_fds=()):
    # No user curlrc, URL globbing, redirects, retries or diagnostic body dumps.
    result = subprocess.run(["curl", "-q", "--silent", "--globoff", "--write-out",
                             "%{http_code}", *options, "--url", url],
                            input=data, pass_fds=pass_fds, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    if result.returncode:
        raise AuthError("Request failed. Check connectivity and TLS configuration.")
    return int(result.stdout[-3:]), result.stdout[:-3]


def _request(url, **fields):
    options = ["--max-time", "30"]
    if fields:
        options.extend(["--data-binary", "@-"])
    status, body = _curl(url, urlencode(fields).encode(), *options)
    if status == 200:
        return json.loads(body) if body else {}
    if status == 400:
        return {"error": json.loads(body)["error"]}
    raise AuthError("IAM request refused.")


def _discover(ctx):
    issuer = ctx.issuer
    metadata = _request(issuer + "/.well-known/openid-configuration")
    expected = dict(issuer=issuer, token_endpoint=issuer + "/oauth2/token",
                    device_authorization_endpoint=issuer + "/oauth2/device_authorization",
                    revocation_endpoint=issuer + "/oauth2/revoke")
    if any(metadata.get(k) != v for k, v in expected.items()):
        raise AuthError("Unexpected realm issuer or OAuth endpoint.")


def _seconds(value):
    if type(value) is not int or value < 1:
        raise AuthError("Invalid IAM lifetime.")
    return value


def _poll(ctx, device):
    interval = _seconds(device.get("interval", 5))
    deadline = time.monotonic() + min(600, _seconds(device["expires_in"]))
    while time.monotonic() + interval < deadline:
        time.sleep(interval)
        if time.monotonic() >= deadline:
            break
        response = _request(ctx.issuer + "/oauth2/token", client_id=ctx.client,
                            grant_type="urn:ietf:params:oauth:grant-type:device_code",
                            device_code=device["device_code"])
        if "error" not in response:
            return response
        if response["error"] == "slow_down":
            interval += 5
        elif response["error"] == "access_denied":
            raise AuthError("Device approval denied.")
        elif response["error"] != "authorization_pending":
            break
    raise AuthError("Device code expired or refused. " + SIGN_IN)


@contextlib.contextmanager
def _locked(ctx):
    with CredentialStore(ctx.home, True).locked(ctx.binding):
        current = contexts.select(ctx.home, ctx.name, os.environ)
        if current.binding != ctx.binding:
            raise AuthError("Context changed. " + SIGN_IN)
        yield current


def _save(ctx, store, subject, response):
    if (response["token_type"].lower() != "bearer" or response.get("subject", subject) != subject
            or not response["refresh_token"] or not response["access_token"]):
        raise AuthError("Invalid IAM token response. " + SIGN_IN)
    record = dict(binding=ctx.binding, subject=subject, access_token=response["access_token"],
                  refresh_token=response["refresh_token"],
                  expires_at=time.time() + _seconds(response["expires_in"]))
    store.replace(ctx.key(subject), json.dumps(record).encode())
    return record["access_token"].encode()


def login(context: Context, remember: bool, file_store=False) -> None:
    store = CredentialStore(context.home, file_store)
    _discover(context)
    scope = "iam:tokens" if context.app == "iam" else "iac:read iac:write"
    device = _request(context.issuer + "/oauth2/device_authorization", client_id=context.client,
                      scope=scope, resource=context.audience, remember=str(remember).lower())
    if (device.get("verification_uri") != context.issuer + "/device"
            or not re.fullmatch("[A-Za-z2-9]{5}-?[A-Za-z2-9]{5}", device.get("user_code", ""))):
        raise AuthError("Device authorization refused or unexpected verification link.")
    print(device["verification_uri"], device["user_code"], sep="\n", flush=True)
    tokens = _poll(context, device)
    subject = tokens["subject"]
    with _locked(context) as ctx:
        _save(ctx, store, subject, tokens)
        ctx.remember(subject, file_store)
        if ctx.account and (ctx.account, ctx.file_store) != (subject, file_store):
            CredentialStore(ctx.home, ctx.file_store).delete(ctx.key(ctx.account))


def _record(ctx, store):
    raw = store.read(ctx.key(ctx.account))
    if raw:
        record = json.loads(raw)
        if record["binding"] == ctx.binding and record["subject"] == ctx.account:
            return record
    raise AuthError(SIGN_IN)


def _clear(ctx, store):
    store.delete(ctx.key(ctx.account))
    ctx.forget()


def access(context: Context) -> bytes:
    with _locked(context) as ctx:
        if not ctx.account:
            return contexts.automation(ctx) or b""
        store = CredentialStore(ctx.home, ctx.file_store)
        record = _record(ctx, store)
        if record["expires_at"] > time.time() + 30:
            return record["access_token"].encode()
        _discover(ctx)
        tokens = _request(ctx.issuer + "/oauth2/token", grant_type="refresh_token",
                          client_id=ctx.client, resource=ctx.audience,
                          refresh_token=record["refresh_token"])
        if tokens.get("error") == "invalid_grant":
            _clear(ctx, store)
            raise AuthError(SIGN_IN)
        return _save(ctx, store, ctx.account, tokens)


def logout(context: Context) -> None:
    with _locked(context) as ctx:
        if not ctx.account:
            return
        store = CredentialStore(ctx.home, ctx.file_store)
        try:
            record = _record(ctx, store)
            _discover(ctx)
            result = _request(ctx.issuer + "/oauth2/revoke", token=record["refresh_token"],
                              token_type_hint="refresh_token", client_id=ctx.client)
            if "error" in result:
                raise AuthError()
        except Exception:
            raise AuthError("Remote revocation failed. Check your IAM session.") from None
        finally:
            _clear(ctx, store)


def _option(argv, names, default):
    for index, arg in enumerate(argv):
        key, separator, value = arg.partition("=")
        if key in names:
            default = value if separator else argv[index + 1]
    return default


def _dispatch(ctx, argv):
    filename = _option(argv, ("-f", "--file"), "")
    accept = _option(argv, ("-o", "--output"), "text/plain")
    channel = os.environ.get("X_CHTH_CLI_CHANNEL") or "console"
    headers = ["accept: " + accept, "x-chth-cli-channel: " + channel]
    headers.extend("x-chth-cli-arg%d: %s" % item for item in enumerate(argv, 1))
    options = ["--header", "@-"]
    if filename:
        mime = {".yaml": "application/yaml", ".yml": "application/yaml",
                ".json": "application/json"}.get(Path(filename).suffix, "text/plain")
        headers.append("Content-Type: " + _option(argv, ("-ct", "--content-type"), mime))
        if filename != "-":
            options.extend(["--data-binary", "@" + filename])
    bearer = access(ctx)
    if bearer:
        if re.fullmatch(rb"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", bearer):
            raise AuthError("Legacy UUID credentials are unsupported. " + SIGN_IN)
        headers.append("authorization: Bearer " + bearer.decode())
    if any("\r" in h or "\n" in h or "\0" in h for h in headers):
        raise AuthError("Invalid header value.")
    data = ("\n".join(headers) + "\n").encode()
    if filename == "-":
        # curl consumes stdin for private headers. Keep the upload stream separate.
        with os.fdopen(os.dup(sys.stdin.fileno()), "rb") as upload:
            fd = upload.fileno()
            status, body = _curl(ctx.cli, data, *options, "--data-binary",
                                 "@/dev/fd/" + str(fd), pass_fds=(fd,))
    else:
        status, body = _curl(ctx.cli, data, *options)
    if bearer:
        body = body.replace(bearer, b"[redacted]")
    (sys.stdout if status == 200 else sys.stderr).buffer.write(body)
    return int(status != 200)


def main(argv):
    home = contexts.home_dir(os.environ)
    name = None
    if argv and argv[0].partition("=")[0] == "--context":
        name = argv.pop(0).partition("=")[2] or argv.pop(0)
    if argv[:1] == ["context"]:
        contexts.command(home, argv[1:], os.environ)
    elif argv[:1] in (["login"], ["logout"]):
        action = argv[0]
        parser = argparse.ArgumentParser(prog="chth " + action, allow_abbrev=False)
        parser.add_argument("--context", default=name)
        if action == "login":
            parser.description = "Approve a device code in your browser."
            parser.add_argument("-r", "--remember-me", action="store_true")
            parser.add_argument("--file-store", action="store_true",
                                help="use a private plaintext file instead of the system credential store")
        args = parser.parse_args(argv[1:])
        ctx = contexts.select(home, args.context, os.environ)
        if action == "login":
            login(ctx, args.remember_me, args.file_store)
        else:
            logout(ctx)
    else:
        return _dispatch(contexts.select(home, name, os.environ), argv)


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except KeyboardInterrupt:
        sys.exit(130)
    except (StorageError, AuthError) as error:
        sys.exit(str(error) + (" " + SIGN_IN if isinstance(error, StorageError) else ""))
    except Exception:
        sys.exit("Check command options, context, permissions and IAM response. " + SIGN_IN)
