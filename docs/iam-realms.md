# IAM realms

A realm is a set of users, groups and rules with its own issuer and signing keys. Use one to give people, scripts and services OAuth tokens, to look up a user's groups, and to issue personal access tokens (PATs). Every IAM has a realm called `default`.

IAC accepts realm access tokens and PATs over HTTP and the bus. See [Service authentication](service-authentication.md) for IAC's scopes, RoleBindings, setup and cache times.

For browser sign-in, `chth login`, external identity providers and session limits, see
[Interactive IAM login](iam-interactive-login.md).

## Try it

For local development, run the all-in-one server. Neither mode needs Docker.

- `in-memory` uses H2 in memory and starts empty each time.
- `standalone` is the default. Omit the profile argument to keep H2 files under `~/.chthonios/data`. For a blank instance use a new directory with `--chthonios.home=/path/to/new-directory`.

Both modes start an embedded directory and log **DO NOT USE IN PRODUCTION** because the development credentials are public.

```sh
mvn -pl deployment-all -am clean package -DskipTests
java -jar deployment-all/target/deployment-all-*-exec.jar --spring.profiles.active=in-memory
```

The development directory has one user, `chthonios`, whose password is `chthonios`. Get a token and ask for that user's groups. `curl` asks for the password, so it stays out of your shell history. Use Bash and `jq`. The `bearer` function gives curl the header through a pipe, keeping the token out of its argument list. Keep shell tracing off.

```sh
BASE=http://localhost:8080
REALM=$BASE/iam/realms/default
bearer() {
  local credential=$1
  shift
  curl -fsS -H @<(printf 'Authorization: Bearer %s\n' "$credential") "$@"
}
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
bearer "$TOKEN" $REALM/groups
```

```json
{"subject":"chthonios","groups":["DG-Super"]}
```

Keep this Bash session for the later examples. After a server restart, repeat the block to refresh `TOKEN`. Swapping a password for a token is our extension to OAuth. [Directory-backed client credentials](directory-client-credentials.md) explains it.

## Before the first start

Do these on every server that others can reach.

