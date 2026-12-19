# Interactive IAM login

Open a protected IAC link or run `chth login`. The selected realm handles sign-in.
Each application checks its own grants, scopes and RoleBindings. With multiple trusted realms,
choose the realm before IAM reuses a session. To change accounts, open the realm's `/login`
page and choose **Switch account**.

## Try it locally

Start the [all-in-one server](iam-realms.md#try-it) with a [development profile](iam-environments.md).
Open <http://localhost:8080/iam/realms/default/login> and use `chthonios` for both fields.
You can also start at a protected bookmark. IAM returns you to the original application
after sign-in. No external provider is required. **DO NOT USE IN PRODUCTION**.

A normal session ends after 30 minutes idle or 12 hours total. With **Remember me** enabled
and selected, those limits become 3 days and 7 days. The normal browser cookie lasts for
the browser session. IAM keeps the actual deadlines in SQL. Sign out from the account page
to end this realm session across applications. **Sign out everywhere** ends the user's browser
sessions in this realm. CLI logins, PATs and already issued access tokens have separate lifetimes.

## Use the CLI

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

### Select a target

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

### Migrate automation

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

## Register an application

Use HTTPS and configure the public URLs that browsers see. HTTP is reserved for explicitly
configured local loopback origins. Keep the public path identical to the installed service
path. Configure the proxy to preserve the public authority and scheme, discarding untrusted
forwarding headers. IAM and IAC use host-only, HttpOnly, SameSite=Lax cookies with Secure
on HTTPS. Use separate hosts for independent applications. Changing ports alone cannot
isolate cookies.

A single installation uses application `iac`, browser client `iac-browser` and device client
`chth-cli`. The common `chthonios.base-url` and service paths can supply the roots.
Explicit service roots take precedence. Set `chthonios.service.iam.base-url` consistently
on all services. The exact realm issuer adds `/realms/<realm>`. Set
`chthonios.service.iac.base-url` to the browser-facing IAC root.

Set custom API paths without leading or trailing slashes. For example,
`chthonios.service.iam.api.path=identity` serves the default realm under
`/identity/realms/default`, and `chthonios.service.iac.api.path=compute` serves the
callback at `/compute/login/callback`. Include the corresponding path in each explicit
service root and application public root.

For named applications, define the complete map on every IAM replica. An explicit map with
an IAC application replaces the implicit registration. This example grants Compute read access
to one group. Merge it into the existing client and grant lists before deployment. Spring
replaces lists.

```properties
chthonios.service.iam.base-url=https://login.example.org/iam
chthonios.service.iam.audience=https://services.example.org/iam
chthonios.service.iam.applications.compute.public-root=https://compute.example.org/iac
chthonios.service.iam.applications.compute.audience=https://services.example.org/compute
chthonios.service.iam.applications.compute.machine-client=iac-compute
chthonios.service.iam.applications.compute.realms=default
chthonios.service.iam.applications.compute.enabled=true

chthonios.service.iam.realms.default.clients[0].id=iac-compute
chthonios.service.iam.realms.default.clients[0].secret=${COMPUTE_SECRET_HASH}
chthonios.service.iam.realms.default.clients[0].audiences=https://services.example.org/iam
chthonios.service.iam.realms.default.clients[0].scopes=iam:groups
chthonios.service.iam.realms.default.grants[0].group=operators
chthonios.service.iam.realms.default.grants[0].audience=https://services.example.org/compute
chthonios.service.iam.realms.default.grants[0].scopes=iac:read
```

On Compute, supply the same IAM base and IAM audience plus these settings.

```properties
chthonios.service.iac.application-id=compute
chthonios.service.iac.base-url=https://compute.example.org/iac
chthonios.service.iac.audience=https://services.example.org/compute
chthonios.service.iac.realms=default
chthonios.service.iac.client.id=iac-compute
chthonios.service.iac.client.secret=${COMPUTE_SECRET}
chthonios.service.iac.interactive-auth=true
```

Supply the original secret from the deployment secret store and the corresponding
[encoded hash](service-authentication.md#configure-iac) to IAM. Register this machine
identity in each allowed realm and leave `acts-for-users` off. Use a separate machine
identity per application. All replicas of one application use the same registration.
The browser client here is `iac-browser-compute` and its only callback is
`https://compute.example.org/iac/login/callback`. Keep public and confidential IDs distinct.

**Use distinct audiences for independent permissions.** With a shared audience, a bearer
issued for one application works at the other, subject to its local rules. Separate
callbacks, machine identities and application handles still apply. One credential may name
one distinct IAC audience plus IAM. Specify the intended `resource` if more than one IAC
target is available. Keep `iac:*` scopes on the corresponding IAC grant and `iam:*` on IAM.
A machine client's flat scope ceiling applies to each eligible audience.

### Applications other than IAC

Another service can sign people in through IAM the same way, for example the user directory's
account connect. Give its registration `scopes`, a comma-separated list of the most its
browser sign-ins may carry. `scopes` defaults to `iac:read,iac:write`, which makes an
application an IAC deployment.

```properties
chthonios.service.iam.applications.user.public-root=https://platform.example.org/user
chthonios.service.iam.applications.user.audience=${chthonios.service.user.audience}
chthonios.service.iam.applications.user.machine-client=user-gateway
chthonios.service.iam.applications.user.realms=default
chthonios.service.iam.applications.user.scopes=user:self
```

- **Its browser client asks for `openid` plus these scopes.** The client here is
  `iac-browser-user`, and its only callback is `https://platform.example.org/user/login/callback`.
- **Each sign-in resolves to at most these scopes.** The token carries the ones the person's
  grants hold on the application's audience. A person granted `user:profile` on that audience
  still gets only `user:self`. With none of them granted, the resolve is refused.
- **The application's audience is not an IAC audience.** It never accepts `iac:*` scopes, a
  credential can name it beside one IAC audience, and `chth-cli` cannot ask for it.
- **Its return paths follow IAC's rules.** A path must lie under the public root and outside
  `/login/`, and may carry only IAC's query parameters, so carry anything else in the path.
  The user gateway's connect returns to `/user/connect/<realm>/<instance>`.
- **The implicit `iac` application stays.** Declaring only applications without IAC scopes
  leaves the single installation's `iac` registration, browser client and callback as they
  were. Declaring an application with IAC scopes replaces it as before.

IAM refuses to start if `scopes` is empty, if application `iac` lacks IAC scopes, if a scope is not of the form `service:name`
(lower case, such as `user:self`), names an `iam:` scope, or mixes `iac:` scopes with
others. IAC scopes are only `iac:read` and `iac:write`. An application without IAC scopes
needs an audience other than IAM's and IAC's. Applications that share an audience must
declare the same scopes.

### Realm controls

Set these under `chthonios.service.iam.realms.<realm>.interactive` and restart IAM.

| Setting | Default | Effect |
| --- | --- | --- |
| `enabled` | true | Register interactive clients |
| `browser-enabled`, `device-enabled` | true | Register the built-in browser and device clients respectively |
| `remember-me` | false | Permit a user to opt into longer browser or CLI access |
| `normal.idle`, `normal.maximum` | 30m, 12h | Browser idle and absolute limits |
| `remembered.idle`, `remembered.maximum` | 3d, 7d | Persistent browser limits |
| `cli-normal.idle`, `cli-normal.maximum` | 30m, 12h | CLI refresh limits |
| `cli-remembered.idle`, `cli-remembered.maximum` | 3d, 7d | Extended CLI refresh limits |
| `auto-redirect` | true | Skip provider selection with one enabled provider and no password sources |

Set both durations in a pair. Activity extends only the idle deadline. For a provider-only
realm, explicitly set the realm's `sources: []` in YAML. Omitting sources selects file,
database and LDAP. Browser passwords are independent of Basic and `password-for-token`.

Additional public registrations use `clients[n].id`, `grants`, `redirect-uris`, `resources`,
`scopes` and `require-consent` under the same interactive prefix. Choose `authorization_code`
with exact redirects, `urn:ietf:params:oauth:grant-type:device_code` or both. Add
`refresh_token` explicitly for rotation. Consent defaults on and is mandatory for every
device approval. Broader access requires new approval. Public clients have no shared
secret, machine grants or username exchange. Keep service delegation disabled.

An authorization request to the issuer's `/oauth2/authorize` needs one resource, explicit
scopes, state, PKCE S256 and a nonce for OpenID. Attempts last five minutes and codes
last 60 seconds. IAC uses the authenticated [browser operations](iam-realms.md#endpoints)
for its own application. The server retains the local return path. The opaque application
handle stays between the browser, its application and IAM. Keep handles out of SDK calls
to other services. ID tokens and upstream access tokens cannot authorize IAC requests.

## Configure a provider

Configure each upstream registration under
`chthonios.service.iam.realms.<realm>.providers.<key>`. Restart all replicas after edits.
For example, use the tenant's exact issuer and an application registered with callback
`https://login.example.org/iam/realms/default/callback/entra`.

```properties
chthonios.service.iam.realms.default.providers.entra.issuer-uri=${TENANT_ISSUER}
chthonios.service.iam.realms.default.providers.entra.client-id=${OIDC_CLIENT_ID}
chthonios.service.iam.realms.default.providers.entra.client-secret=${OIDC_CLIENT_SECRET}
chthonios.service.iam.realms.default.providers.entra.display-name=Corporate
chthonios.service.iam.realms.default.providers.entra.groups-from=graph
chthonios.service.iam.realms.default.providers.entra.graph.token-uri=${TENANT_TOKEN_URI}
chthonios.service.iam.realms.default.providers.entra.graph.client-id=${GRAPH_CLIENT_ID}
chthonios.service.iam.realms.default.providers.entra.graph.client-secret=${GRAPH_CLIENT_SECRET}
chthonios.service.iam.realms.default.providers.entra.admission.allowed-groups=${OPERATOR_GROUP_OBJECT_ID}
```

For Graph, use provider group object IDs in grants and bindings too. Replace the example
`operators` grant accordingly. Choose either `admission.allowed-groups` (any matching
provider membership) or `admission.allow-all=true`. Omitting both is permitted only
when every effective profile is a development profile. Review the default realm's
[shipped grants](iam-realms.md#grants-and-scopes) and all `system:authenticated`
bindings before admitting users. Local group memberships apply only after admission.

IAM uses the OIDC authorization code flow. It requests `openid`, and from [Entra](iam-realms.md#entra-object-ids) also `profile`, and expects an RS256 ID token with the required claims. Check
discovery for an exact issuer and query-free endpoints, S256 support, trusted signing
keys and compatible token authentication. With a secret, IAM uses `client_secret_post`
when advertised and HTTP Basic otherwise. Back-channel requests do not follow redirects.
Use a tenant-specific issuer and validate against the live tenant before enabling traffic.
Check issuer, audience, nonce and clock alignment. IAM uses no clock tolerance for the
upstream ID token. Avoid colons and reserved system identities in provider group names.

| `groups-from` | Requirements |
| --- | --- |
| `graph` | A UUID `oid` claim, tenant-specific application credentials and permission to read account status and transitive group membership. `graph.base-uri` defaults to `https://graph.microsoft.com/v1.0` and `graph.scope` to `https://graph.microsoft.com/.default`. A complete paginated result must match the first page's `@odata.count`. |
| `ldap` | A unique stable match in the realm directory. Set `ldap.claim=onprem_sid` with `ldap.attribute=objectSid`, or `employee_number` with `employeeNumber` only if immutable and never reassigned. Verify directory matching and nested membership. |
| `claim` | A complete array in `groups-claim` (default `groups`). Missing or overage results are refused. `claim-ttl` defaults to `chthonios.service.iam.groups-cache-ttl` (5m). Renew by signing in again when the snapshot expires. |

External identities are keyed by realm, exact issuer and subject. By default IAM assigns
a separate subject. An optional stable LDAP mapping with `ldap.link=true` reuses the
winning directory account, including its direct grants and RoleBindings. Email and user
names cannot establish a link. Conflicting links fail. A mapped identity can still use
Graph or claim groups. Membership evidence remains specific to the original sign-in,
including during refresh, event handling and PAT introspection.

Provider `enabled` defaults to true. Disabling a provider prevents renewal and causes
existing sessions to fail their next eligibility check. With `upstream-logout=true`,
register the realm issuer plus `/signed-out` as the return URL. IAM revokes locally first,
then uses the discovered logout endpoint with `client_id` and state. It retains no upstream
ID token hint. Check whether the provider accepts this and requires a confirmation.
If provider logout fails or the browser never returns, corporate SSO may remain active.

## Access changes and errors

LDAP and Graph admission are rechecked during session use and refresh. Claim membership
is a server-side snapshot. Both IAM and consuming services check the evidence deadline.
IAM looks up groups on behalf of a service with `iam:groups`. No group list belongs in
a JWT or identity header. A local change can take up to six minutes to reach a group rule
with the [default cache settings](service-authentication.md#when-iam-is-down).

External PATs and their children keep the original link, provider and evidence deadline.
Their effective expiry cannot exceed it. IAM checks eligibility on introspection. A revoked
PAT can still work at IAC for up to one minute, bounded by token and evidence expiry.
A signed JWT can retain its scopes until expiry (normally 30 minutes) subject to the
same evidence deadline. Review and revoke affected PATs separately after a link change.
Use dedicated service identities for long-running automation.

| Symptom | What to check |
| --- | --- |
| Invalid or expired sign-in, 400 | Reopen the original bookmark. Check the exact callback, issuer, clocks and host cookies. Avoid replaying a callback. |
| Bad credentials, 401 | Check the realm and credential. An expired application cookie can restart browser login once. API calls need explicit credentials. |
| Access denied, 403 | Check the account, admission groups, audience, grants and local RoleBindings. Switch accounts deliberately if needed. |
| Too many attempts, 429 | Wait a minute before trying again. |
| Unavailable, 503 | Check IAM, the machine client, broker, SQL pool and directory or provider. Required checks fail closed. Confirm revocation before reporting a successful sign-out. |
| Device approval denied or expired | Request a fresh code only if access is still needed. Confirm the verification URL and selected context. |

## Roll out and monitor

1. Back up IAM SQL and the matching `chthonios.service.iam.keys.passphrase` securely.
   Rehearse restoring them together on a private copy. Preserve the Stage 3 migration and
   Flyway history. For a blank schema let Flyway run the full chain. For Stage 3 validate
   `1.0.0.001` and apply pending migrations through `1.0.0.008`, including `002.1` and
   `005.1`. Stop on a checksum mismatch. Do not reset history or discard a working home.
   Deploy IAM with the application registrations while keeping the new application off traffic.
2. Enforce audience limits on issuance and verification, including HTTP, bus and cached
   credentials. Reissue incompatible PATs one target at a time. Drain older JWTs through
   their maximum lifetime. Test refusals for a bearer naming both applications and for
   a write attempted with only the target's read permission.
3. Verify every replica's public roots, exact callbacks, trusted issuers, service identities,
   clocks, shared IAM database and key material. Confirm live provider claims, permissions,
   consent and logout. Never deploy Stage 3 alone where Entra login is required.
4. Check delivery in both directions with separate resource packs, IAC databases, service
   credentials and route permissions. Confirm that commands, events and watcher subscriptions
   reach only the intended application. Check leader election under failover.
5. Enable the second application only after these checks. Test one browser session across
   both applications, a denial and sign-out. For rollback set
   `chthonios.service.iac.interactive-auth=false` on affected IAC replicas. To disable
   the realm's interactive grants too, set its `interactive.enabled=false`. Keep schema,
   audience checks and explicit API authentication in place.

### Isolate routes

Use the [Context](../deployment-all/src/test/resources/interactive/context.properties)
and [Compute](../deployment-all/src/test/resources/interactive/compute.properties)
fixtures as a property reference. Within `chthonios.service.iac`, pair
`internal.queue.uri` with `uri.sdk`. Point `privileged.consumer.queue.uri` and all three
`privileged.producer.queue.uri` variants (`.fwd`, `.fwd.iac`, `.sdk`) to that application's
privileged queue. Isolate `event.queue.uri`, `event.topic.uri`, watcher groups and reply
destinations. Separate `chthonios.service.cache.namespace`,
`chthonios.service.datastore.namespace.iac` and Hazelcast clusters as appropriate.
Assign broker ACLs per application, including privileged, expiry and dead-letter queues.
Each CLI endpoint needs its own configured SDK target. An audience change cannot reroute
a message. Keep Camel URIs under operator control.

### Watch the rollout

Export the Micrometer timer `iac.interactive.iam` for resolution latency and timeout
rates by application. Watch `iam.interactive.sql.pending` and
`iam.interactive.sql.utilization` for pool saturation. Break down
`iam.interactive.events` by operation, application and status to investigate admission
denials, failed redemptions, callback replays or refresh failures. Configure a private
exporter. Use `InteractiveAudit` logs to correlate sign-ins, switches, approvals, links
and revocations. Restrict audit access. Exclude request bodies, authorization headers,
cookies, callback parameters, credentials, passphrases and raw claims from logs and traces,
including at proxies and the broker.

### Repeat the database checks

The default profile checks run H2 without Docker. To include both PostgreSQL profiles, cache
`postgres:17` and `apache/artemis:2.57.0-alpine` in a local Docker engine and run

```sh
mvn -o -pl deployment-all -am -Dtest=InteractiveProfilesTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Diam.postgres.smoke=true test
```

Expect five tests including both named profile runs. Each uses new containers on random
loopback ports and separate schemas. These checks exercise real JMS with embedded LDAP,
a private Hazelcast member and election disabled. Check production broker ACLs, directory
integration, distributed election and provider compatibility separately.
