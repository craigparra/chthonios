# Clients and machine tokens

How a script or a service gets a token without a browser. The examples use `BASE`, `REALM`, `TOKEN` and the `bearer`
function from [Try it](index.md#try-it).

## Choose a credential

| You have | Use |
| --- | --- |
| A job that runs as a directory service account | [Password exchange](#exchange-a-password-for-a-token) |
| A person trying something on a development server | Password exchange, with `everyone` |
| A script of one person, or a CI job | A [PAT](personal-access-tokens.md#make-use-and-revoke-one), which is limited and can be revoked |
| A service of your own | A registered [client](#registered-clients), so no directory password is involved |
| A service that acts for its users | A client that [acts for users](#act-for-a-user) |

Do not use password exchange to sign people in to an application. The application would see their passwords. Use
[interactive login](login.md) for people. Existing PATs keep working.

## Registered clients

A confidential client uses its own ID and secret with the request in [Try it](index.md#try-it).
Its tokens have the subject `client:` followed by its ID. The same target restriction applies.
A client's scope ceiling applies across all its allowed IAC audiences. Use separate registrations
for different privileges. Configure [public clients](login.md#session-and-sign-in-settings)
separately.

**A client with a user's name stops that user swapping a password for a token**, because clients are checked first. A client ID has only printable ASCII characters, and its capitals count.

### Act for a user

A client with `acts-for-users` can get a token for any user it names, without the user's password. Give this only to a
service that has already checked who the user is. Start with [realms.yml](set-up.md#describe-realms-in-a-file) and
enter the secret you chose for `launch-pad`.

```sh
ACTING=$(curl -fsS -u launch-pad "$REALM/oauth2/token" \
  -d grant_type=urn:ietf:params:oauth:grant-type:token-exchange \
  -d subject_token_type=urn:chthonios:params:oauth:token-type:username \
  -d subject_token=chthonios | jq -er .access_token)
bearer "$ACTING" "$BASE/iac/kinds/Namespace"
```

The token lasts 10 seconds. It holds the user's grants, cut to the client's own audiences and scopes. Its `sub` is the
user, its `azp` is the client, and `act` also names the client. It cannot manage PATs or administer the realm. The log
has a line for each such token, with the realm, the client, the user and the token's `jti`.

This is the only kind of token exchange. Exchanging one token for another is refused. So is the `audience` parameter:
name the audience with `resource`.

### Development clients

The `standalone`, `in-memory`, `compose` and `ide-to-compose` profiles register these clients in `default`. One more,
`user-identities` with IAM's audience and `iam:identities`, ships commented out with the rest of the [Teams
settings](../messaging/users.md#in-deployment-all).

| ID | Secret | Audience | Scopes | Acts for users |
| --- | --- | --- | --- | --- |
| `iac` | `iac-dev-secret` (**for development only**) | IAM | `iam:groups` | No |
| `user-directory` | `user-directory-dev-secret` (**for development only**) | IAM | `iam:directory` | No |
| `user-notify` | `user-notify-dev-secret` (**for development only**) | User directory | `user:resolve` | No |
| `notify-message` | `notify-message-dev-secret` (**for development only**) | Message gateway | `message:send` | No |

`iac` can introspect tokens and look up groups. The [user directory](../messaging/users.md#iam-source) signs in as
`user-directory` to list the realm's file and database users. A notification service signs in as `user-notify` to
[resolve recipients](../messaging/users.md#resolving-recipients), which returns people's email addresses, phone
numbers and chat targets. [api-notify](../messaging/notify.md) resolves as `user-notify` and sends through the message
gateway as `notify-message`. Keep these secrets out of other deployments.

## Exchange a password for a token

A script or a service account can exchange its directory username and password for a short-lived access token.

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
```

`curl` asks for the password, so it is not in your shell history. In the development directory the password of
`chthonios` is `chthonios`. The token comes from a standard OAuth response.

```json
{"access_token":"eyJ...","scope":"iac:read iac:write iam:tokens user:self","token_type":"Bearer","expires_in":1799}
```

In a script, read the password from your secret store and hand it to `curl` on its standard input. It is then neither
in a URL nor in the list of running processes:

```sh
TOKEN=$(printf 'user = "%s:%s"\n' "$ACCOUNT" "$PASSWORD" | curl -fsS -K - -d grant_type=client_credentials \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
```

In that form, put a `\` before any `"` or `\` in the password.

### What Chthonios adds to OAuth

| Standard OAuth | Chthonios |
| --- | --- |
| The `client_credentials` request, so any OAuth library can send it | The client ID and secret can be a username and password |
| The ID and secret in a Basic header, or as `client_id` and `client_secret` in the form | `password-for-token` decides which users may do this |
| `scope`, and `resource` for the audience | The token's audiences and scopes come from the user's [grants](users-and-grants.md#grants-and-scopes) |
| The reply and the errors | A password with `%` or `+` works in a Basic header both as `curl` sends it and percent-encoded, as OAuth says |

IAM looks for a registered client with that ID first. If there is one, the users are never tried, so **a client with a
user's name stops that user swapping a password**. Otherwise IAM checks the name and password with the realm's [user
sources](users-and-grants.md#users). They can be users of the file, the database or the directory.

In the token, `sub` and `azp` are both the username. There is no refresh token. Ask again when the token expires,
after `access-token-ttl` (30 minutes by default).

For a read-only job, request only the IAC audience and `iac:read`. This permits `get` and `list` subject to
[RoleBindings](iac-access.md#scopes-and-rolebindings).

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials -d scope=iac:read \
  -d resource=https://service-iac-v1.dev.chthonios.org \
  http://localhost:8080/iam/realms/default/oauth2/token | jq -er .access_token)
printf 'Authorization: Bearer %s\n' "$TOKEN" | curl -fsS -H @- http://localhost:8080/iac/kinds/Namespace
```

### Turn password exchange on or off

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

Restart IAM after a change. Registered clients are not affected by this setting, and tokens already issued work until
they expire.

A service account is a user marked as one in the file or database, or one in the directory under
`chthonios.adapter.ldap.user.searchbase.service.accounts`. If people have the same search base, nobody in the
directory counts as a service account. The development directory uses the same base for both.

[HTTP Basic sign-in at IAC](iac-access.md#basic-sign-in) has a separate switch. Turning it off leaves password
exchange at IAM available according to the table above.

### When it is refused

| Reply | Meaning |
| --- | --- |
| 401 `invalid_client` | The name is unknown, the password is wrong, or `password-for-token` does not allow this user. The reply does not say which. If no directory user gets in, check [`active-directory`](set-up.md#before-others-can-reach-it) |
| 400 `invalid_scope` or `invalid_target` | The user is granted none of the scopes or resources asked for, or nothing at all |
| 400 `invalid_request` | The request has a query string, or a field that cannot be used. Send everything in the form or the header |
| 503 `temporarily_unavailable` | The directory or database cannot answer, or a search base does not exist. This is never reported as a wrong password |
