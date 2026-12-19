# Browser sign-in

How people sign in with a browser, how long sessions last, and how to register an application that uses IAM for sign-in.
Each application checks its own grants, scopes and RoleBindings. With multiple trusted realms, choose the realm before
IAM reuses a session. To change accounts, open the realm's `/login` page and choose **Switch account**.

- [Try it locally](#try-it-locally)
- [Register an application](#register-an-application)
- [Session and sign-in settings](#session-and-sign-in-settings)
- [Isolate applications from each other](#isolate-applications-from-each-other)
- [Problems](#problems)

## Try it locally

Start the [all-in-one server](index.md#try-it) with a [development profile](set-up.md).
Open <http://localhost:8080/iam/realms/default/login> and use `chthonios` for both fields.
You can also start at a protected bookmark. IAM returns you to the original application
after sign-in. No external provider is required. **DO NOT USE IN PRODUCTION**.

A normal session ends after 30 minutes idle or 12 hours total. With **Remember me** enabled
and selected, those limits become 3 days and 7 days. The normal browser cookie lasts for
the browser session. IAM keeps the actual deadlines in SQL. Sign out from the account page
to end this realm session across applications. **Sign out everywhere** ends the user's browser
sessions in this realm. CLI logins, PATs and already issued access tokens have separate lifetimes.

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
[encoded hash](iac-access.md#configure-iac) to IAM. Register this machine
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

IAM refuses to start if `scopes` is empty, if application `iac` lacks IAC scopes, if a scope is not of the form
`service:name` (lower case, such as `user:self`), names an `iam:` scope, or mixes `iac:` scopes with others. IAC
scopes are only `iac:read` and `iac:write`. An application without IAC scopes needs an audience other than IAM's and
IAC's. Applications that share an audience must declare the same scopes.

## Session and sign-in settings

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
last 60 seconds. IAC uses the authenticated [browser operations](reference.md#endpoints)
for its own application. The server retains the local return path. The opaque application
handle stays between the browser, its application and IAM. Keep handles out of SDK calls
to other services. ID tokens and upstream access tokens cannot authorize IAC requests.

## Isolate applications from each other

Use the [Context](../../deployment-all/src/test/resources/interactive/context.properties)
and [Compute](../../deployment-all/src/test/resources/interactive/compute.properties)
fixtures as a property reference. Within `chthonios.service.iac`, pair
`internal.queue.uri` with `uri.sdk`. Point `privileged.consumer.queue.uri` and all three
`privileged.producer.queue.uri` variants (`.fwd`, `.fwd.iac`, `.sdk`) to that application's
privileged queue. Isolate `event.queue.uri`, `event.topic.uri`, watcher groups and reply
destinations. Separate `chthonios.service.cache.namespace`,
`chthonios.service.datastore.namespace.iac` and Hazelcast clusters as appropriate.
Assign broker ACLs per application, including privileged, expiry and dead-letter queues.
Each CLI endpoint needs its own configured SDK target. An audience change cannot reroute
a message. Keep Camel URIs under operator control.

## Problems

| Symptom | What to check |
| --- | --- |
| Invalid or expired sign-in, 400 | Reopen the original bookmark. Check the exact callback, issuer, clocks and host cookies. Avoid replaying a callback. |
| Bad credentials, 401 | Check the realm and credential. An expired application cookie can restart browser login once. API calls need explicit credentials. |
| Access denied, 403 | Check the account, admission groups, audience, grants and local RoleBindings. Switch accounts if needed. |
| Too many attempts, 429 | Wait a minute before trying again. |
| Unavailable, 503 | Check IAM, the machine client, broker, SQL pool and directory or provider. Required checks fail closed. Confirm revocation before reporting a successful sign-out. |
| Device approval denied or expired | Request a fresh code only if access is still needed. Confirm the verification URL and selected context. |
