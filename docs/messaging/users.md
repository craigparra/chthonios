# User directory

`api-user` answers who people are within a realm.

It reads
one or more directory sources per realm, merges them into a snapshot and serves every query from that snapshot. It
never writes to a directory. Every query stays inside the caller's realm.

- [Identity and scopes](#identity-and-scopes)
- [HTTP operations](#http-operations)
- [Preferences](#preferences)
- [Resolving recipients](#resolving-recipients)
- [Snapshots and staleness](#snapshots-and-staleness)
- [Settings](#settings)
- [In deployment-all](#in-deployment-all)

## Identity and scopes

Set `chthonios.service.iam.base-url` to the trusted issuer base, including `/iam`. Use TLS outside loopback. The
checked bearer supplies the realm and subject. A request never names a realm. Request a **single** service audience
with `resource`, by default `https://service-user-v1.dev.chthonios.org`. A token that also names another audience is
refused with 403. See [IAM grants and scopes](../iam/users-and-grants.md#grants-and-scopes).

| Scope | Allows |
| --- | --- |
| `user:self` | `GET /user/me`, `GET /user/me/links`, `POST /user/me/links/{instance}/attribute` and `/user/me/preferences`: the caller's own profile, links and notification preferences, and linking an account their sign-in vouches for. Only a person has them: a client credential gets 403. |
| `user:directory` | Search, facets, cards and the organisation tree. |
| `user:profile` | Anyone's profile with `GET /user/profiles/{subject}`, including service and privileged accounts, their links and unverified matches. |
| `user:links:admin` | Asserting, suspending and revoking anyone's links, including owner links. A client credential may hold it. |
| `user:resolve` | `POST /user/resolve`, which turns users and groups into addresses. Only a client credential (subject `client:<id>`) may use it: a person token that holds it gets 403. Grant it only to notification services. See [Resolving recipients](#resolving-recipients). |

Each scope allows only its own routes. `user:self` does not open `/user/profiles/{subject}`, even for the caller's own
subject. It lets a person link only an account they have proved, by [connecting
it](linked-accounts.md#connecting-an-account) or through [their
sign-in](linked-accounts.md#linking-the-account-you-signed-in-with). They cannot name an account, suspend a link or
revoke one. Unverified matches appear in a profile, including the caller's own `GET /user/me`, only when the caller
holds `user:profile`. The default realm grants `user:self` on the user audience to `system:authenticated` unless its
settings hold grants of their own. Grant `user:directory`, `user:profile` and `user:links:admin` explicitly, for
example:

```yaml
- group: staff
  audience: https://service-user-v1.dev.chthonios.org
  scopes: ["user:directory", "user:profile"]
- group: link-admins
  audience: https://service-user-v1.dev.chthonios.org
  scopes: ["user:links:admin"]
```

Do not grant `user:resolve` to people or groups: a person who holds it gets 403. Register the notification service
as a client with the user audience and `scopes: [user:resolve]`, as the development client `user-notify` is. See
[Clients](../iam/clients.md#registered-clients).

Because of the shipped `user:self` grant, a token from a `default` realm with no grants of its own that is requested
without `resource` also carries the user audience. IAC refuses a token with that extra audience, so callers of IAC must
name `resource`. The `chth` CLI already does.

The service trusts only the realms listed under `chthonios.service.user.realms`, or only `default` when none is
listed. A token from any other realm gets 401. For personal access token (PAT) introspection, set both
`chthonios.service.user.client.id` and `client.secret` to a confidential client registered in the trusted realms.
Without that pair PATs are refused. A PAT check can use a cached success for up to one minute.

## HTTP operations

Send `Authorization: Bearer <token>` with each request. Do not send identity or realm headers. Every reply carries
`x-chth-user-status` with its status.

| Method and path | Scope | Result |
| --- | --- | --- |
| `GET /user/directory?q=&department=&division=&company=&location=&page=&size=` | `user:directory` | A page of person cards, `total`, `snapshotAt` and `stale`. |
| `GET /user/directory/facets` | `user:directory` | The distinct departments, divisions, companies and locations. |
| `GET /user/directory/tree?root=` | `user:directory` | The people under `root`, or every tree when `root` is absent. |
| `GET /user/directory/cards/{subject}` | `user:directory` | One person's card. |
| `GET /user/profiles/{subject}` | `user:profile` | A profile: kind, card (people only), groups and section outcomes. |
| `GET /user/me` | `user:self` | The caller's profile. |
| `GET /user/me/links` | `user:self` | The caller's links. |
| `POST /user/me/links/{instance}/attribute` | `user:self` | Links the caller's own account that their IAM sign-in vouches for. No body. |
| `GET /user/me/preferences` | `user:self` | The caller's preferences, with their version as the `ETag`. |
| `PUT /user/me/preferences` | `user:self` | Replaces the caller's preferences. Needs `If-Match`. The body is `{"types": {...}}`. |
| `DELETE /user/me/preferences` | `user:self` | Resets the caller's preferences to the defaults. |
| `PUT /user/links/{subject}/{instance}` | `user:links:admin` | Links the subject to an external account. The body is `{"externalId": "..."}`. |
| `POST /user/links/{subject}/{instance}/suspend` | `user:links:admin` | Suspends the subject's link. |
| `DELETE /user/links/{subject}/{instance}` | `user:links:admin` | Revokes the subject's link. |
| `PUT /user/groups/{name}/links/{instance}` | `user:links:admin` | Gives a group a channel at the link instance. The body is `{"target": "..."}`, the provider's own channel identifier. |
| `DELETE /user/groups/{name}/links/{instance}` | `user:links:admin` | Removes the group's channel at the instance. |
| `POST /user/resolve` | `user:resolve` | Resolves users and groups into recipients, group channels and refusals. Clients only. |

* `q` matches a literal, case-insensitive substring of display name, email, title or subject. Patterns such as `*`
  have no special meaning. Each facet matches its value exactly. Blank parameters count as absent.
* `page` is zero-based and defaults to 0. `size` defaults to 25 and must be 1–100. A repeated parameter, or a value
  out of range, gives 400.
* Only people appear in search, cards and the tree. Service and privileged accounts have a profile but no card. A
  source without managers gives a flat tree. A manager cycle keeps everyone in the tree, once each.
* Subjects match case-insensitively. Replies use the directory's spelling.

| Status | Meaning |
| --- | --- |
| 400 | An invalid request, or a link change the rules refuse. A resolve request that is too large or names too much. |
| 401 | Missing, unknown or expired credential, or a token from a realm the service does not trust. |
| 403 | Wrong audience or a missing scope. |
| 404 | The caller's realm has no such subject, link instance or stored link. A subject that exists only in another realm is also 404, so a reply never discloses that it exists. |
| 409 | Another subject's verified or suspended link already holds the external account, with body `{}`. Or the caller's sign-in vouches for no account, with body `{"code":"no-vouched-identity"}`. |
| 412 | `If-Match` is not the stored version of the preferences, or a reset kept losing races with concurrent writes. |
| 428 | A preferences write has no `If-Match`. |
| 503 | The caller's realm has never loaded a snapshot, a resolve could not read the link store, or IAM could not say which account the caller signed in with. Replies never say why. |

Each profile section reports `ok`, `failed` or `unknown`, with a short fixed reason for the last two. A failed section
never fails the profile. The shipped `directory` section is `ok` for a fresh snapshot and `unknown` for a stale one.

The core `Users` SDK has `search`, `facets`, `tree`, `card`, `profile`, `me`, `links`, `preferences`,
`savePreferences`, `resetPreferences`, `resolve`, `assertLink`, `suspendLink`, `revokeLink`, `assertGroupLink` and
`removeGroupLink`. Each takes optional headers as its last argument: a raw `x-chth-iam-token` or Bearer authorization,
and `x-chth-correlation-id`. Check `x-chth-user-status` on the reply. A refusal has a null body.

## Preferences

A person's preferences say how they want to be told about each notification type. They are the caller's own: no route
reads or writes another person's, and a client credential gets 403.

```json
{
  "types": {
    "inbox/message": {"channels": [{"transport": "im", "provider": "slack"}, {"transport": "mail"}], "optOut": false},
    "inbox/*": {"channels": [], "optOut": true}
  },
  "version": 3
}
```

* **Types.** A key is `<service>/<event>` or `<service>/*`. Each part is a lower-case name of letters, digits and `-`,
  starting with a letter, at most 63 characters. An exact type wins over its service's `*`. At most 64 types.
* **Channels.** Each type lists its channels in order of preference, at most 8. A channel has a `transport` and an
  optional `provider`, both names as above. A channel may not repeat. `optOut` true turns the type off.
* **Version.** A person with nothing stored has no types and version 0. Each write stores the next version, and a
  version never repeats for a person: a device still holding an old version cannot overwrite a newer document, even
  after a reset and further writes elsewhere.
* **Read.** `GET` returns the document and `ETag: "<version>"`, for example `"0"`.
* **Write.** `PUT` takes `{"types": {...}}` and nothing else, within 64 KiB, and `If-Match: "<version>"` with exactly
  the version last read. `W/` and `*` are not accepted. A missing `If-Match` gives 428. A malformed or stale one gives
  412 and changes nothing. The reply is the stored document with its new `ETag`.
* **Reset.** `DELETE` empties the document at the next version and returns the defaults with that `ETag`, for
  example `"4"`. Send that version with the next write. With nothing stored, it returns the defaults with `ETag: "0"`.
  A reset that keeps losing races with concurrent writes gives 412.
* **Unknown person.** A caller the realm directory does not list reads the defaults. A write or reset gives 404.
* **Reused username.** A person who receives a username an earlier person had reads the defaults at version 0, and
  writes their first document with `If-Match: "0"`. The reply's `ETag` continues the earlier person's versions, so it
  may be higher than `"1"`.
* **Errors.** A body the rules refuse gives 400. A reply never repeats the body.

Over the bus the version travels in the `x-chth-user-version` header as a bare number, such as `3`. The operations are
`preferences`, `savePreferences` and `resetPreferences`. A `savePreferences` without the header gives 428, and a
malformed or stale one 412. A successful reply, including a reset's, carries the document's version in the same
header.

## Resolving recipients

> **Warning:** `POST /user/resolve` returns email addresses, phone numbers and chat targets. Grant `user:resolve`
> only to notification services such as `api-notify`, never to people, dashboards or general-purpose clients.

`POST /user/resolve` turns the users and groups a notification names into the people to reach. It is for client
credentials only: the caller's subject must be `client:<id>` with a non-blank id and its token must hold `user:resolve`
for the user audience. A person token that somehow holds the scope gets 403, as does a client without it. The realm is
always the caller's: a `partner` client that names `alice` gets the refusal `unknown` and learns nothing of the
default realm.

The body is a JSON object with these fields and no others:

```json
{
  "users": ["alice", "bob"],
  "groups": [{"name": "all-staff", "expand": true}, {"name": "ops", "expand": false}],
  "type": "inbox/message"
}
```

`users` and `groups` default to empty and `type` to none. Each user is a subject and each group has both `name` and
`expand`. The body is parsed strictly: a duplicate key, a trailing token, an unknown field, a value of the wrong type
or a null entry gives 400, and a reply never echoes the body. Subjects and group names match case-insensitively.

Limits:

* A resolve body may be up to **256 KiB**; a larger one gives 400 before it is parsed. Every other route keeps 64 KiB.
* A request that names more users and groups than `chthonios.service.user.resolve.max-recipients` (default 2000), one
  that names the same group twice, or one that would resolve to more distinct people than that, gives 400 whole.
* An expanded group with more transitive members than `chthonios.service.user.resolve.member-limit` (default 500) is
  refused `too-many-members` and adds no one.

The reply holds:

* `recipients`: each person once, with `subject` as the directory spells it, `via` (`user` when the request named them,
  else `group:<name>` for the first expanded group that reached them), `addresses`, `imComplete` and `preference`.
  `addresses` has `mail`, `sms`, `im` (each `{provider, target}`, from links verified under the person's current
  anchor) and `inbox` (`user:<subject>`). `imComplete` is `true` when every IM lookup for the person answered, with
  an address or a definite none, and `false` when any lookup was busy, timed out or failed: then `im` may lack a
  channel the person has. `preference` is the person's stored choice for `type`, opt-outs included, and absent when
  the request gave no `type` or the person has none.
* `channels`: for each group with `expand` false, its `mail` and admin channels as `{group, transport, provider,
  target}`.
* `refused`: each `{name, reason}` that will not be notified, with the name as the request gave it. The reasons are
  `unknown` (not in the caller's realm snapshot), `not-a-person` (a service or privileged account),
  `too-many-members` and `no-channel` (an unexpanded group with no mail and no channel). A member of an expanded group
  that is not a person is skipped silently.
* `snapshotAt` and `stale`, as for the directory.

A realm that has never loaded a snapshot, or a user database that cannot be read, gives 503. A chat provider that
cannot be read is not an error: the person is still returned, with the addresses that could be read and
`imComplete: false`. Check `imComplete` before treating a missing `im` address as the person having none.

IM lookups share the profile limit: `profile.concurrency` and `profile.timeout` govern them as they govern profile
sections, and all resolves together use at most half the permits, rounded up, so that profiles keep the rest.
Addresses and targets are never logged. Do not log the reply.

## Snapshots and staleness

Each realm's sources are scanned and merged into one snapshot, shared between replicas through `api-cache` in the
encrypted `user-directory` namespace. A snapshot is refreshed a tenth of its TTL before it would turn stale. A failed
refresh keeps serving the last good snapshot. Replies carry `snapshotAt` and `stale: true` once the snapshot is older
than its TTL, which means refreshes have been failing. A realm with no snapshot yet retries at most once per
`directory-retry`.

Sources merge in the order the realm lists them. The first source that knows a subject supplies the card. A later
source only adds subjects that no earlier source knows; it never overrides an earlier source's attributes. Groups merge
the same way, by name.

## Settings

All properties in this table are relative to `chthonios.service.user`.

| Property | Default and operation |
| --- | --- |
| `audience` | `https://service-user-v1.dev.chthonios.org`. IAM reads the same property for its shipped `user:self` grant. |
| `realms.<realm>.directory` | Ordered list of source instance names. Only listed realms are trusted. |
| `directory.<instance>.type` | The source type, `ldap`, `iam` or `graph`. An instance named after its type may leave it out. Other keys are the source's settings. |
| `cache.secret`, `cache.salt`, `cache.iterations` | Required, no defaults. Encrypt snapshots in `api-cache`. Supply them through protected settings, identical on every replica. |
| `cache.ttl` | `PT15M`. Snapshot lifetime before it reports stale. |
| `directory-retry` | `PT30S`. How often due refreshes are checked, and the shortest gap between attempts for a realm with no snapshot. |
| `profile.concurrency` | 8. Sections loaded at the same time across all profile requests, and resolve's IM address lookups. A section that cannot start within its timeout reports `unknown`. All resolves together use at most half the permits, rounded up. |
| `profile.timeout` | `PT5S`. Deadline for each section, and for each resolve IM lookup to start and to finish. A section past it reports `unknown`; a lookup past it gives no address and `imComplete: false`. |
| `client.id`, `client.secret` | Unset. The PAT introspection client described above. Connecting accounts uses it too, as the IAM machine client of the gateway's browser application; without it a connect answers 503. |
| `base-url` | Unset. The browser-facing root of the gateway: an origin followed by exactly `/user`, for example `https://chthonios.example.org/user`. HTTPS, or HTTP on a loopback host only. Falls back to `chthonios.base-url` followed by `/user`; without either, connecting answers 503. |
| `application-id` | `user`. The gateway's browser application in IAM. Its session cookie is `__Host-user-<application-id>`. |
| `realms.<realm>.links` | The link instances the realm offers, besides the built-in `owner`. |
| `links.<instance>.type` | The link provider type, such as `gitlab`. Other keys are the provider's settings. |
| `queue.uri`, `queue.uri.sdk` | Consumer and SDK producer on `PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1`. Standalone and in-memory use direct routes. AMQ uses JMS. The exclusive reply profile uses `PRIVILEGED.QUEUE.SERVICE.USER.REP.V1.<suffix>` with a unique `chthonios.service.replyto.suffix` per instance. |
| `reply-timeout-ms` | 30000. How long the SDK waits for a reply. |

### LDAP source

Type `ldap` reads the shared directory configured under `chthonios.adapter.ldap`, as IAM does. It treats the
directory as Active Directory unless `active-directory` says otherwise.

| Setting | Meaning |
| --- | --- |
| `user-bases` | Required. One or more search bases for people, separated by `;` because names contain commas, for example `OU=Staff,DC=corp,DC=example;OU=Contractors,DC=corp,DC=example`. Defaults to `chthonios.adapter.ldap.user.searchbase`. |
| `service-base`, `privileged-base` | Optional bases whose accounts are service or privileged accounts. |
| `group-base` | Base for groups. Defaults to `chthonios.adapter.ldap.group.searchbase`, and without it to IAM's own default, `ou=groups,dc=dev,dc=chthonios,dc=org`. Members are read from `member` and `uniqueMember`. |
| `user-field` | The subject attribute. `sAMAccountName` by default. |
| `anchor-field` | The stable identifier. `objectGUID` by default. |
| `active-directory` | `true` or `false`. |

### IAM source

Type `iam` lists the realm's own `file` and `db` users. Users from an LDAP source in IAM are left out; list an `ldap`
source for them. List the `iam` source ahead of any source that covers the same names, as IAM's own sources come
ahead of LDAP: the first source wins, so a database user who shares a name with a directory user then shows their
own card. IAM already leaves out a `file` or `db` user that an earlier LDAP source in IAM would sign in instead.

| Setting | Meaning |
| --- | --- |
| `client-id`, `client-secret` | Required. A confidential client registered in each realm the source serves, granted IAM's audience and the scope `iam:directory`. Supply the secret through protected settings. |

```yaml
chthonios.service.user:
  realms:
    default:
      directory: [iam, ldap]
    partner:
      directory: [partner-users]
  directory:
    ldap:
      user-bases: OU=Staff,DC=corp,DC=example;OU=Contractors,DC=corp,DC=example
      group-base: OU=Groups,DC=corp,DC=example
    iam:
      client-id: user-directory
      client-secret: ${USER_DIRECTORY_IAM_SECRET}
    partner-users:
      type: iam
      client-id: user-directory
      client-secret: ${USER_DIRECTORY_IAM_SECRET}
  cache:
    secret: ${USER_CACHE_SECRET}
    salt: ${USER_CACHE_SALT}
    iterations: ${USER_CACHE_ITERATIONS}
```

Link settings are with their providers: [GitLab](gitlab-links.md),
[Teams](teams.md#5-link-people-to-their-teams-accounts), [Slack](slack.md#link-people-to-their-slack-accounts) and
[Jira](jira-links.md).

### Microsoft Graph source

Type `graph` (module `spi-user-directory-graph`) adds the cloud-only and guest accounts of one Microsoft Entra tenant,
and its cloud groups. List it last: a hybrid realm reads `[iam, ldap, graph]`, so that Active Directory stays the
authority for everyone it holds.

It lists an enabled account only once the person has signed in to IAM through the tenant's
[Entra provider](../iam/identity-providers.md#entra-object-ids), because that sign-in is what gives them a realm
subject. Nothing is matched by email address. Accounts and groups synchronised from Active Directory are left to the
`ldap` source.

| Setting | Meaning |
| --- | --- |
| `adapter` | Required. A [`bus-http` adapter](../platform/http-adapters.md) for Microsoft Graph with base path `/v1.0`. |
| `tenant-id` | Required. The Entra tenant's GUID. A scan fails if `iam-provider` signs in to another tenant. |
| `iam-provider` | Required. The name of the realm's Entra provider in IAM. |
| `client-id`, `client-secret` | Required. A confidential client registered in each realm the source serves, with IAM's audience and both scopes `iam:identities` and `iam:directory`. Supply the secret through protected settings. |

Register an Entra application with the application permissions `User.Read.All` and `GroupMember.Read.All`, and grant
admin consent. Then configure the hybrid realm:

```yaml
chthonios.adapter.http.adapters.entra-graph:
  base-url: https://graph.microsoft.com
  base-path: /v1.0
  response-timeout: PT30S
  authentication:
    type: oauth2-client-credentials
    token-url: https://login.microsoftonline.com/${ENTRA_TENANT_ID}/oauth2/v2.0/token
    client-id: ${GRAPH_CLIENT_ID}
    client-secret: ${GRAPH_CLIENT_SECRET}
    scope: https://graph.microsoft.com/.default

chthonios.service.iam.realms.default.providers.entra:
  issuer-uri: https://login.microsoftonline.com/${ENTRA_TENANT_ID}/v2.0
  client-id: ${ENTRA_CLIENT_ID}
  client-secret: ${ENTRA_CLIENT_SECRET}
  groups-from: claim
  admission:
    allowed-groups: ${ADMITTED_GROUP_OBJECT_ID}

chthonios.service.user:
  realms:
    default:
      directory: [iam, ldap, graph]
  directory:
    graph:
      adapter: entra-graph
      tenant-id: ${ENTRA_TENANT_ID}
      iam-provider: entra
      client-id: user-graph
      client-secret: ${USER_GRAPH_SECRET}
```

**The Entra provider must have no `ldap` mapping.** A mapped provider refuses everyone the directory does not hold,
which is every person this source adds, and a realm can register a tenant only once. So in a hybrid realm:

* Cloud-only people and guests sign in through Entra. Their subject is the `external-<UUID>` IAM gives them.
* People in Active Directory sign in with their directory account. If one signs in through Entra instead, IAM gives
  them a separate `external-…` subject, which has none of their directory groups and which no directory lists.
* For the same reason an Active Directory person is not shown as a member of a cloud group or as a cloud person's
  manager, and cannot [link Teams](teams.md#5-link-people-to-their-teams-accounts) for themselves. Cloud people can.

How it reads the tenant:

* **A failed page fails the scan**, as does throttling, a malformed reply or an IAM outage. The last good snapshot
  stays, so an outage never looks like people leaving.
* **Cloud groups** go by display name, and nested members count. Entra does not keep display names unique and people
  can often create groups, so **a name that several groups share is left out**, as is a group that hides its
  membership. A directory group with the same name wins.
* A disabled or deleted account leaves the directory at the next scan. One account linked to two subjects is left out.
* Each scan reads every user and group in the tenant, and then the members of each cloud group.

## In deployment-all

The bundle runs the user directory with realm `default` reading `[iam, ldap]`, as in the example above.

* `standalone` and `in-memory` read the embedded directory with `anchor-field: entryUUID`. They register the
  development client `user-directory` with secret `user-directory-dev-secret`, and encrypt snapshots with synthetic
  cache settings. Everybody can read these values, so keep these profiles private.
* `compose` and `ide-to-compose` read the Compose OpenLDAP with `anchor-field: entryUUID`, and register the same
  development client and synthetic cache settings. Keep them private too.
* Every other profile needs `USER_CACHE_SECRET`, `USER_CACHE_SALT`, `USER_CACHE_ITERATIONS` and
  `USER_DIRECTORY_IAM_SECRET`. The bundle does not start without the cache settings. Register the `user-directory` client in the realm with that secret, IAM's audience and `iam:directory`.
  See [Clients](../iam/clients.md#registered-clients).
* Linked accounts use the `user` datasource (`spring.datasource.user.*`). `standalone` keeps it in an H2 file under
  `${chthonios.home}/data/user`, and `in-memory` in memory. `compose` and `ide-to-compose` use the Compose
  PostgreSQL database `user` as `user_blue` with the published development password `user`. Every other profile reads
  `jdbc:postgresql://127.0.0.1:5432/user` as `user_blue`; supply the password through protected settings.
  `db-schemas` creates the database and the roles `user_blue` and `user_green`, with passwords from
  `chthonios.service.dbschemas.db.flyway.placeholders.user.password.{blue,green}`.
* The bundle includes the `gitlab` link type. No profile configures a GitLab instance; add one as above.
* The bundle includes the `teams` link type and message provider, and no profile enables them. The development profiles
  carry the settings commented out, in `application-standalone.properties` and `compose-platform.properties`: the
  client `user-identities` with the published secret `user-identities-dev-secret`, the Entra provider, both instances
  and their adapters. Uncomment the whole block and supply a real tenant's values. `in-memory` uses the standalone
  block.
* The development profiles (`standalone`, `in-memory`, `compose`, `ide-to-compose`) register the gateway in IAM as
  browser application `user` with `scopes=user:self`, public root `base-url` (`chthonios.base-url` + `/user`, by
  default `http://localhost:8080/user`), and the machine client `user-gateway` with the published secret
  `user-gateway-dev-secret`. IAM keeps its implicit `iac` application beside it. Every other profile registers nothing,
  so connecting answers 503 until you register the application and supply `client.id` and `client.secret`.
* The development profiles also register the client `user-notify` with the published secret `user-notify-dev-secret`,
  the user audience and `user:resolve`, for a notification service to [resolve recipients](#resolving-recipients).
  Because it reads people's addresses, keep these profiles private. Every other profile registers no such client.
* The bundle includes the `graph` directory source and the `slack` and `jira` link types. No profile configures them;
  see [Microsoft Graph](#microsoft-graph-source), [Slack](slack.md#link-people-to-their-slack-accounts) and
  [Jira](jira-links.md).
* Preferences and group channels share the `user` datasource with linked accounts. The `teams` and `slack` link types
  give people IM addresses once an instance is configured, and `slack` gives groups channels.
