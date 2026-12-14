# IAM settings by environment

For local development, choose a Spring profile. For BTA, test, stage and production, supply the
environment's own settings and credentials. There is no separate switch for development mode.

## Run locally

The all-in-one application (`deployment-all`) includes the IAM and IAC settings for all four profiles.

| Spring profile | Where the app runs | Where data lives |
| --- | --- | --- |
| `in-memory` | Local JVM, no Docker | H2 in memory, empty on each start |
| `standalone` (default) | Local JVM, no Docker | H2 files under `~/.chthonios/data` |
| `ide-to-compose` | Local JVM or IDE, with Docker services running | PostgreSQL in Docker |
| `compose` | Docker, alongside the other services | PostgreSQL in Docker |

For a disposable run, follow [Try it](iam-realms.md#try-it). For a blank persistent run, use
`standalone` with `--chthonios.home=/path/to/new-directory`. Flyway creates the IAM schema on first
start. An [older proof-of-concept database](iam-realms.md#upgrade) needs a fresh schema.

The development issuer defaults to `http://localhost:8080/iam/realms/default`. In the all-in-one
deployment a configured `server.port` sets the local port. If the published port differs, supply
`chthonios.base-url` with the origin visible to the browser, without a trailing slash,
or configure both service roots [explicitly](iam-interactive-login.md#register-an-application).
When `server.port=0` lets the OS pick the port, configure a stable public URL separately.
Standalone preserves browser sessions on restart with the same home, public URLs and keys.
In-memory loses them at JVM exit. Both Compose profiles use the same platform settings.

All four profiles log **DO NOT USE IN PRODUCTION**. They include two public development identities.

| Identity | Where it comes from | What it does |
| --- | --- | --- |
| User `chthonios`, password `chthonios` | The seeded LDAP directory | Signs in as a person |
| Client `iac`, secret `iac-dev-secret` | The [development client](iam-realms.md#the-development-client) configured in the default realm | Checks personal access tokens (PATs) and looks up groups with `iam:groups`. It cannot act for users. |

**The bcrypt hash in the profile belongs to the IAC client.** IAM checks the supplied secret against
that hash. IAC needs the original secret to authenticate itself. The user's password is checked by LDAP.

## Which switch does what?

The property names below all start with `chthonios.service.`.

| Property | Local profiles | Default outside those profiles |
| --- | --- | --- |
| `iam.password-for-token` | `everyone` | `service-accounts` |
| `iac.basic-auth` | `true` | `false` |
| `cli.basic-auth` | `true` | `false` |
| `iac.interactive-auth` | `true` | `true` |
| `iam.realms.<realm>.providers.<id>.admission` | Omission permits all provider users | Explicit policy required |

IAM controls who may [exchange a password for a token](directory-client-credentials.md#turn-it-on-or-off).
Use `nobody` to disable password exchange for all users, including service accounts. Registered OAuth
clients such as `iac` can still authenticate. A realm can override the global setting.

IAC and the CLI separately control [HTTP Basic sign-in](service-authentication.md#basic-sign-in).
When enabled, each Basic request asks the first trusted realm for a 10-second token for IAC.
IAM must allow the exchange for that user. IAC still checks scopes and RoleBindings.
With Basic disabled, the endpoint returns 401 for Basic credentials without prompting the browser.
Users can still request tokens directly from IAM if its policy allows it.

## Configure BTA, test, stage or production

Select your environment's configuration explicitly. Leaving the profile unset starts `standalone`.
The environment names above do not select preconfigured profiles.

This example covers authentication for one realm. Supply the placeholders from the environment
and its secret store. Configure the directory, database and messaging services separately.

```properties
chthonios.service.iam.base-url=${IAM_BASE_URL}
chthonios.service.iam.keys.passphrase=${IAM_KEY_PASSPHRASE}
chthonios.service.iam.password-for-token=service-accounts
chthonios.service.iam.audience=${IAM_AUDIENCE}
chthonios.service.iac.audience=${IAC_AUDIENCE}

chthonios.service.iam.realms.default.clients[0].id=iac
chthonios.service.iam.realms.default.clients[0].secret=${IAC_SECRET_HASH}
chthonios.service.iam.realms.default.clients[0].audiences=${IAM_AUDIENCE}
chthonios.service.iam.realms.default.clients[0].scopes=iam:groups

chthonios.service.iac.client.id=iac
chthonios.service.iac.client.secret=${IAC_SECRET}
chthonios.service.iac.basic-auth=false
chthonios.service.cli.basic-auth=false
```

- Set `IAM_BASE_URL` to IAM's public HTTPS URL including its path, with no trailing slash.
  Use the same URL and audience identifiers on IAM and IAC.
- Set a stable `IAM_KEY_PASSPHRASE` before the first start. All IAM instances in that environment
  need the same value to read signing keys, refresh grants and encrypted external identity data. Keep a backup.
- Generate a different `IAC_SECRET` per environment. Put its [encoded hash](service-authentication.md#configure-iac),
  including the `{bcrypt}` prefix, in `IAC_SECRET_HASH`. IAC requires its client ID and secret at startup.
  Register the client in each trusted realm and preserve any other entries in the client list.
- Review [grants](iam-realms.md#grants-and-scopes) and [RoleBindings](service-authentication.md#scopes-and-rolebindings).
  The default realm grants authenticated users both `iac:read` and `iac:write` unless you replace its defaults.

Browser and CLI device login work with both Basic switches off and with password exchange
disabled. Follow the [Stage 4 rollout](iam-interactive-login.md#roll-out-and-monitor) before
adding another application. Never deploy Stage 3 alone where Entra sign-in is required.
