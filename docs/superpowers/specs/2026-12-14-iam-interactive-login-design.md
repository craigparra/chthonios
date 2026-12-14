# Stage 4 — Interactive sign-in across IAM realms

Design for review · 14 December 2026 · Baseline `1d020a3`

This extends [IAM realms and OAuth](2026-12-13-iam-realms-oauth-design.md) through Stage 4.
The settings and commands proposed here describe future behaviour. For the running system see
[IAM environments](../../iam-environments.md), [IAM realms](../../iam-realms.md) and
[service authentication](../../service-authentication.md).

## What the user experiences

A colleague on the VPN opens a protected VM link. Compute finds a rule a person could satisfy.
IAM selects the corporate realm and sends the browser to its only identity provider, Entra.
With a Microsoft session already open, the colleague may go straight back to the VM. Compute
checks their rights there. Opening Context later reuses the IAM sign-in. Context still checks
its own permissions. Either service can refuse access independently.

An administrator on SSH runs `chth login`, approves the displayed code in a browser on another
machine and returns to the terminal. A headless script can continue to use a PAT or a machine
identity. No browser, CLI or service needs the user's Microsoft password.

Keep a blank local installation usable. Keep IAM as the identity provider even when it shares
a JVM with IAC. Each IAC installation owns its resources, RoleBindings and database. This stage
does not add account creation screens, password recovery, an administration UI, a gateway or
[service delegation](2026-12-14-iam-service-delegation-design.md).

## Approaches

| Choice considered | Consequence | Decision |
| --- | --- | --- |
| Require users to visit IAM first | A bookmarked protected resource gives no useful way in | Start sign-in from an eligible IAC link after evaluating its rules |
| Give each application an independent login session | Less traffic to IAM, but revocation, expiry and logout diverge | IAM resolves each authenticated browser request |
| Put shared sessions in Hazelcast | Adds cache membership and eviction behaviour to login | Use IAM SQL for durable state and consistent revocation across replicas |
| Use one audience for the cluster | Simple bearer reuse, one common scope boundary | Independent targets by default, intentional sharing allowed |
| Always show a provider chooser | Extra click for most internal users | Redirect automatically when only one external method is usable |
| Save CLI credentials in a file by default | Portable but leaves a long-lived secret on disk | Native store first, file storage by explicit opt-in |

The following sections record the decisions. **Proposed details** identify engineering choices
made to complete the design, including example names and paths. They can be refined in the plan.

## Changes to the existing IAM contract

| Stage 3 starting point | Required change |
| --- | --- |
| `RealmSecurity` runs statelessly and ignores CSRF checks | Isolate interactive requests in a browser security chain with CSRF and SQL-backed transactions. Keep token APIs and bus consumers independent of browser cookies |
| `RealmClient` models confidential clients with a secret hash | Register explicit client types, allowed grants, redirects, PKCE requirements and consent policy. A missing secret must never turn a machine client into a public one |
| `Discovery` advertises client credentials and exchange | Publish actual realm endpoints, code, device and refresh support, S256, supported scopes and client authentication methods. Keep registration-specific restrictions |
| `AccessTokenClaims` takes the subject from a registered client ID | For interactive grants derive the person from the authenticated realm principal and retain the client as `azp`. Never confuse a browser client with a user |
| `RealmRoutes` dispatches named operations | Extend the allowlist for authenticated application operations. Keep the same transport-independent decisions, error bodies and thread cleanup |

Use Spring Security's authorization server and OAuth2 login support within the existing realm
selection boundary. Keep the configured issuer stable. Issue OIDC ID tokens only for eligible
OpenID requests and bind them to the requesting client. Resource servers accept access credentials
only. Keep groups out of tokens. For ordinary applications bind each authorization code to its
registered client, redirect, resource and verifier. Allow refresh only for explicitly eligible
grants. Public device clients can redeem, rotate and revoke their own grant without a shared secret.

## Applications and routing

An application is a logical deployment. Its replicas share configuration, database and destinations.
Context and Compute may use the same binaries, cluster, broker and IAM, with different resource
packs, pods, databases, credentials and release schedules. Scaling Compute adds no IAM clients.

