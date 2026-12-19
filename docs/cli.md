# Command line

`chth` signs in to IAM and sends commands to a Chthonios server. This page covers signing in and choosing a server.

- [Commands](cli-commands.md) covers the cache, data store, tokens, encryption, health and versions.
- [The `ctl` commands](iac/cli.md) manage IAC resources.

`chth --help` lists the commands, and `--help` after a command lists its options. A failed command exits with 1.

## Sign in

Install the Bash launcher `chth` and its sibling directory `.chth/cli/` together. Include
`chth_auth.py`, `chth_context.py`, `chth_native.py` and `chth_store.py`. Use Python 3.9+
and curl. The Python helpers use the standard library. Stdin uploads with `-f -` require
POSIX `/dev/fd`. The CLI stores context metadata in `~/.chth` or `X_CHTH_HOME`.
Use a private directory (0700) with private files (0600) or equivalent Windows ACLs.

```sh
./chth login
./chth ctl get Namespace
./chth logout
```

Open the printed verification URL on a trusted browser, including on another machine
when using SSH. The URL must reach the same configured issuer from both hosts.
Loopback URLs require appropriate forwarding. Enter the code, then check the account,
realm, resource, scope and code before approving. Deny unexpected requests. Even with
single sign-on, each device request needs approval. The code expires in ten minutes.
The CLI waits five seconds before polling, slows down on demand and stops on Ctrl-C.
Cancellation stops polling. Let the unused code expire.

The default store is macOS Keychain, Linux Secret Service via `secret-tool`, or Windows
Credential Manager with Windows PowerShell for ACL checks. Resolve storage problems
before requesting a code. On a headless host, `chth login --file-store` explicitly opts
into **plaintext credentials on disk**. Use `--remember-me` only if enabled for the realm.

## Select a target

```sh
chth context set compute --iam https://login.example.org/iam --realm default \
  --app compute --audience https://services.example.org/compute --cli https://compute.example.org/cli/
chth context list
chth context use compute
chth login
chth --context compute ctl get Namespace
chth logout --context compute
chth context use default
```

Supply the IAM base without the realm suffix. Each application needs its own CLI endpoint.
A leading `--context` overrides the selection for one command. List shows the selected
context, account and endpoints. Unknown names fail locally. Only the reserved `default`
uses `X_CHTH_BASE_AUTH_URL` (IAM base or issuer) and `X_CHTH_BASE_URL` (CLI endpoint).
Its built-in targets are `http://localhost:8080/iam/realms/default` and
`http://localhost:8080/cli/`, with application `iac` and audience
`https://service-iac-v1.dev.chthonios.org`. Changing a target requires a matching login.
Sign out before replacing a context so its previous refresh family can be revoked.

The CLI requests `iac:read iac:write` for one application and receives only granted access.
Application ID `iam` with IAM's audience requests `iam:tokens` for personal token management.
An IAM-only grant cannot create an IAC PAT. The launcher has no arbitrary scope selector.
Use separate grants and contexts for different audiences. It checks discovery against
the exact issuer and expected endpoints and never follows redirects with credentials.

The CLI serializes refresh for each target, rereads the stored record under lock and
atomically replaces it. Each rotation can only retain or reduce scope. Reuse of a spent
refresh token revokes the family. After an interrupted write, lost rotation response
or `invalid_grant`, run `chth login` again for that target. Avoid restoring a previous
credential file. Check the outcome of any write operation before repeating it.
Logout attempts remote revocation and clears the local record even on remote failure.
In that case treat the remote family as valid until revoked or expired.

## Use a token from a file

Use the default context with a private file containing a bare realm access token or PAT.
A UUID credential is refused. Set `X_CHTH_CREDENTIAL_FILE` to a **filename inside the CLI
home**. It takes precedence over an interactive account and fails on a missing file,
a changed target or a named context. Check both URLs **before first use**. First use
pins the filename to the target. Use a different file for a different target.

The implicit `credential` file works only at the unmodified built-in default.
For endpoint overrides, explicitly name the file on every invocation, including the first.
A successful interactive default login disables implicit fallback even after logout.
A command without credentials may still reach public resources anonymously. Explicit
automation credentials are never refreshed or removed by interactive logout.
