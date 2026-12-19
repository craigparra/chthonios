# Set up IAM

How to choose a local profile, and what to configure before other people can reach the server.

- [Run locally](#run-locally)
- [Before others can reach it](#before-others-can-reach-it)
- [Example settings for one realm](#example-settings-for-one-realm)
- [Describe realms in a file](#describe-realms-in-a-file)
- [Sign-in switches](#sign-in-switches)

## Run locally

The all-in-one application (`deployment-all`) includes the IAM and IAC settings for all four profiles.

| Spring profile | Where the app runs | Where data lives |
| --- | --- | --- |
| `in-memory` | Local JVM, no Docker | H2 in memory, empty on each start |
| `standalone` (default) | Local JVM, no Docker | H2 files under `~/.chthonios/data` |
| `ide-to-compose` | Local JVM or IDE, with Docker services running | PostgreSQL in Docker |
| `compose` | Docker, alongside the other services | PostgreSQL in Docker |

For a disposable run, follow [Try it](index.md#try-it). For a blank persistent run, use
`standalone` with `--chthonios.home=/path/to/new-directory`. Flyway creates the IAM schema on first
start. An [older proof-of-concept database](operations.md#upgrade) needs a fresh schema.

The development issuer defaults to `http://localhost:8080/iam/realms/default`. In the all-in-one
deployment a configured `server.port` sets the local port. If the published port differs, supply
`chthonios.base-url` with the origin visible to the browser, without a trailing slash,
or configure both service roots [explicitly](login.md#register-an-application).
When `server.port=0` lets the OS pick the port, configure a stable public URL separately.
Standalone preserves browser sessions on restart with the same home, public URLs and keys.
In-memory loses them at JVM exit. Both Compose profiles use the same platform settings.

All four profiles log **DO NOT USE IN PRODUCTION**. They include two public development identities.

| Identity | Where it comes from | What it does |
| --- | --- | --- |
| User `chthonios`, password `chthonios` | The seeded LDAP directory | Signs in as a person |
| Client `iac`, secret `iac-dev-secret` | The [development client](clients.md#development-clients) configured in the default realm | Checks personal access tokens (PATs) and looks up groups with `iam:groups`. It cannot act for users. |

**The bcrypt hash in the profile belongs to the IAC client.** IAM checks the supplied secret against
that hash. IAC needs the original secret to authenticate itself. The user's password is checked by LDAP.

## Before others can reach it

1. **Set `chthonios.service.iam.base-url`** to the address callers use, including the API path, such as `https://chthonios.example.org/iam`. Every token's issuer is this address, then `/realms/` and the realm's name. The request's `Host` header never changes it. Changing it later makes every token already issued invalid.
2. **Set `chthonios.service.iam.keys.passphrase`**, the same on every instance, and keep a copy. It protects signing keys, interactive grants, external identity mappings and membership snapshots in the database. The default is `changeit`, and the log has a warning when a realm's first key is made with it. Changing it after the first key exists has the same effect as losing it: see [Keys](operations.md#replace-signing-keys).
3. **Set `chthonios.adapter.ldap.active-directory=false` if your directory is not Active Directory.** Outside the development and Compose profiles it is `true`, which adds a search rule that only Active Directory knows. With OpenLDAP no user is then found: every directory user gets a 401, and the log says nothing. Expect the same from any other directory.
4. **Set the search bases of your directory**, above all `chthonios.adapter.ldap.user.searchbase.service.accounts`. Its default is a base in the development directory. If a search base does not exist, every realm request that has to ask the directory gets a 503, and the log names the property to check.
5. **Grant `iam:admin` to someone** if you want to use the [administration](operations.md#administer-a-realm) endpoints. Nobody has it at first. Read [what it allows](users-and-grants.md#grants-and-scopes) before you do.
6. **Keep the instances' clocks together**: within 5 seconds for tokens, and within about a minute for keys.
7. **Keep the logger `org.apache.camel.component.jms` at `INFO`.** At `DEBUG` it prints whole messages, with passwords and tokens.
8. **[Register IAC](iac-access.md#configure-iac)** in every realm it trusts and configure the matching secret on IAC.

**Keep `standalone`, `in-memory`, `compose` and `ide-to-compose` private.** `deployment-all` runs `standalone` when you name no profile. All four let every user exchange a password for a token and enable Basic sign-in at IAC. They ship clients with published secrets that can read anyone's groups in `default` and list its file and database users.

## Example settings for one realm

Select your environment's configuration explicitly. Leaving the profile unset starts `standalone`.
There are no ready-made profiles for test, staging or production.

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

- Generate a different `IAC_SECRET` for each environment. Put its [encoded hash](iac-access.md#configure-iac), including the
  `{bcrypt}` prefix, in `IAC_SECRET_HASH`.
- Use the same URL and audiences on IAM and IAC.
- Review [grants](users-and-grants.md#grants-and-scopes) and [RoleBindings](iac-access.md#scopes-and-rolebindings). The `default`
  realm grants every signed-in user both `iac:read` and `iac:write` until you list your own grants.

Browser and CLI sign-in work with password exchange and both Basic switches off.

## Describe realms in a file

Settings go wherever Spring Boot reads them. This local example adds an administrator, a service account, a client and
a second realm. **The `launch-pad` client can act for any user.** Omit `acts-for-users` unless you need the [acting
example](clients.md#act-for-a-user).

Replace all three `<hash>` values with separate hashes. Supply the original secret you chose for `iac` to the server
through `CHTHONIOS_SERVICE_IAC_CLIENT_SECRET`. Add `--spring.config.additional-location=file:./realms.yml` to the
[start command](index.md#try-it).

```yaml
# realms.yml
chthonios.service.iam:
  realms:
    default:
      grants:
        # These three are what the realm has when it lists no grants, so keep them if you still want them.
        - group: system:authenticated
          audience: https://service-iam-v1.dev.chthonios.org
          scopes: [iam:tokens]
        - group: system:authenticated
          audience: https://service-iac-v1.dev.chthonios.org
          scopes: [iac:read, iac:write]
        - group: system:authenticated
          audience: https://service-user-v1.dev.chthonios.org
          scopes: [user:self]
        - group: DG-Super
          audience: https://service-iam-v1.dev.chthonios.org
          scopes: [iam:admin]
      groups:
        - name: launchers
          members: [svc-launch, chthonios]
      users:
        - username: svc-launch
          password: "{bcrypt}<hash>"
          service-account: true
      clients:
        - id: iac
          secret: "{bcrypt}<hash>"
          audiences: [https://service-iam-v1.dev.chthonios.org]
          scopes: [iam:groups]
        - id: launch-pad
          secret: "{bcrypt}<hash>"
          audiences: [https://service-iac-v1.dev.chthonios.org]
          scopes: [iac:read]
          acts-for-users: true
    partners:
      sources: [db]
      password-for-token: nobody
```

Make a hash with `htpasswd -nBC 10 svc-launch`, which asks for the password. Put what follows the colon after
`{bcrypt}`. Plain text is refused: IAM does not start, and it names the property that is wrong. The encodings
`bcrypt`, `argon2`, `scrypt` and `pbkdf2` are accepted.

Realms are read at start-up. Changing them needs a restart. A list in your file replaces the whole list of a profile.
This is why the file also registers IAC. With this file, the example user also belongs to `launchers`. For examples
using `-u iac`, enter your own client secret with this file or the development secret without it. [Act for a
user](clients.md#act-for-a-user), [Administration](operations.md#administer-a-realm) and
[Keys](operations.md#replace-signing-keys) need the file. The other examples work either way.

[Reference](reference.md#settings) lists every setting.

## Sign-in switches

The property names below all start with `chthonios.service.`.

| Property | Local profiles | Default outside those profiles |
| --- | --- | --- |
| `iam.password-for-token` | `everyone` | `service-accounts` |
| `iac.basic-auth` | `true` | `false` |
| `cli.basic-auth` | `true` | `false` |
| `iac.interactive-auth` | `true` | `true` |
| `iam.realms.<realm>.providers.<id>.admission` | Omission permits all provider users | Explicit policy required |

IAM controls who may [exchange a password for a token](clients.md#turn-password-exchange-on-or-off).
Use `nobody` to disable password exchange for all users, including service accounts. Registered OAuth
clients such as `iac` can still authenticate. A realm can override the global setting.

IAC and the CLI separately control [HTTP Basic sign-in](iac-access.md#basic-sign-in).
When enabled, each Basic request asks the first trusted realm for a 10-second token for IAC.
IAM must allow the exchange for that user. IAC still checks scopes and RoleBindings.
With Basic disabled, the endpoint returns 401 for Basic credentials without prompting the browser.
Users can still request tokens directly from IAM if its policy allows it.