| Setting | Context | Compute |
| --- | --- | --- |
| Application ID | `context` | `compute` |
| Public root | `https://context.example.org/iac` | `https://compute.example.org/iac` |
| Audience | `https://services.example.org/context` | `https://services.example.org/compute` |
| Browser client | `iac-browser-context` | `iac-browser-compute` |
| Machine client | `iac-context` | `iac-compute` |
| Broker destination prefix | `CONTEXT` | `COMPUTE` |

**Proposed details.** Maintain an administrator-controlled IAM application map with these identities,
exact callback URLs and permitted realms. For a single installation derive the public roots from
`chthonios.base-url` and configured service paths, honouring explicit overrides including
`chthonios.service.iam.base-url`. Never construct the issuer or callback from request headers.
Keep the existing single IAC audience and machine client conventions. Supply `iac-browser` and
`chth-cli` in every realm unless disabled. Generate distinct browser registrations for named apps.
Reject ambiguous mappings and client ID collisions at startup. The browser and CLI use public
clients. Bind the separate authenticated machine client to exactly its own application in each realm.
Preserve its group lookup and introspection configuration. Leave `acts-for-users` off.

Spring profiles and environment overrides choose the local resource pack, datasource, audience
(`chthonios.service.iac.audience`), trusted realms, client and Camel URIs. For separate applications
isolate internal queues and matching SDK producers, privileged consumers and all forwarding producers,
event queues and topics. Check watcher subscriptions, cache keys and leader election names for overlap.
Restrict broker access per application, especially privileged destinations. A prefix alone grants no
protection. Shared destinations can deliver a VM command to a Context pod even with separate databases.

The existing SDK has one `chthonios.service.iac.uri.sdk` target per configured instance. Pair each
CLI endpoint with its target SDK for Stage 4. A shared multi-target process needs an explicit
server-side mapping from application ID to a configured producer. Never accept a caller-supplied
Camel URI. Changing the audience alone does not reroute messages.

## Prerequisite — preserve the audience of each grant

Today `AccessService` combines selected grants into a flat scope list. If someone can write Context
and read Compute, a token naming both can satisfy Compute's write scope check. Local RoleBindings
still apply, but they cannot reconstruct the original scope assignment.

1. Register every IAC audience with IAM. Keep grants grouped by audience through policy evaluation.
   Issue at most one distinct IAC audience per credential. Require a single target when several
   are possible. Reject ambiguous or conflicting selections with `invalid_target`. Preserve implicit
   selection in the single-target installation.
2. Derive IAC scopes exclusively from the selected IAC grant. Preserve combinations with IAM's own
   audience where needed, with `iam:*` and `iac:*` confined to their respective grants. Reject
   mismatched namespace assignments. The shipped default grant stays with the original audience.
   Registering another application must never copy that grant.
3. Apply this to code, device, refresh, password and client credentials, session resolution, legacy
   exchange, PAT issue and introspection. Cap user access by client and requested scopes. Today's
   machine client scope list applies to every registered audience. Use separate registrations
   for different machine rights unless per-audience caps are explicitly implemented.
4. Reject previously issued ambiguous credentials at verification. **Proposed detail.** For IAC
   credentials accept only the configured target and optionally the known IAM audience. Reissue
   incompatible PATs and drain older tokens before enabling the second application. Check both
   HTTP and the bus. Keep PAT group limits intact.

Administrators can deliberately give two applications the same audience. Bearers for that audience
can reach both with identical scope ceilings. They still face independent RBAC. Browser handles,
callbacks, machine clients, queues and data remain separate. Use distinct audiences whenever an
IAM decision must distinguish the applications. One human sign-in works in either configuration.

## When IAC starts login

`chthonios.service.iac.interactive-auth` defaults to true in all environments. Eligibility requires
an HTTP GET for a resource, an explicit HTML preference and browser navigation. Exclude API fetches,
wildcard-only Accept, JSON, CLI, bus messages, writes and previews. Respect navigation metadata
when present. Never replay a mutation. Turning this off disables the browser integration for that
application. Basic and IAM password exchange remain independent controls.

