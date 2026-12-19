# IAM reference

Settings, endpoints, errors and bus messages.

- [Settings](#settings)
- [Endpoints](#endpoints)
- [Administration endpoints](#administration-endpoints)
- [Errors](#errors)
- [Use the bus](#use-the-bus)
- [Protocol limits](#protocol-limits)

## Settings

Settings for all realms, under `chthonios.service.iam`:

| Property | Default | What it does |
| --- | --- | --- |
| `base-url` | `http://localhost:8080/iam` | Where callers reach IAM. Absolute, with no trailing slash, query or fragment |
| `password-for-token` | `service-accounts` (`everyone` in `standalone`, `in-memory`, `compose` and `ide-to-compose`) | Who may swap a password for a token: `nobody`, `service-accounts` or `everyone` |
| `access-token-ttl` | `30m` | How long an access token lasts |
| `groups-cache-ttl` | `5m` | How long a user's groups are remembered |
| `keys.passphrase` | `changeit` | Protects signing keys and interactive state |
| `audience` | `https://service-iam-v1.dev.chthonios.org` | IAM's own audience. IAC's is `chthonios.service.iac.audience` |

Settings for one realm, under `chthonios.service.iam.realms.<name>`. A name has only `a` to `z`, `0` to `9` and `-`.

| Property | Default | What it does |
| --- | --- | --- |
| `sources` | `file, db, ldap` | Where users come from, in order |
| `algorithm` | `RS256` | What signs tokens: `RS`, `PS` or `ES` with `256`, `384` or `512`. Changing it makes the realm's earlier tokens invalid at once |
| `password-for-token` | The setting for all realms | The same, for this realm |
| `users` | None | `username`, `password` (a hash), `service-account`, `display-name`, `email` |
| `groups` | None | `name`, `members` |
| `grants` | None. `default` has the three shown above | `user` or `group`, `audience`, `scopes` |
| `clients` | None | `id`, `secret` (a hash), `audiences`, `scopes`, `acts-for-users` |

The directory is shared by all realms. Its settings are under `chthonios.adapter.ldap`:

| Property | Default | What it does |
| --- | --- | --- |
| `user.searchbase`, `user.searchbase.privileged` | The development directory's `ou=people` | Where people are |
| `user.searchbase.service.accounts` | The same | Where service accounts are |
| `user.searchfield` | `uid` | The attribute that holds the username, such as `sAMAccountName` |
| `group.searchbase` | The development directory's `ou=groups` | Where groups are |
| `group.searchfield` | `uniqueMember` | The group attribute that lists members. Active Directory always uses `member` |
| `active-directory` | `true`, but `false` in the development and Compose profiles | Whether to use Active Directory's own search rules. Set `false` for OpenLDAP |

[Session and sign-in settings](login.md#session-and-sign-in-settings), [provider
settings](identity-providers.md#configure-a-provider) and [IAC's own settings](iac-access.md#configure-iac) are with
their tasks.

## Endpoints

These are under `{base-url}/realms/{realm}`. The operation is the name to use [on the bus](#use-the-bus).

| HTTP | Operation | Who may call it |
| --- | --- | --- |
| `POST /oauth2/token` | `token` | Confidential clients, eligible password users and registered public clients redeeming a code or refresh token |
| `POST /oauth2/device_authorization` | `device.authorize` | Registered device clients |
| `POST /browser/start`, `/browser/complete`, `/browser/resolve` | `browser.start`, `browser.complete`, `browser.resolve` | The application's registered machine client |
| `POST /oauth2/introspect` | `introspect` | Any confidential client of the realm |
| `POST /oauth2/revoke` | `revoke` | A public client revoking its refresh family or an authenticated client as described below |
| `GET /userinfo` | `userinfo` | Realm credentials. Interactive access tokens require `openid`. External sign-ins return only `sub` |
| `GET /groups` | `groups` | Any valid token, for its own subject. Another `subject` needs IAM's audience and `iam:groups` |
| `GET /directory` | `directory` | A token with IAM's audience and `iam:directory`. Lists the realm's own `file` and `db` users that sign-in reaches, not directory users |
| `GET /identities` | `identities` | A token with IAM's audience and `iam:identities`. Lists the [Entra object IDs](identity-providers.md#entra-object-ids) of the user named once in `subject`. With `provider` instead, lists everyone linked through that Entra provider, which also needs `iam:directory` |
| `GET /oauth2/jwks` | `jwks` | Everyone |
| `GET /.well-known/openid-configuration` | `discovery` | Everyone |
| `GET /tokens`, `POST /tokens`, `DELETE /tokens/{id}` | `tokens.list`, `tokens.issue`, `tokens.revoke` | A user's token with IAM's audience and `iam:tokens` |
| `/admin/...` | `admin.*` | A token with IAM's audience and `iam:admin`. See [Administration](operations.md#administer-a-realm) |

To revoke a public refresh family, post `client_id`, `token` and `token_type_hint=refresh_token` to `/oauth2/revoke`.
Access tokens cannot be withdrawn, and the owner revokes a PAT with `DELETE /tokens/{id}`.

Confidential clients send IDs and secrets in a Basic header or in the form. Public clients send only their ID for
identification. The token, introspect and revoke endpoints refuse a request with a query string, so a secret cannot
end up in an access log.

A request body may have up to 1 MiB, over HTTP and over the bus. That is enough for a group with 5,000 members. Over
HTTP, a form needs a `Content-Length` header, which `curl` and most clients send, and an upload (`multipart/...`, as
`curl -F` sends) is always refused. Both are a 400.

## Administration endpoints

| HTTP, under `/admin` | Operation | Body |
| --- | --- | --- |
| `GET /users`, `GET /users/{username}` | `admin.users.list`, `admin.users.get` | |
| `PUT /users/{username}` | `admin.users.put` | `password`, `serviceAccount`, `displayName`, `email` |
| `DELETE /users/{username}` | `admin.users.delete` | |
| `GET /groups`, `GET /groups/{name}` | `admin.groups.list`, `admin.groups.get` | |
| `PUT /groups/{name}` | `admin.groups.put` | `members` |
| `DELETE /groups/{name}` | `admin.groups.delete` | |
| `GET /grants` | `admin.grants.list` | |
| `POST /grants` | `admin.grants.create` | `user` or `group`, `audience`, `scopes` |
| `DELETE /grants/{id}` | `admin.grants.delete` | |
| `GET /clients`, `GET /clients/{clientId}` | `admin.clients.list`, `admin.clients.get` | |
| `PUT /clients/{clientId}` | `admin.clients.put` | `audiences`, `scopes`, `actsForUsers` |
| `DELETE /clients/{clientId}` | `admin.clients.delete` | |
| `POST /clients/{clientId}/secret` | `admin.clients.secret` | |
| `GET /tokens?user={username}` | `admin.tokens.list` | |
| `DELETE /tokens/{id}` | `admin.tokens.revoke` | |
| `POST /keys/rotate` | `admin.keys.rotate` | |

## Errors

A refusal is JSON with `error` and `error_description`.

| Status | `error` | Usual cause |
| --- | --- | --- |
| 400 | `invalid_request` | A missing, repeated or misspelt field, something not offered, or a body over 1 MiB |
| 400 | `invalid_scope`, `invalid_target` | None of the scopes, or none of the resources, is granted |
| 400 | `invalid_grant`, `unauthorized_client` | No such user to act for, or the client may not act for users |
| 400 | `unsupported_grant_type`, `unsupported_token_type` | Another grant, or revoking a token that still works |
| 401 | `invalid_client` | Unknown name, wrong secret, or not allowed by `password-for-token` |
| 401 | `invalid_token` | The token is missing, expired, revoked or from another realm |
| 403 | `insufficient_scope`, `access_denied` | The token is not for IAM, lacks the scope, or asks for more than it allows. Or a client calls `/tokens`, or a token that acts for a user calls `/tokens` or `/admin` |
| 404 | `user_not_found` | The realm could not find the user named in a group lookup |
| 404 | `not_found` | No such realm, endpoint or entry |
| 409 | `already_exists` | The grant exists, or the settings hold that client |
| 500 | `server_error` | A fault in IAM. The log has the cause |
| 503 | `temporarily_unavailable` | The directory or database cannot answer, or a search base is wrong. The log has the cause |

## Use the bus

Services can call the named API operations over the bus. Sign-in, authorization, device approval, callbacks and logout
pages require a browser over HTTP. The API parameters, replies and refusals match HTTP. A call without credentials is
anonymous.

```java
import org.chthonios.core.sdk.Iam;

@Autowired
private Iam iam;

String basic = Iam.basic(clientId, clientSecret);
Iam.Reply token = iam.call("default", "token", basic, Map.of("grant_type", "client_credentials"));
String bearer = Iam.bearer(token.body().get("access_token").asString());
Iam.Reply groups = iam.call("default", "groups", bearer, Map.of("subject", "bob"));
```

A refusal is a `Reply` with a `status()` of 400 or more, not an exception. The body is null where HTTP has none. When
no reply comes, such as on a timeout, `call` throws. It declares `throws Exception`, so your method has to catch or
declare it.

A message without the SDK goes to the queue `INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1`:

| Part | Holds |
| --- | --- |
| `x-chth-iam-operation` | The operation, such as `groups` |
| `x-chth-iam-realm` | The realm. `default` when left out |
| `x-chth-iam-authorization` | What HTTP has in `Authorization`, or nothing |
| Body | One JSON object with the parameters, including those that HTTP has in the path |
| `x-chth-iam-status`, in the reply | The HTTP status |

**Parameters that HTTP has in the path, the query or a form must be text.** A grant's ID is a number in replies, but you send it as text: `{"id": "7"}`. Send a list of texts to repeat a parameter, such as `resource`.

To try a message by hand, set `chthonios.cluster.passphrase` on the server and post to `/iam/exchange/realms`. The
passphrase only lets the message in. It gives the caller no rights. The reply to the post is a 200 even for a refusal:
the real status is in the `x-chth-iam-status` header.

```sh
read -rs PEER
printf 'x-chth-cluster-passphrase: %s\nx-chth-iam-authorization: Bearer %s\n' "$PEER" "$TOKEN" | \
  curl -fsS -i "$BASE/iam/exchange/realms" -H @- -H 'x-chth-iam-operation: groups' \
    -H 'Content-Type: application/json' -d '{"subject": "chthonios"}'
unset PEER
```

For operators:

- Keep the logger `org.apache.camel.component.jms` at `INFO`, as in [Before the first start](set-up.md#before-others-can-reach-it).
- **Requests carry credentials.** A broker that keeps expired messages, such as in an `ExpiryQueue`, keeps expired requests with them. Limit who can read those queues.
- **Replies can carry tokens and secrets**, so IAM sends them as non-persistent messages, which a broker does not write to its journal. Requests are persistent.
- Bus calls are not in the `http.server.requests` metrics.
- Change the queue with `chthonios.service.iam.queue.realms.uri` in IAM and `chthonios.service.iam.queue.realms.uri.sdk` in its callers. Keep `?explicitQosEnabled=true&replyToDeliveryPersistent=false` at the end of IAM's: without both options, replies are persistent.

## Protocol limits

- `POST /userinfo` is a 404. Use `GET`.
- DPoP and mutual TLS are not offered. Every token is a plain bearer token, so send it over HTTPS only.
- Exchanging one token for another is refused.