1. **Set `chthonios.service.iam.base-url`** to the address callers use, including the API path, such as `https://chthonios.example.org/iam`. Every token's issuer is this address, then `/realms/` and the realm's name. The request's `Host` header never changes it. Changing it later makes every token already issued invalid.
2. **Set `chthonios.service.iam.keys.passphrase`**, the same on every instance, and keep a copy. It protects signing keys, interactive grants, external identity mappings and membership snapshots in the database. The default is `changeit`, and the log has a warning when a realm's first key is made with it. Changing it after the first key exists has the same effect as losing it: see [Keys](#keys).
3. **Set `chthonios.adapter.ldap.active-directory=false` if your directory is not Active Directory.** Outside the development and Compose profiles it is `true`, which adds a search rule that only Active Directory knows. With OpenLDAP no user is then found: every directory user gets a 401, and the log says nothing. Expect the same from any other directory.
4. **Set the search bases of your directory**, above all `chthonios.adapter.ldap.user.searchbase.service.accounts`. Its default is a base in the development directory. If a search base does not exist, every realm request that has to ask the directory gets a 503, and the log names the property to check.
5. **Grant `iam:admin` to someone** if you want to use the [administration](#administration) endpoints. Nobody has it at first. Read [what it allows](#grants-and-scopes) before you do.
6. **Keep the instances' clocks together**: within 5 seconds for tokens, and within about a minute for keys.
7. **Keep the logger `org.apache.camel.component.jms` at `INFO`.** At `DEBUG` it prints whole messages, with passwords and tokens.
8. **[Register IAC](service-authentication.md#configure-iac)** in every realm it trusts and configure the matching secret on IAC.

**Keep `standalone`, `in-memory`, `compose` and `ide-to-compose` private.** `deployment-all` runs `standalone` when you name no profile. All four let every user exchange a password for a token and enable Basic sign-in at IAC. They ship clients with published secrets that can read anyone's groups in `default` and list its file and database users.

## Configuration

Settings go wherever Spring Boot reads them. This local example adds an administrator, a service account, a client and a second realm. **The `launch-pad` client can act for any user.** Omit `acts-for-users` unless you need the [acting example](#act-for-a-user).

Replace all three `<hash>` values with separate hashes. Supply the original secret you chose for `iac` to the server through `CHTHONIOS_SERVICE_IAC_CLIENT_SECRET`. Add `--spring.config.additional-location=file:./realms.yml` to the in-memory start command above.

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

Make a hash with `htpasswd -nBC 10 svc-launch`, which asks for the password. Put what follows the colon after `{bcrypt}`. Plain text is refused: IAM does not start, and it names the property that is wrong. The encodings `bcrypt`, `argon2`, `scrypt` and `pbkdf2` are accepted.

Realms are read at start-up. Changing them needs a restart. A list in your file replaces the whole list of a profile. This is why the file also registers IAC. With this file, the example user also belongs to `launchers`. For examples using `-u iac`, enter your own client secret with this file or the development secret without it. [Act for a user](#act-for-a-user), [Administration](#administration) and [Keys](#keys) need the file. The other examples work either way.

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

## Users

IAM asks a realm's sources in order. **The first source that knows a name wins.** A wrong password stops there. A later source is never tried.

| Source | Holds |
| --- | --- |
| `file` | The realm's `users` setting |
| `db` | Users made with the administration endpoints |
| `ldap` | The directory. In Active Directory only people count: computers, contacts, managed service accounts and disabled accounts are unknown |

- **Whoever can add a user to a source that comes before LDAP can take over a directory username.** The default order puts `db` first, so this includes everyone with `iam:admin`. The new user's password counts instead of the directory's, and the directory's groups no longer do.
- **`sources: [file, ldap, db]` stops a database password from replacing an account that the directory finds, and nothing more.** Database users then need the directory to be up. If the directory account is deleted, or is disabled in Active Directory, the directory does not know the name and IAM goes on to the database. A database user of that name then becomes that person, with the grants and groups that list the name. The order also does not limit `iam:admin`, which [can act as any user](#grants-and-scopes).
- A source that cannot answer gives a 503, not "unknown user". Users in an earlier source are unaffected, so a `file` account still works while the directory is down.
- **A directory username that is used again inherits what IAM keeps for the earlier person**: the grants that name the user, the memberships of file and database groups, and the PATs that have not expired. IAM is not told when a directory account is deleted. Before you give a username to someone else, remove those grants and memberships and [revoke the PATs](#find-and-revoke-pats).
- Usernames ignore capitals. Tokens use the source's own spelling.
- A name with `:`, a control character, or a space at either end is never found.
- **A name that several directory entries have stops there**: nobody can use it, and IAM does not go on to a later source. Signing in is a 401, the owner's PATs are inactive, a group lookup is a 404, and the log has a warning with the entries. An earlier source that knows the name still wins.

A service account is a user marked `service-account` in the file or database. In the directory it is one whose closest search base is `user.searchbase.service.accounts`. If that base is also a base for people, nobody in the directory is a service account.

## Groups

A user's groups are those of the source that knows the user, plus the realm's file and database groups that list the user. File and database groups can list users from any source, and they apply whatever `sources` says.

- Groups inside other directory groups are followed.
- Active Directory's primary group, usually `Domain Users`, is not returned.
- Groups are never in a token, because a user can have thousands. Look them up with `GET /groups`.
- **A change to a group can take up to `groups-cache-ttl` to show.** This is also true of scopes held through a group, for new tokens and for PATs. A change made through administration shows at once on the instance that made it, but not on the others.

## Grants and scopes

A grant gives a user or a group an audience and scopes for it. An audience is the service a token is for. All the grants that match a user are added together, from the file and the database. The group `system:authenticated` means every user of the realm. IAM never lists it as a group. IAC also recognises it in RoleBindings across all trusted realms. Group names in grants must match exactly, capitals included.

| Scope | Allows | Granted at first |
| --- | --- | --- |
| `iam:tokens` | Managing your own PATs | Yes |
| `iam:admin` | Administration. **It can act as any user of the realm and grant anything to anyone** | No |
| `iam:groups` | Looking up another user's groups | No. Meant for services |
| `iam:directory` | Listing the realm's own file and database users with `GET /directory`. The [user directory](api-user.md) uses it | No. Meant for services |
| `iam:identities` | Reading the Microsoft Entra object IDs a user signed in with, with `GET /identities` | No. Meant for services |
| `iac:read`, `iac:write` | IAC `get` and `list` accept either scope. Other verbs require `iac:write`. RoleBindings still apply | Yes |
| `user:self` | Reading your own profile and links in the [user directory](api-user.md#identity-and-scopes), and connecting your own accounts | Yes |
| `user:directory` | Searching people and reading their cards and the organisation tree in the user directory | No |
| `user:profile` | Reading anyone's profile in the user directory, including service and privileged accounts | No |
| `user:links:admin` | Asserting, suspending and revoking anyone's [linked accounts](api-user.md#linked-accounts), including the owners of service and privileged accounts. A client may hold it | No |
| `user:resolve` | [Resolving](api-user.md#resolving-recipients) users and groups into people's addresses and preferences. Only a client may use it. Grant it only to notification services | No. Meant for services |
| `user:notify` | [Sending a notification](api-notify.md#sending-a-notification) to people and groups in your realm. Grant it to producing services. A person may hold it | No |
| `user:notify:admin` | Reading, overriding and clearing your realm's [notification types](api-notify.md#types). A client may hold it | No |

**Give `iam:admin` only to people you trust with every account in the realm.** Its holder can register a client that acts for users, and then get a token for any user without a password, as often as they like.

Only `default` has grants at first. In another realm no user gets a token until you add some. A client needs no grant: it gets the `audiences` and `scopes` it was registered with.

**Name `resource` when you ask for a token for IAC.** A token requested without `resource` carries every audience the caller is granted. In a `default` realm with no grants of its own, that now includes the user directory's audience as well as IAM's and IAC's. IAC refuses any token that has an audience other than its own and IAM's, so it refuses such a token. The `chth` CLI already names `resource`. A token you use only with IAM, such as the one in [Try it](#try-it), still works.

**Put the service's name in every scope, such as `iac:read`.** A token has one list of scopes for all its audiences, so a plain `read` meant for one service would also count at another.

A client credentials request can ask for less with `scope` (space-separated) and `resource`
(an audience, repeated for several). IAM returns the intersection with the grants and refuses
an empty result. A request spanning two distinct IAC audiences fails with `invalid_target`,
even when omitting `resource` would select both. Select one application explicitly.
IAM's own audience can accompany it.

With `grant_type=client_credentials`, send `token_lifetime=10` for a token that lasts 10 seconds. The value must be a whole number of seconds from 1 up to `access-token-ttl`. An invalid value, a repeated field or a lifetime on a token exchange gives a 400 `invalid_request`. An exchange always gives a 10-second token.

## Clients

A confidential client uses its own ID and secret with the request in [Try it](#try-it).
Its tokens have the subject `client:` followed by its ID. The same target restriction applies.
A client's scope ceiling applies across all its allowed IAC audiences. Use separate registrations
for different privileges. Configure [public clients](iam-interactive-login.md#realm-controls)
separately.

**A client with a user's name stops that user swapping a password for a token**, because clients are checked first. A client ID has only printable ASCII characters, and its capitals count.

### The development client

The `standalone`, `in-memory`, `compose` and `ide-to-compose` profiles register these clients in `default`. One more, `user-identities` with IAM's audience and `iam:identities`, ships commented out with the rest of the [Teams settings](api-user.md#in-deployment-all).

| ID | Secret | Audience | Scopes | Acts for users |
| --- | --- | --- | --- | --- |
| `iac` | `iac-dev-secret` (**for development only**) | IAM | `iam:groups` | No |
| `user-directory` | `user-directory-dev-secret` (**for development only**) | IAM | `iam:directory` | No |
| `user-notify` | `user-notify-dev-secret` (**for development only**) | User directory | `user:resolve` | No |
| `notify-message` | `notify-message-dev-secret` (**for development only**) | Message gateway | `message:send` | No |

`iac` can introspect tokens and look up groups. The [user directory](api-user.md#iam-source) signs in as `user-directory` to list the realm's file and database users. A notification service signs in as `user-notify` to [resolve recipients](api-user.md#resolving-recipients), which returns people's email addresses, phone numbers and chat targets. [api-notify](api-notify.md) resolves as `user-notify` and sends through the message gateway as `notify-message`. Keep these secrets out of other deployments.

### Act for a user

A client with `acts-for-users` can get a token for any user it names, without the user's password. Give this only to a service that has already checked who the user is. Start with [realms.yml](#configuration) and enter the secret you chose for `launch-pad`.

```sh
ACTING=$(curl -fsS -u launch-pad "$REALM/oauth2/token" \
  -d grant_type=urn:ietf:params:oauth:grant-type:token-exchange \
  -d subject_token_type=urn:chthonios:params:oauth:token-type:username \
  -d subject_token=chthonios | jq -er .access_token)
bearer "$ACTING" "$BASE/iac/kinds/Namespace"
```

The token lasts 10 seconds. It holds the user's grants, cut to the client's own audiences and scopes. Its `sub` is the user, its `azp` is the client, and `act` also names the client. It cannot manage PATs or administer the realm. The log has a line for each such token, with the realm, the client, the user and the token's `jti`.

This is the only kind of token exchange. Exchanging one token for another is refused. So is the `audience` parameter: name the audience with `resource`.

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
| `GET /identities` | `identities` | A token with IAM's audience and `iam:identities`. Lists the [Entra object IDs](#entra-object-ids) of the user named once in `subject` |
| `GET /oauth2/jwks` | `jwks` | Everyone |
| `GET /.well-known/openid-configuration` | `discovery` | Everyone |
| `GET /tokens`, `POST /tokens`, `DELETE /tokens/{id}` | `tokens.list`, `tokens.issue`, `tokens.revoke` | A user's token with IAM's audience and `iam:tokens` |
| `/admin/...` | `admin.*` | A token with IAM's audience and `iam:admin`. See [Administration](#administration) |

To revoke a public refresh family, post `client_id`, `token` and `token_type_hint=refresh_token` to `/oauth2/revoke`. Access tokens cannot be withdrawn, and the owner revokes a PAT with `DELETE /tokens/{id}`.

Confidential clients send IDs and secrets in a Basic header or in the form. Public clients send only their ID for identification. The token, introspect and revoke endpoints refuse a request with a query string, so a secret cannot end up in an access log.

A request body may have up to 1 MiB, over HTTP and over the bus. That is enough for a group with 5,000 members. Over HTTP, a form needs a `Content-Length` header, which `curl` and most clients send, and an upload (`multipart/...`, as `curl -F` sends) is always refused. Both are a 400.

Look up another user's groups as a service:

```sh
SERVICE=$(curl -fsS -u iac -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
bearer "$SERVICE" "$REALM/groups?subject=chthonios"
```

If `groups` returns 404, check the `error` field before using the result. Only `user_not_found` means the user has no groups to count. Any other 404 can mean the realm or endpoint is missing. If access depends on those groups, refuse the request with 503 and leave the result out of the cache.

### Entra object IDs

A provider is a Microsoft Entra provider when its `issuer-uri` is exactly `https://login.microsoftonline.com/<tenant ID>/v2.0`, with the tenant's GUID. Nothing else marks it, whatever `groups-from` is. Issuers of national clouds, such as `login.microsoftonline.us`, and the shared `common` and `organizations` issuers are not treated as Entra.

At each sign-in through an Entra provider, IAM:

- refuses a token whose `tid` claim is present and names another tenant
- records the user's object ID from the `oid` claim with the link, encrypted like the rest of it. A provider with `groups-from: graph` refuses a sign-in without a valid `oid`, as before. Any other Entra provider signs the user in and records nothing when `oid` is missing or is not a GUID
- refuses a sign-in whose `oid` differs from the one already recorded for that link. A later sign-in without a valid `oid` keeps the recorded one, except through a `groups-from: graph` provider, which refuses it

IAM asks an Entra provider for the scopes `openid profile`, because Entra puts `oid` in an ID token only with `profile`. Users may see the profile scope when they consent. Every other provider is asked for `openid` alone.

**Upgrade with every IAM replica stopped, and back up IAM's database first.** Once a new replica records an object ID, an old replica refuses that user's sign-in, deletes their browser session and revokes their refresh tokens. This hits Entra providers whose groups do not come from Graph. Stop every old replica before starting new ones. Going back needs the backup, or the Entra users stay locked out.

**Links made before IAM recorded object IDs gain one at their next sign-in.** Until then `GET /identities` leaves them out. Sign-in references issued before that keep working once every IAM replica runs the new version. Stop every old replica first, as above.

A service with IAM's audience and `iam:identities` reads them:

```sh
bearer "$SERVICE" "$REALM/identities?subject=alice"
```

```json
[{"provider": "entra", "issuer": "https://login.microsoftonline.com/<tenant ID>/v2.0", "tenant": "<tenant ID>", "oid": "<object ID>"}]
```

`subject` is the realm subject exactly as tokens name it. With [`ldap.link=true`](iam-interactive-login.md#configure-a-provider) that is the directory username, as here. Without it IAM gives the person a separate subject, `external-<UUID>`, which this endpoint also answers for but which no [user directory](api-user.md) lists, so that person cannot [link Teams](api-user.md#teams-links). The list has one entry for each link through an enabled Entra provider that has an object ID. It is empty for a user with none, and for a name the realm does not know. A link made through an `ldap` mapping is listed only while that mapping is unchanged and the directory still gives the same account for it, so a reused username never shows its previous holder's object ID, and the reply is a 503 while the directory cannot answer. Admission is not checked again: someone whom `admission.allowed-groups` has since shut out is still listed, because the entry still names their own Entra account. The tenant is in lower case. A missing, empty or repeated `subject` is a 400 `invalid_request`. IAM never logs object IDs.

### Errors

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

## Check a token in your service

Chthonios services can use [the shared checker](service-authentication.md#add-token-checks-to-a-service). Other services need the following checks.

An access token is a JWT. This is what one for `chthonios` holds:

```json
{
  "iss": "http://localhost:8080/iam/realms/default",
  "sub": "chthonios",
  "azp": "chthonios",
  "aud": ["https://service-iac-v1.dev.chthonios.org", "https://service-iam-v1.dev.chthonios.org", "https://service-user-v1.dev.chthonios.org"],
  "scope": "iac:read iac:write iam:tokens user:self",
  "iat": 1797200000, "nbf": 1797200000, "exp": 1797201800,
  "jti": "0b9e6d3c-5f0e-4f0e-9d5b-2f6b8f5f7a11"
}
```

1. Check the signature with the keys from `GET /oauth2/jwks`, and accept only the realm's algorithm.
2. Check `iss`, `exp` and every entry in `aud`. Require your audience and reject unapproved companions.
   IAC permits only IAM alongside its own audience. Reject ID tokens as service credentials.
3. **Check `scope` too.** A token can carry your audience and no scopes at all.
4. For group rules, [look up the subject as a service](#endpoints) and apply any PAT limit.
   When the verified credential includes `evidence_id` and `evidence_exp`, pass `evidence_id`
   with the subject, verify the echoed ID and reject expired evidence even on cache hits.
   A missing or mismatched reference must never trigger a password-source lookup.

A PAT starts with `pat-` and is not a JWT. Send it to `/oauth2/introspect` as a client, then check `active`, `aud` and `scope` in the reply. Any authenticated confidential client may do this for PATs and access tokens. Here it is with the one from [Try it](#try-it):

```sh
printf %s "$TOKEN" | curl -fsS -u iac --data-urlencode token@- $REALM/oauth2/introspect
```

For a PAT with a group limit, introspection also returns `group_limit`. If you look up groups as a service, count only the user's current groups that are in this list. Compare the names without regard to capitals. An empty list allows no groups. An absent field means there is no limit. This applies to PATs made before realms too.

**A locally checked access token can retain its scopes until expiry**, even if its user or
client is deleted or loses a grant. External credentials are also bounded by evidence expiry.

## Personal access tokens

A PAT is a token that a user makes for a script. An external sign-in binds a PAT and its
children to [the same provider and membership evidence](iam-interactive-login.md#access-changes-and-errors).
Check the returned expiry, particularly for short-lived claim snapshots.
A PAT can never do more than the token that made it, nor more than its owner is granted at the moment it is used. If it is limited to some groups, only those groups count. It stops working while its owner cannot be found.

```sh
PAT_REPLY=$(bearer "$TOKEN" -H 'Content-Type: application/json' $REALM/tokens -d '{
  "name": "nightly build",
  "audience": ["https://service-iac-v1.dev.chthonios.org"],
  "scope": ["iac:read"],
  "groups": [],
  "expires": '$(( ($(date +%s) + 30 * 86400) * 1000 ))'
}')
PAT=$(printf %s "$PAT_REPLY" | jq -er .token)
bearer "$PAT" "$BASE/iac/kinds/Namespace"
bearer "$PAT" $REALM/groups
bearer "$TOKEN" $REALM/tokens
bearer "$TOKEN" -X DELETE "$REALM/tokens/$(printf %s "$PAT_REPLY" | jq -er .id)"
```

Only the creation response includes the token. The example reads namespaces in IAC without any group memberships, then revokes the PAT. IAC can remember a successful check for [one minute](service-authentication.md#when-iam-is-down).

| Field | Needed | When left out |
| --- | --- | --- |
| `name` | Yes | |
| `audience` | Yes | |
| `scope` | No | All the scopes the calling token holds for those audiences, as far as `groups` allows |
| `groups` | No | No limit beyond the calling token's own. An empty list means no groups |
| `expires` | No | `access-token-ttl` from now. It is in epoch milliseconds, at most a year ahead. A PAT made with another PAT ends no later than that one |

- **`groups` limits what the PAT can do, not only what `GET /groups` shows.** Grants to groups outside the list do not count, neither when the PAT is made nor when it is used. Grants to the owner, and to `system:authenticated`, always count. So if you hold `iam:admin` only through `DG-Super`, a PAT without `DG-Super` in its list cannot have it. Asking for it is a 403.
- If the owner leaves a group in the list, the PAT loses what that group gave it.
- For PATs made before realms, a group limit restricts `GET /groups` and IAC RoleBindings. IAM starts with the shipped scopes for the original audiences and checks the owner's grants without applying the group limit to them. A new PAT made with an old one follows the rule above.
- **A PAT made with a PAT cannot outlive it.** Asking for a later `expires` is a 403. To renew a PAT, sign in again and make a new one.
- `groups` may name only groups you are in. If you make the PAT with another PAT that has a limit, they must be within that limit too. Any other name is a 403.
- A misspelt field is refused, so it cannot quietly make a wider PAT.
- A client cannot have PATs. A token that acts for a user cannot manage them.

## Administration

These endpoints administer the users, groups, grants, clients and PATs a realm keeps in the database. They neither list nor change what the settings hold. They need a token with IAM's audience and `iam:admin`, which the `realms.yml` above grants to the group `DG-Super`, so start the server with that file for these examples. A client or a PAT may hold it. A token that acts for a user may not administer. Each change is logged with who made it.

Get a new token after you are granted the scope. Then make a user, a group with the user in it, and a grant for the group. The password is read without showing it, and is not in the command:

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
read -rs NEW_PASSWORD
printf %s "$NEW_PASSWORD" | jq -Rs '{password: ., displayName: "Bob"}' | \
  bearer "$TOKEN" -X PUT "$REALM/admin/users/bob" -H 'Content-Type: application/json' -d @-
unset NEW_PASSWORD
bearer "$TOKEN" -X PUT "$REALM/admin/groups/operators" \
  -H 'Content-Type: application/json' -d '{"members": ["bob"]}'
bearer "$TOKEN" "$REALM/admin/grants" -H 'Content-Type: application/json' -d '{
  "group": "operators", "audience": "https://ops.example.org", "scopes": ["ops:restart"]}'
```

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

A `PUT` creates or replaces the whole entry. Two things are kept: a user's password when you send none, and a client's secret. IAM makes the secret and shows it once, in the reply that creates the client or replaces the secret. To change a grant, delete it and make it again.

Names have 1 to 256 characters, with none of `: / \ ; %`, no control characters, no invisible characters, and no space at either end. A client ID also has only printable ASCII. A password has at most 72 bytes.

Before you change users and groups:

- **You can create a database user whom an earlier source hides**: the file, or the directory if `ldap` comes before `db`. The password you set has no effect. Deleting it removes the real user's database grants and group memberships and revokes their PATs.
- **After you delete a user, wait `access-token-ttl` before you use the name again.** An old token of the deleted user passes for the new one. It could even make a PAT, which lasts much longer.
- Deleting a group deletes every database grant that names it, also one meant for a directory group of that name.
- Clients in the settings win over the database. Creating or changing one of that name is a 409.

## Keys

Each realm makes its first key when it is first needed. Every instance reads the keys from the database, and remembers them for a minute. Replace a key like this:

```sh
bearer "$TOKEN" -X POST $REALM/admin/keys/rotate
```

The new key is published at once and signs after 2 minutes, when every instance and service can know it. The old key is accepted until the last token it signed has expired.

- **After a leak, delete the realm's keys** with the statement below. Rotation leaves the leaked key valid for `access-token-ttl` plus 5 minutes, long enough to make `iam:admin` tokens. Deleting needs no restart. IAM instances may still publish the deleted key for about a minute. During that minute one instance can refuse a token from another. IAM makes a new key when next needed. The realm's access tokens stop working as caches refresh. PATs are unaffected.
- After IAM stops publishing a deleted key, [IAC can accept it for another minute](service-authentication.md#when-iam-is-down). If IAM is down, IAC can accept it for up to an hour from IAC's last successful fetch.
- If the passphrase leaked too, isolate the deployment. Treat encrypted data as compromised and plan recovery of all affected state before restoring service.
- After any leak, look for users, grants, clients and PATs you do not know. They outlive the key. [Check each affected user's PATs](#find-and-revoke-pats).
- **If you lower `access-token-ttl` and then rotate, the old key can be withdrawn early.** IAM uses the present setting to decide how long to keep it, so longer tokens it signed before stop working. Wait for the old `access-token-ttl` to pass before you rotate, unless stopping those tokens is what you want.
- **If the passphrase is lost or changed accidentally**, restore the correct secret on every replica.
  A wrong passphrase can prevent signing, rotation, external login and refresh. Deleting signing
  keys cannot recover encrypted identity mappings or membership snapshots. If recovery is
  impossible, isolate the deployment and plan a rebuild from trusted records. Revalidate links,
  grants and RoleBindings and replace affected credentials before admitting users.

The following statement removes only the signing keys for a compromised realm.
Replace `default` with the name of the realm.

```sql
delete from realm_keys where realm = 'default';
```

### Find and revoke PATs

With an [administrator's token](#administration), list one user's PATs in the realm. Give `user` once, in any capitals. You can still do this after the user has left the directory. To try both calls locally, repeat the [PAT example](#personal-access-tokens) without its final delete command.

```sh
bearer "$TOKEN" --get --data-urlencode user=chthonios "$REALM/admin/tokens"
```

The list includes expired PATs and, in `default`, PATs made before realms. It leaves out revoked PATs. Each entry gives the `id`, `name`, `audience`, `scope`, `expires` in epoch milliseconds and, where limited, `groups`. IAM never returns the token or its digest here.

To revoke one, use its ID from the list.

```sh
ID='the ID from the list'
bearer "$TOKEN" -i -X DELETE "$REALM/admin/tokens/$ID"
```

A 204 means IAM now refuses the PAT. IAC can keep a cached result for one more minute. A 404 means the ID is unknown, already revoked or belongs to another realm. Over the bus, call `admin.tokens.list` with `user` and `admin.tokens.revoke` with `id`.

## Use the bus

Services can call the named API operations over the bus. Sign-in, authorization, device approval, callbacks and logout pages require a browser over HTTP. The API parameters, replies and refusals match HTTP. A call without credentials is anonymous.

```java
import org.chthonios.core.sdk.Iam;

@Autowired
private Iam iam;

String basic = Iam.basic(clientId, clientSecret);
Iam.Reply token = iam.call("default", "token", basic, Map.of("grant_type", "client_credentials"));
String bearer = Iam.bearer(token.body().get("access_token").asString());
Iam.Reply groups = iam.call("default", "groups", bearer, Map.of("subject", "bob"));
```

A refusal is a `Reply` with a `status()` of 400 or more, not an exception. The body is null where HTTP has none. When no reply comes, such as on a timeout, `call` throws. It declares `throws Exception`, so your method has to catch or declare it.

A message without the SDK goes to the queue `INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1`:

| Part | Holds |
| --- | --- |
| `x-chth-iam-operation` | The operation, such as `groups` |
| `x-chth-iam-realm` | The realm. `default` when left out |
| `x-chth-iam-authorization` | What HTTP has in `Authorization`, or nothing |
| Body | One JSON object with the parameters, including those that HTTP has in the path |
| `x-chth-iam-status`, in the reply | The HTTP status |

**Parameters that HTTP has in the path, the query or a form must be text.** A grant's ID is a number in replies, but you send it as text: `{"id": "7"}`. Send a list of texts to repeat a parameter, such as `resource`.

To try a message by hand, set `chthonios.cluster.passphrase` on the server and post to `/iam/exchange/realms`. The passphrase only lets the message in. It gives the caller no rights. The reply to the post is a 200 even for a refusal: the real status is in the `x-chth-iam-status` header.

```sh
read -rs PEER
printf 'x-chth-cluster-passphrase: %s\nx-chth-iam-authorization: Bearer %s\n' "$PEER" "$TOKEN" | \
  curl -fsS -i "$BASE/iam/exchange/realms" -H @- -H 'x-chth-iam-operation: groups' \
    -H 'Content-Type: application/json' -d '{"subject": "chthonios"}'
unset PEER
```

For operators:

- Keep the logger `org.apache.camel.component.jms` at `INFO`, as in [Before the first start](#before-the-first-start).
- **Requests carry credentials.** A broker that keeps expired messages, such as in an `ExpiryQueue`, keeps expired requests with them. Limit who can read those queues.
- **Replies can carry tokens and secrets**, so IAM sends them as non-persistent messages, which a broker does not write to its journal. Requests are persistent.
- Bus calls are not in the `http.server.requests` metrics.
- Change the queue with `chthonios.service.iam.queue.realms.uri` in IAM and `chthonios.service.iam.queue.realms.uri.sdk` in its callers. Keep `?explicitQosEnabled=true&replyToDeliveryPersistent=false` at the end of IAM's: without both options, replies are persistent.

## Upgrade

A Stage 3 database with the original `V1.0.0.001__schema.sql` upgrades in place.
Back it up with the matching IAM key passphrase and follow the [ordered rollout](iam-interactive-login.md#roll-out-and-monitor).
Earlier proof-of-concept Flyway histories remain incompatible. Preserve the old database for recovery
and provision a separate empty schema or standalone home. Plan how to restore users and grants,
re-register clients, sign in and replace PATs before switching traffic.

Ship the [CLI helpers and launcher](iam-interactive-login.md#use-the-cli) together. Legacy UUID
credentials are rejected. Review every automation job that overrides the default endpoint.

## Protocol limits

- `POST /userinfo` is a 404. Use `GET`.
- DPoP and mutual TLS are not offered. Every token is a plain bearer token, so send it over HTTPS only.
- Exchanging one token for another is refused.

See [decision 0064](decisions/0064-use-spring-authorization-server-for-identity-and-access.md) and [decision 0065](decisions/0065-check-tokens-in-each-service.md).
