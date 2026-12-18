# Directory-backed client credentials

A script or a service account can exchange its directory username and password for a short-lived access token. On the [in-memory server](iam-realms.md#try-it), use Bash and `jq` to capture the token without printing it.

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
```

`curl` asks for the password, so it is not in your shell history. In the development directory the password of `chthonios` is `chthonios`. The token comes from a standard OAuth response.

```json
{"access_token":"eyJ...","scope":"iac:read iac:write iam:tokens user:self","token_type":"Bearer","expires_in":1799}
```

In a script, read the password from your secret store and hand it to `curl` on its standard input. It is then neither in a URL nor in the list of running processes:

```sh
TOKEN=$(printf 'user = "%s:%s"\n' "$ACCOUNT" "$PASSWORD" | curl -fsS -K - -d grant_type=client_credentials \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
```

In that form, put a `\` before any `"` or `\` in the password.

## What is standard and what is ours

| Standard OAuth | Ours |
| --- | --- |
| The `client_credentials` request, so any OAuth library can send it | The client ID and secret can be a username and password |
| The ID and secret in a Basic header, or as `client_id` and `client_secret` in the form | `password-for-token` decides which users may do this |
| `scope`, and `resource` for the audience | The token's audiences and scopes come from the user's [grants](iam-realms.md#grants-and-scopes) |
| The reply and the errors | A password with `%` or `+` works in a Basic header both as `curl` sends it and percent-encoded, as OAuth says |

IAM looks for a registered client with that ID first. If there is one, the users are never tried, so **a client with a user's name stops that user swapping a password**. Otherwise IAM checks the name and password with the realm's [user sources](iam-realms.md#users). They can be users of the file, the database or the directory.

In the token, `sub` and `azp` are both the username. There is no refresh token. Ask again when the token expires, after `access-token-ttl` (30 minutes by default).

For a read-only job, request only the IAC audience and `iac:read`. This permits `get` and `list` subject to [RoleBindings](service-authentication.md#scopes-and-rolebindings).

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials -d scope=iac:read \
  -d resource=https://service-iac-v1.dev.chthonios.org \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
printf 'Authorization: Bearer %s\n' "$TOKEN" | curl -fsS -H @- http://localhost:8080/iac/kinds/Namespace
```

## When to use it

| You have | Use |
| --- | --- |
| A job that runs as a directory service account | This |
| A person trying something on a development server | This, with `everyone` |
| A script of one person, or a CI job | A [PAT](iam-realms.md#personal-access-tokens), which is limited and can be revoked |
| A service of your own | A registered [client](iam-realms.md#clients), so no directory password is involved |
| A service that acts for its users | A client that [acts for users](iam-realms.md#act-for-a-user) |

Do not use it to sign people in to an application. The application would see their passwords. Until sign-in pages arrive in stage 4, people who need new tokens must have `everyone` enabled. Existing PATs keep working.

## Turn it on or off

Set who may do it with `chthonios.service.iam.password-for-token`:

| Value | Who may swap a password for a token |
| --- | --- |
| `nobody` | No one. This turns it off |
| `service-accounts` | Service accounts only. This is the default |
| `everyone` | Every user. `standalone`, `in-memory`, `compose` and `ide-to-compose` set this |

To turn it off everywhere:

```properties
chthonios.service.iam.password-for-token=nobody
```

A realm can differ from the rest:

```properties
chthonios.service.iam.realms.partners.password-for-token=nobody
```

Restart IAM after a change. Registered clients are not affected by this setting, and tokens already issued work until they expire.

A service account is a user marked as one in the file or database, or one in the directory under `chthonios.adapter.ldap.user.searchbase.service.accounts`. If people have the same search base, nobody in the directory counts as a service account. The development directory uses the same base for both.

[HTTP Basic sign-in at IAC](service-authentication.md#basic-sign-in) has a separate switch. Turning it off leaves password exchange at IAM available according to the table above.

## When it is refused

| Reply | Meaning |
| --- | --- |
| 401 `invalid_client` | The name is unknown, the password is wrong, or `password-for-token` does not allow this user. The reply does not say which. If no directory user gets in, check [`active-directory`](iam-realms.md#before-the-first-start) |
| 400 `invalid_scope` or `invalid_target` | The user is granted none of the scopes or resources asked for, or nothing at all |
| 400 `invalid_request` | The request has a query string, or a field that cannot be used. Send everything in the form or the header |
| 503 `temporarily_unavailable` | The directory or database cannot answer, or a search base does not exist. This is never reported as a wrong password |