Use the same namespace, role, resource name, verb and subject evaluation as `ResourceAuthenticator`.
Return a structured reason for denial internally so the HTTP layer never infers login eligibility
from a generic exception or a second, approximate RBAC implementation.

| Situation | Result |
| --- | --- |
| Explicit token or Basic supplied | Existing credential checks win over cookies. No HTML redirect on failure |
| No matching rule, or anonymous access allowed | Preserve that result for an anonymous request. No forced sign-in |
| A supplied Cryptograph satisfies a rule | Honour the existing direct match, subject to applicable scope checks |
| Only Cryptograph could grant access and it is missing | 401 when anonymous, 403 when authenticated. No login or passphrase prompt |
| A matching User, named Group or `system:authenticated` could help an anonymous visitor | Start login on eligible navigation, including mixed rules that also allow Cryptograph |
| Valid authenticated caller denied by scopes or RBAC | 403. An HTML denial can offer a deliberate account or realm change |
| Unknown or expired application cookie | Clear it and reconsider an otherwise anonymous navigation once |
| Required IAM session or group resolution unavailable | 503. No anonymous retry or redirect loop |

A Cryptograph is a prearranged header (`x-chth-iam-passphrase`). Never solicit, echo, log, save,
forward to IAM or delegate it. A failed explicit secret stays on the existing error path. Mixed
rules can initiate sign-in when no secret was supplied. Prefer a qualifying login redirect over a
Basic challenge. Keep API challenge behaviour for eligible password clients. An authenticated
request stays authenticated even if a rule would have admitted an anonymous caller.

**Proposed detail.** Limit ambient application cookies to eligible HTML reads and explicit
browser-session controls. Keep programmatic calls and resource mutations on explicit credentials.
An IAM visit cannot silently authorise an API write. Clear request and thread-local identity at
each boundary, including Camel consumer reuse.

## Browser flow and trust boundaries

1. IAC selects the first trusted realm by default. Offer an explicit switch when several are trusted,
   including a way to reach it before automatic SSO. Changing realms restarts the transaction against
   the selected configured issuer. Never accept an arbitrary identity provider URL.
2. IAC starts authorization code with PKCE S256. Bind the attempt to the initiating browser, issuer,
   client, exact redirect URI and safe local return path. Validate state, OIDC nonce and issuer.
   Reject replay, foreign origins, encoded external redirects and unknown callback paths.
3. IAM reuses a live realm session or authenticates the user, checks admission, grants and consent,
   and sends a short-lived single-use code to the registered callback. No accessible target gives
   a terminal denial with an account switch option.
4. IAC completes the exchange on the server. IAM issues an opaque application reference bound to
   the realm session, application, client and audience. The browser receives a host-only application
   cookie. IAM keeps its own separate realm SSO cookie. Redirect to the saved local link and run
   the original authorisation again. A successful login alone grants no resource access.
5. On every authenticated browser request IAC authenticates as its machine client and resolves the
   reference with IAM. IAM checks the binding, revocation, lifetimes, user and current grants,
   returning only the access allowed for this application. IAC applies its own scopes and RBAC.
   Use an in-process Camel route when co-located and authenticated messaging when separated.

**Proposed details.** Store pending attempts in IAM SQL. A random short-lived correlation cookie
at IAC binds the browser to the verifier and return path held by IAM. Allow simultaneous tabs.
Expose narrowly scoped start, completion and resolution operations to the registered service
through the existing IAM transport adapters. Completion verifies the code and PKCE under the
browser registration and separately authenticates the machine. Only this first-party flow may
obtain an application handle. Standard OAuth clients receive standard token responses. Where an
internal queue requires a credential, resolve to a short-lived target JWT for this request only.
Never put a browser cookie on a resource message or cache a positive session check at IAC.

