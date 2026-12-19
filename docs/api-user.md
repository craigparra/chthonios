# User directory

`api-user` answers who people are within a realm: search, organisation charts, directory cards, profiles and linked
accounts. It reads
one or more directory sources per realm, merges them into a snapshot and serves every query from that snapshot. It
never writes to a directory. Every query stays inside the caller's realm.

## Identity and scopes

Set `chthonios.service.iam.base-url` to the trusted issuer base, including `/iam`. Use TLS outside loopback. The
checked bearer supplies the realm and subject. A request never names a realm. Request a **single** service audience
with `resource`, by default `https://service-user-v1.dev.chthonios.org`. A token that also names another audience is
refused with 403. See [IAM grants and scopes](iam-realms.md#grants-and-scopes).

| Scope | Allows |
| --- | --- |
| `user:self` | `GET /user/me`, `GET /user/me/links`, `POST /user/me/links/{instance}/attribute` and `/user/me/preferences`: the caller's own profile, links and notification preferences, and linking an account their sign-in vouches for. Only a person has them: a client credential gets 403. |
| `user:directory` | Search, facets, cards and the organisation tree. |
| `user:profile` | Anyone's profile with `GET /user/profiles/{subject}`, including service and privileged accounts, their links and unverified matches. |
| `user:links:admin` | Asserting, suspending and revoking anyone's links, including owner links. A client credential may hold it. |
| `user:resolve` | `POST /user/resolve`, which turns users and groups into addresses. Only a client credential (subject `client:<id>`) may use it: a person token that holds it gets 403. Grant it only to notification services. See [Resolving recipients](#resolving-recipients). |

Each scope allows only its own routes. `user:self` does not open `/user/profiles/{subject}`, even for the caller's
own subject. It lets a person link only an account they have proved, by [connecting it](#connecting-an-account) or
through [their sign-in](#linking-the-account-you-signed-in-with). They cannot name an account, suspend a link or
revoke one. Unverified matches appear in a profile, including the
caller's own `GET /user/me`, only when the caller holds `user:profile`. The default realm grants `user:self` on the user audience to `system:authenticated` unless its settings
hold grants of their own. Grant `user:directory`, `user:profile` and `user:links:admin` explicitly, for example:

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
[Clients](iam-realms.md#clients).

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
`savePreferences`, `resetPreferences`, `resolve`, `assertLink`, `suspendLink`, `revokeLink`, `assertGroupLink` and `removeGroupLink`. Each takes optional headers as its last argument: a raw
`x-chth-iam-token` or Bearer authorization, and `x-chth-correlation-id`. Check `x-chth-user-status` on the reply. A
refusal has a null body.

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

## Linked accounts

A link ties a realm subject, under its current directory anchor, to one account at a link instance. Each realm has
the built-in `owner` instance and the instances its settings list. A subject has at most one link per instance.

* **Assert.** `PUT /user/links/{subject}/{instance}` records an administrator link with status `verified`, or
  re-verifies the subject's existing link under the subject's current anchor. The subject must be in the caller's
  realm directory and the instance must accept administrator links; otherwise the reply is 404 or 400. The body holds
  exactly one non-blank string, `externalId`, within 64 KiB. Anything else gives 400.
* **External IDs.** Each instance stores one spelling of an account's ID, so that two spellings cannot link one
  account to two subjects. By default an ID may not have leading or trailing whitespace or control characters, and may
  be at most 255 characters. A provider can be stricter: GitLab accepts only its own user IDs, with no sign or leading
  zeros. An ID the instance refuses gives 400 and stores nothing.
* **Conflicts.** An external account belongs to one subject per instance and realm. If another subject's link to it is
  `verified` or `suspended`, the assertion gives 409 and changes nothing. If that link is `revoked`, the new link
  replaces it, and the audit trail records a `released` event for the previous holder.
* **Suspend.** `POST /user/links/{subject}/{instance}/suspend` suspends a verified or suspended link. A revoked link
  gives 400.
* **Revoke.** `DELETE /user/links/{subject}/{instance}` revokes the link and frees its external account. Suspend and
  revoke also work for a subject who has left the directory, so that leavers' links can be revoked.
* **Owner links.** A service or privileged account links to the person who owns it through the `owner` instance, with
  that person's subject as `externalId`. A person cannot have an owner, and an owner must be a person in the same
  realm; either gives 400. A person may own many accounts.
* **Reuse.** Each read compares a link's stored anchor with the subject's current anchor. A mismatch suspends the link.
  `GET /user/me/links` and profiles show only the caller's links under their current anchor, so a person who receives
  a reused username never sees the earlier holder's links. An administrator can re-verify by asserting again, or
  revoke. The subject can also link again through OAuth or [attribute linking](#linking-the-account-you-signed-in-with),
  which clears a suspension.

### Group channels

A group's `mail` from the directory is its implicit `mail` channel. An administrator can give it more: `PUT
/user/groups/{name}/links/{instance}` stores the provider's own identifier for a place it can post to, such as a chat
room. The group must be in the caller's realm directory (else 404), the instance must be in the realm's catalog (else
404) and must give an address for the target (else 400), and the target must not be blank, padded, longer than 255
characters or hold control characters. The built-in `owner` instance never does. A group link is not tied to an
anchor: a group deleted and recreated under the same name inherits its channels, and a channel whose group has left
the directory is never used. A channel whose provider fails when asked for its address is left out of resolve
replies, with a warning that names only the instance. `DELETE` of a channel that is not stored is 404. The reply is the link's `instance`,
`method` `admin`, `status` and `verifiedAt` and never carries the target, which is also never logged.

Each link change replies with the link's `instance`, `method` (`admin`, `oauth` or `attribute`), `status` and
`verifiedAt`. `GET /user/me/links` returns a list of the same, leaving out revoked links. No link reply carries an
external ID, an anchor or a provider summary; profiles show provider summaries. Every change is recorded in an audit
trail that holds a SHA-256 digest of the external ID, never the ID itself, and the actor's subject. External IDs are
never logged.

### Connecting an account

A person connects their own account at an OAuth link instance, such as GitLab, in a browser. These pages take no
bearer token: the gateway signs the person in through IAM as browser application `user`, with scope `user:self` (see
[applications other than IAC](iam-interactive-login.md#applications-other-than-iac)).

| Browser path | Effect |
| --- | --- |
| `GET /user/connect/{realm}/{instance}` | Starts a connect in the realm, signing in through IAM first if needed. It takes no query. |
| `GET /user/login/callback` | IAM's return from that sign-in, which goes back to the connect. |
| `GET /user/connect/{realm}/{instance}/callback` | The provider's return. Register `<root>/connect/<realm>/<instance>/callback` with the provider. |

A connect lasts ten minutes and its state works once. The callback links the account only for the realm and instance
the connect started in, in the browser that started it, while that browser is still signed in as the same person.
Otherwise the state is spent and nothing is linked. A callback that does not carry a live state of this browser's
leaves the browser's pending connect alone, so a cross-site link to the callback cannot cancel it. Pages show one
word. An outage at IAM, the provider or the store answers 503 and logs one fixed-text warning, with at most the
failure's class name: never a state, code, cookie, token, subject or external ID.
The `<root>` is `chthonios.service.user.base-url`, or `chthonios.base-url` followed by `/user`. Its path must be exactly
`/user`, where the gateway serves these pages; any other path stops the service at startup. Without a root, or without
the gateway's IAM client (`chthonios.service.user.client.id`), connecting answers 503.

The page says only `Linked`, `Expired` or `Failed`, never provider text or identifiers. Another subject's `verified`
or `suspended` link to the same account gives 409. Every cookie is `__Host-` prefixed, `Secure`, `HttpOnly` and
`SameSite=Lax`, so serve the gateway over HTTPS; browsers accept `Secure` cookies over plain HTTP only on loopback.

### Linking the account you signed in with

`POST /user/me/links/{instance}/attribute` links the account that IAM recorded when the caller signed in through the
instance's identity provider. The caller names no account and sends no body. The [`teams` type](#teams-links) offers
it.

```bash
printf 'Authorization: Bearer %s\n' "$TOKEN" |
  curl -sS -H @- -X POST https://chthonios.example.org/user/me/links/teams/attribute
```

| Reply | Meaning |
| --- | --- |
| 200 | Linked. The body is the link, with `method` `attribute` and `status` `verified`. |
| 400 | The instance does not link this way. |
| 404 | The realm has no such instance, or its directory does not list the caller. |
| 409 `{"code":"no-vouched-identity"}` | IAM vouches for no account, or for more than one. Sign in through the provider first. |
| 409 `{}` | Another subject's `verified` or `suspended` link holds the account. |
| 503 | IAM could not answer. Nothing is stored. |

Calling it again re-verifies the link under the caller's current anchor. **This includes a suspended link, whoever
suspended it**, as connecting again does for OAuth. A suspension or revocation therefore does not stop a person from
linking their own account again, even if they can no longer sign in at the identity provider. To prevent that, remove
them from the directory.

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
| `directory.<instance>.type` | The source type, `ldap` or `iam`. An instance named after its type may leave it out. Other keys are the source's settings. |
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

### GitLab links

Type `gitlab` (module `spi-user-link-gitlab`) links people to GitLab accounts by user ID, through an administrator or
through the person's own connect. Profiles show the account's `username`, `name`, `webUrl` and `state`. GitLab is
reached only through two [`bus-http` adapters](bus-http.md#gitlab-links).

| Setting | Meaning |
| --- | --- |
| `adapter` | Required. The adapter for GitLab's API, with base path `/api/v4` and an admin token that can read users. |
| `oauth-adapter` | Required. The adapter for GitLab's `/oauth/token`, which authenticates the client with HTTP Basic (`client_secret_basic`). |
| `client-id` | Required. The GitLab application's ID, registered with scopes `openid read_user` and the redirect URI `<base-url>/connect/<realm>/<instance>/callback` for each realm that offers the instance. |
| `authorize-url` | Required. GitLab's `/oauth/authorize` URL, as browsers reach it. HTTPS. |
| `issuer` | Required. GitLab's issuer, which ID tokens must carry, such as `https://gitlab.example.org`. |

**Give both adapters an HTTPS `base-url`.** The provider does not check the ID token's signature: it trusts the token
because it fetched it itself from the token endpoint over TLS. A plain HTTP token endpoint would let anyone on the path
forge a person's GitLab identity. When `bus-http` runs in the same process, as in `deployment-all`, the provider reads
each adapter's `chthonios.adapter.http.adapters.<name>.base-url` and refuses to start unless it is HTTPS, or HTTP on a
loopback host; the error names the setting. When `bus-http` runs as another service, the provider cannot see the
adapters' origins and cannot refuse plain HTTP, so the deployment must declare HTTPS itself.

Each GitLab call must fit inside the profile section's `PT5S` deadline, so set the API adapter's `response-timeout` to
at most `PT4S` and its `capacity-timeout` to at most `PT1S`. A slower answer leaves the section `unknown`, and never
changes the link.

```yaml
chthonios.service.user:
  realms:
    default:
      links: [gitlab]
  links:
    gitlab:
      type: gitlab
      adapter: gitlab-api
      oauth-adapter: gitlab-oauth
      client-id: ${GITLAB_LINK_CLIENT_ID}
      authorize-url: https://gitlab.example.org/oauth/authorize
      issuer: https://gitlab.example.org
```

### Teams links

Type `teams` (module `spi-user-link-teams`) links people to their Microsoft Teams account by Entra object ID, so that
notifications reach their personal chat. People [link themselves](#linking-the-account-you-signed-in-with) with the
object ID IAM recorded when they signed in through Entra, never by email address. An administrator can also assert
one. Profiles show the account's `displayName` and `userPrincipalName`.

| Setting | Meaning |
| --- | --- |
| `iam-provider` | Required. The name of the realm's [Entra provider](iam-realms.md#entra-object-ids) in IAM. |
| `tenant-id` | Required. The Entra tenant's GUID. **It must be the tenant of `message-provider`.** Nothing checks that; with another tenant, linked people get no messages. |
| `graph-adapter` | Required. The [`bus-http` adapter](bus-http.md#microsoft-teams) for Microsoft Graph. Reading the account for a profile needs the application permission `User.Read.All`. |
| `message-provider` | Required. The api-message [`teams` instance](api-message.md#microsoft-teams) that delivers to linked people. |
| `client-id`, `client-secret` | Required. A confidential client registered in each realm that offers the instance, with IAM's audience and the scope `iam:identities`. Supply the secret through protected settings. |

```yaml
chthonios.service.user:
  realms:
    default:
      links: [teams]
  links:
    teams:
      type: teams
      iam-provider: entra
      tenant-id: ${TEAMS_TENANT_ID}
      graph-adapter: teams-graph
      message-provider: teams
      client-id: user-identities
      client-secret: ${USER_IDENTITIES_SECRET}
```

**The Entra app must send the claim that maps people to the directory.** The example provider uses
`ldap.claim=employee_number`. Configure the Entra application registration to send `employee_number` in its ID
token, or every sign-in through the provider is denied.

**Only people the realm's directory lists can link.** Map the Entra provider to the directory with
[`ldap.link=true`](iam-interactive-login.md#configure-a-provider), so that an Entra sign-in has the person's
directory username as its subject. Without it IAM gives them an `external-…` subject, which no directory lists, and
linking replies 404.

* **No object ID yet.** Someone who last signed in through Entra before IAM recorded object IDs gets 409 until they
  sign in through it again.
* **A recreated Entra account.** When a person's Entra account is deleted and created again, IAM holds two object IDs
  for them and cannot tell which is current, so linking gives 409. An administrator can assert the new object ID with
  `PUT /user/links/{subject}/{instance}`.
* **Admission is not checked again.** A person whom the provider's admission rule now refuses, but who can still sign
  in another way, can link their own Entra account.

## In deployment-all

The bundle runs the user directory with realm `default` reading `[iam, ldap]`, as in the example above.

* `standalone` and `in-memory` read the embedded directory with `anchor-field: entryUUID`. They register the
  development client `user-directory` with secret `user-directory-dev-secret`, and encrypt snapshots with synthetic
  cache settings. Everybody can read these values, so keep these profiles private.
* `compose` and `ide-to-compose` read the Compose OpenLDAP with `anchor-field: entryUUID`, and register the same
  development client and synthetic cache settings. Keep them private too.
* Every other profile needs `USER_CACHE_SECRET`, `USER_CACHE_SALT`, `USER_CACHE_ITERATIONS` and
  `USER_DIRECTORY_IAM_SECRET`. The bundle does not start without the cache settings. Register the `user-directory` client in the realm with that secret, IAM's audience and `iam:directory`.
  See [Clients](iam-realms.md#clients).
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
* Preferences and group channels share the `user` datasource with linked accounts. Only the `teams` link type offers
  addresses, for people and not for groups, so recipients get IM addresses once a Teams instance is configured, and
  groups get chat channels only from a link type added to the bundle.

## Anchors

Each subject has a stable anchor: the AD `objectGUID`, or the IAM user ID for a `db` user. A `file` user has the anchor
`file:<username>`. That anchor **cannot detect reuse**: a new account with a retired username gets the same anchor. It
also changes if the username's capitalisation changes in the realm settings. Do not reuse `file` usernames, and prefer
`db` or LDAP accounts for people. Anchors never appear in a reply.

A link stores the anchor qualified by the directory source that supplied the subject, as `<source>:<anchor>`. So
some directory changes **suspend links in bulk**, because every affected subject's anchor no longer matches:

* renaming a directory source in the realm settings;
* reordering a realm's sources, or adding one, so that a different source now supplies a subject;
* a scan that succeeds but returns nobody, or fewer people than it should, for example after a mistyped base DN or
  search filter: every missing subject counts as having left, and the guard suspends their verified links.

Suspension does not delete anything. Once the directory is right again, people who connected through OAuth can
connect again, people who linked through their sign-in can link again, and an administrator must re-assert administrator and `owner` links.