Use TLS, Secure, HttpOnly, SameSite=Lax cookies with application-specific names and narrow paths.
Use separate hosts for independent trust boundaries. Cookie paths are routing conveniences.
Allow HTTP only on explicit local development origins. Rotate identifiers at login and account
switch. Protect forms, approvals and logout against CSRF. Keep reusable credentials out of redirects,
referrers, access logs, tracing and error pages. Immediately remove callback parameters by
redirect. Serve sensitive pages with no-store, restrictive content policy and no framing.
Follow [OAuth security best practice](https://www.rfc-editor.org/rfc/rfc9700.html) for redirects,
PKCE and refresh token handling.

## IAM pages, consent and identity

Render login, realm selection, consent, device approval, denial and signed-out pages in Thymeleaf.
Package the [Tentacles logo](../../images/tentacles.jpeg) locally. Follow system light and dark
preferences with CSS, with no manual toggle, external asset requests or JavaScript dependency.
Use labelled controls, visible keyboard focus, readable errors, password manager support and
accessible contrast. Show the active realm, requesting application and purpose of the action.

Offer the realm's configured password sources and provider buttons. Preserve source order and
stop on a bad password at the first matching source. Browser password sign-in is independent of
`password-for-token`. With exactly one external provider and no password method, redirect there
by default. A realm can keep the chooser. Account switching, cancellation, provider errors and
signed-out pages must remain reachable without automatically starting another attempt.

Require consent by default for new clients. Remember approval per realm, user, client, target
and scopes. Ask again for additional access. Recheck current grants every time. Trusted built-in
IAC browser clients are exempt. Device approval is always explicit, including when signed in.
Interactive pages run over HTTP(S) only. Never expose a generic browser path through the bus.

### External providers

Configure providers per realm and restart to apply changes. IAM validates the configured issuer,
client, signature, audience, time bounds and nonce before accepting an OIDC result. Only IAM issues
service credentials for these users. Services continue to reject upstream tokens.

| Concern | Behaviour and consequence |
| --- | --- |
| Identity | Key an external identity by realm, issuer and subject. Never link by email, display name or username |
| Directory linking | Configure per provider. When enabled, match a stable claim to an immutable directory attribute, such as an on-premises SID. A unique verified link reuses the local subject, grants and RoleBindings |
| Separate identities | Without linking, assign a stable distinct realm subject. Never merge local permissions because the names look alike |
| Ambiguity | Deny required links with zero or multiple matches. Reject conflicting re-links. A directory outage is an availability failure |
| Groups from LDAP | Require the unique directory match. Use existing nested membership and local group rules |
| Groups from Graph | Use IAM's application identity for transitive membership. Configure tenant permissions, handle pagination and treat incomplete results as failures |
| Groups from a claim | Keep the validated login snapshot server-side. Reject omitted or incomplete memberships including overage indicators when required |
| Admission | Per provider, allow everyone explicitly or require membership in at least one configured group. Outside local development refuse to enable an unconfigured provider |

**Proposed details.** Persist the external link atomically with a uniqueness constraint. Generate
a reserved, collision-checked local identifier for unlinked identities, compatible with existing
realm-qualified subjects. Preserve the authentication source in audit records. Admission checks
use that provider's verified memberships before granting a session. Apply local file and DB
memberships separately for authorisation. Restrict group mapping to trusted names or stable IDs,
excluding reserved system identities. Honour the realm qualification rules for IAC bindings.
An LDAP mapping used only to read groups need not merge user identities.

Re-evaluate admission at sign-in and refresh. Check it during session resolution using bounded
membership freshness. A removed member loses eligibility when the source is rechecked.
Claim-only providers cannot report later changes through an old snapshot. **Proposed detail.**
Expire that evidence at the configured freshness limit and require fresh provider authentication
before extending access. Do not silently treat stale evidence as approval. Group caches, existing
JWT expiry and PAT introspection caches mean removal is not instantaneous. Disabling a provider
blocks renewal through it. Revoke affected sessions when disabling or changing links.

Review the [shipped grants](../../iam-realms.md#grants-and-scopes) before admitting a tenant.
In `default`, every authenticated user can initially receive `iam:tokens`, `iac:read` and
`iac:write`. IAC's `system:authenticated` covers every trusted realm. Narrow both grants and
bindings as needed. Other realms need explicit grants. Admission alone never creates a grant.

### Linked accounts, caches and long-lived access

**Proposed details.** Linking preserves the subject and direct grants. With LDAP groups selected,
both login methods see the same directory memberships. With Graph or claim groups selected,
membership-based permissions can differ by method. Never combine memberships from separate
sign-ins. For example, signing in with an LDAP password must never acquire a Graph group left
in a cache by an earlier Entra session.

Today IAM's `GroupService` and IAC's `GroupLookup` cache by realm and user. Extend the lookup
contract and both cache keys with verified source and evidence version where needed. Carry a
non-secret reference through signed credentials, checked identity details, introspection, trusted
events and later delegation. Resolve it only for the matching realm and subject. Never trust a
request header to select the source. A subject-only lookup can return the canonical directory
memberships for a local user. Refuse ambiguous external lookups rather than guessing the last
provider used. Enforce evidence expiry even on a cache hit. Test simultaneous sessions for the
same user with different memberships, including on different replicas.

An external sign-in may obtain a PAT only through an eligible IAM grant with `iam:tokens`.
Bind the PAT and any derived PAT to its original source and identity link. Extend owner lookup
to resolve persistent external identities. During introspection recheck provider admission,
account status, current grants and group limits. Refuse a disabled source, changed link or expired
evidence. A provider outage gives an availability error. Never use a later password sign-in
as substitute evidence. Where only a claim snapshot exists, cap the PAT at that snapshot's
expiry and show the effective deadline at issue. Prevent derived credentials and positive caches
from extending the deadline. For durable automation prefer a dedicated service identity.
Browser logout alone does not revoke a PAT.

## State, expiry and logout

| Credential | Lifetime and revocation |
| --- | --- |
| Normal browser session | 30 minutes idle, 12 hours absolute. Browser session cookie |
| Remember me | Disabled by default. When enabled by the realm and selected, 3 days idle, 7 days absolute, persistent cookies bounded by that deadline |
| Application reference | Dies with the parent session or earlier on revocation. A stored cookie cannot resurrect it |
| CLI refresh family | Independent from the approving browser, with idle and absolute limits and single-use rotation |
| JWT and PAT | Existing expiry, revocation and cache behaviour. Browser logout cannot recall a locally verified JWT |

Activity extends idle time only. Authenticated use of either application counts against the same
parent session. Remember me changes lifetimes, never stores a password and never overrides upstream
policy. **Proposed details.** Use the normal and extended time limits as initial CLI defaults,
selected independently using `chth login --remember-me` when the realm allows it. Keep browser
and CLI expiry configurable separately. Bound refresh by original consent, target and current
policy. Refuse reuse and revoke the compromised family. Require reapproval for wider access.

IAM owns SQL records for pending requests, codes, sessions, handles, consent, device grants,
refresh families and external identity links. Provide equivalent H2 and PostgreSQL Flyway schema
changes. Store opaque secrets as digests where only equality is needed. Encrypt recoverable
secrets. Use atomic redemption, expiry and revocation checks across replicas. Index lookups and
prune expired records. Retain replay evidence through the relevant validity window. A restart
preserves sessions with persistent storage and stable keys. In-memory development resets them.

Signing out revokes the current IAM session and all its application references in that realm.
“Sign out everywhere” revokes every browser session for that user in the realm. Other realms,
CLI sessions, PATs and independent machine credentials remain separate. Other hosts clear stale
cookies on next use. Show a signed-out page with a manual sign-in button. Upstream logout is
opt-in per provider. Complete local revocation first, then use a registered return URI and
[provider logout](https://openid.net/specs/openid-connect-rpinitiated-1_0.html) when supported.
If upstream logout fails, explain that corporate SSO may still be active. If IAM is unreachable,
do not claim server-side revocation succeeded.

## CLI and named contexts

Update the repository's [Bash entry point](../../../chth), which currently intercepts login,
requests a legacy UUID and writes a single credential. Align console help with the new behaviour.
Use the configured CLI service URL and realm discovery. Retire legacy token URLs and reject old
UUID credentials with a sign-in instruction.

```sh
chth login
chth login --context compute
chth context list
chth context use compute
chth --context compute get vm
chth logout
```

A context records IAM base URL, realm, target application, audience, CLI endpoint and a credential
reference under `~/.chth` or `X_CHTH_HOME`. A per-command override leaves the selected context
unchanged. Supply a ready local default. Keep existing endpoint environment settings as inputs
for that default. Never send a saved credential to an overridden endpoint without verifying its
binding. Login against one target never overwrites another. A new context needs explicit target
metadata or a configured application mapping.

**Proposed detail.** The all-in-one development default points to `http://localhost:8080/cli/`
and `http://localhost:8080/iam/realms/default` with the shipped IAC audience. An administrator
can preconfigure named contexts. Support local context creation with explicit URLs, realm,
application ID and audience for independent deployments. Apply selection before forwarding
arguments to the server. Show the selected target and account in `context list`, never a token.
Reject unknown contexts before issuing any network request.

1. Request a device code for `chth-cli` and the selected resource. Print the verification URL
   and user code. A browser on another device works. The browser shows realm, account, application,
   code and requested scope before approval. SSO may skip login but never approval.
2. Respect polling intervals, pending and slowdown responses, denial, expiry and cancellation
   per [OAuth device authorization](https://www.rfc-editor.org/rfc/rfc8628.html). Limit attempts,
   expire codes and allow only one successful redemption.
3. Prefer macOS Keychain, Windows Credential Manager or Linux Secret Service. File fallback
   requires explicit opt-in. **Proposed details.** Check storage before starting, use a private
   directory and owner-only file or equivalent ACL, and reject unsafe paths. Lock refresh per
   context and replace credentials atomically. If secure storage is unavailable, explain the
   fallback without writing a secret. Keep tokens out of arguments, command output and history.
4. Scope storage by context, issuer, client, account and target. Refresh only for the selected
   audience. On logout revoke that family and remove local credentials. Report any remote failure.
   Preserve other contexts. Never silently fall back to a different context or automation identity.

## Release and verification

- Start from empty H2 in `in-memory` and `standalone`, then exercise PostgreSQL with `compose`
  and `ide-to-compose`. Retain **DO NOT USE IN PRODUCTION**. These profiles may allow unrestricted
  provider admission. BTA, test, stage and production require explicit settings and private secrets.
  Keep Basic off by default there. No provider registration is required for local password login.
- Test browser redirects through two IAM replicas, both Camel transports and independent Context
  and Compute installations. Confirm one sign-in, separate decisions and no cross-delivery. Test
  shared audience explicitly. Prove a Context writer cannot gain Compute write through any flow.
- Cover all denial rows, bad credentials, mixed bindings, missing providers, consent increases,
  realm switching, return URL rejection, callback replay, CSRF, idle and absolute expiry, concurrent
  tabs, logout scopes, cached memberships, dependency outages and claim overage.
- Test two CLI contexts against different targets, concurrent refresh, revoked and replayed
  grants, headless storage refusal and opt-in, denial and expired codes. Test provider linking
  conflicts and identical usernames across realms. Verify system colours and keyboard-only use.
- Monitor IAM resolution latency, SQL pool saturation, timeout rates, denied admissions and
  redemption failures. Audit logins, switches, approval, link changes and revocation with realm,
  subject, application, outcome and correlation ID. Redact secrets and avoid raw claims.
- Roll out IAM schema and issuance controls, consumer verification and isolated routes before
  enabling multiple audiences. Verify provider callbacks, public URLs, keys and clocks on every
  replica. Never deploy Stage 3 alone where Entra sign-in is required. Disabling interactive login
  preserves explicit API credentials. Do not roll back audience checks while independent targets exist.

The builder owns table and endpoint names, Spring filter placement, template layout, native
credential helpers, cleanup scheduling and performance tuning. Preserve the observable decisions
above. Stage 4 must work and ship without any Stage 5 permission.
