# Messaging in Chthonios

17 December 2026 · Server design for review

## Intent

Send a text notification with one body and a few headers. The same call can
address many transports and several providers on each. A richer JSON request
can tailor any delivery without a custom transformation in the caller.
Operators install capabilities through dependencies, configure named identities
and retain control of backend credentials. A UI or CLI can follow a personal
or shared inbox and recover missed changes after disconnecting.

Keep the useful behaviour of the upstream mail and messaging projects. Replace
the routing slips, embedded Groovy, vendor branches, mutable exchanges shared
across transformations and inconsistent single versus multiple results.
Leave the upstream tree untouched. There is no requirement to migrate its
database, queue names or vendor SDKs.

## Approaches

Craig chose **Java orchestration with Camel at service boundaries**. Spring
assembles the catalog. Ordinary Java resolves a request, prepares every
delivery, executes it and reports the results. A provider calls a Chthonios SDK
at execution time. This keeps the important behaviour testable without Camel
and keeps service deployment choices out of the domain model.

* Camel routing slips, splitters and aggregation would expose each step in
  route tooling. They also make inheritance and failure isolation depend on
  exchange mutation and ordering, the main problems in the old gateway.
* Java planning followed by generated Camel provider routes separates
  validation from execution. It duplicates provider registration and adds a
  second execution contract for each plugin.

Craig also chose separate Maven modules for transports and providers. Bundling
standard plugins would reduce module count but force unrelated capabilities
into deployments. For HTTP authentication the chosen SPI lives inside
`bus-http`. A hardcoded grant would make the next strategy invasive, while
separate artifacts for each authentication scheme add little today.

## Boundaries and delivery order

| Component | Responsibility |
| --- | --- |
| `core` | Wire models and SDKs for messages, named mail adapters and inbox operations. No gateway or plugin dependency |
| `message-spi` | Small Java contracts for registration, binding, preparation, execution and outcomes |
| `api-message` | Authenticated send, plugin discovery, resolution, planning, bounded dispatch and reporting |
| `message-transport-{mail,im,sms,inbox}` | Four independent modules depending on the SPI. Each owns its typed vocabulary and validation |
| `message-provider-{smtp,slack,telstra,inbox}` | Four independent modules. Each brings its transport transitively, plus SDK access through core |
| `bus-mail` | One or more independently addressed SMTP adapters and cached attachment resolution |
| `bus-http` | Existing HTTP bridge plus a backend authentication SPI and OAuth2 client credentials |
| `api-inbox` | Inbox access, durable notifications, interactions, retention and push |

Build the wire contracts and direct mail path first, then the gateway and SMTP
provider. Extend HTTP authentication and add Slack and Telstra. Build the
independent inbox service and connect its provider. Verify composition in
`deployment-all` and in separate processes. This is a proposed sequence.
Each service has a usable direct contract. A provider is a library in the
gateway process. The corresponding adapter or inbox may be remote.

The agreed scope is immediate delivery. Exclude durable gateway jobs, retries,
fallback providers, reconciliation, exactly-once claims, templates, inbound
vendor messaging, delivery receipts and a new UI or CLI. The inbox is for
notifications such as web toasts. Exclude inbox attachments and Document
integration. These modules have no IAC dependency. Any future declarative
facade or resource watch belongs to a separate design.

Craig chose the module boundaries, two input forms, precedence, multiplicative
selection, plugin responsibilities, full preflight, immediate execution,
adapter ownership, attachment lifecycle and inbox behaviours described below.
Exact names, examples, limits, error conventions, storage and access mechanics
are engineering proposals for review.

## Sending a message

Use `POST /message/send`, the equivalent request/reply bus operation and
`Messages.send(String, headers)` or `Messages.send(MessageRequest, headers)`.
The HTTP endpoint also accepts UTF-8 `text/plain`. Encode the bus body as
a JSON string or object. Decode once according to content type and JSON node
type. A JSON-looking string is still text. No double escaping.

A single text request can fan out as follows. The blank line separates headers
from the JSON string.

```http
Content-Type: application/json
x-chth-message-transports: mail,im,sms
x-chth-message-mail-to: ops@example.org
x-chth-message-im-providers: engineering,corporate
x-chth-message-im-engineering-to: C01234
x-chth-message-im-corporate-to: C05678
x-chth-message-sms-to: +61400000000

"Deployment succeeded"
```

The richer form selects transports and instances by map key. A selected
entry with value `{}` inherits all applicable fields.

```json
{
  "content": "Deployment succeeded",
  "subject": "Release 42",
  "transports": {
    "mail": { "to": ["ops@example.org"] },
    "im": {
      "to": ["C01234"],
      "providers": {
        "engineering": {},
        "corporate": { "to": ["C05678"], "content": "Release 42 is live" }
      }
    },
    "inbox": { "to": ["operations"] }
  }
}
```

For a deployment with mail defaults, a text string and `x-chth-message-to`
suffice. A configured default recipient can reduce that to the string alone.

```yaml
chthonios.service.message:
  default-transports: [mail]
  transports:
    mail:
      default-providers: [primary]
      providers:
        primary: { type: smtp, adapter: corporate }
        secondary: { type: smtp, adapter: internal }
    im:
      default-providers: [engineering]
      providers:
        engineering: { type: slack, adapter: slack-engineering }
        corporate: { type: slack, adapter: slack-corporate }
    sms:
      default-providers: [australia]
      providers:
        australia: { type: telstra, adapter: telstra }
    inbox:
      default-providers: [native]
      providers:
        native: { type: chthonios, realm: default, client: inbox-sender }
```

### Resolution rules

1. A selector header replaces the corresponding map's selection. Keep matching
   entries as metadata. A header can select a configured instance absent from
   the body. Only selector headers and map keys select. A field override alone
   never adds a destination. An omitted selection uses configured defaults.
   A present empty selection, null, duplicate key or name, unknown selector or
   unresolved default is invalid. Never silently send via mail on error.
2. For each selected pair merge low to high in this order. Deployment defaults
   (common, transport, instance), common body, common headers, transport body,
   transport headers, provider body, provider headers. A supplied value
   replaces the whole field, including arrays and objects. An empty collection
   can clear an optional field. Validate required values after resolution.
3. Bind only attributes declared by that transport or provider. Accept shared
   fields such as `content`, `to`, `from` and `subject` where supported. Wider
   fields apply to the selected branches that understand them. Reject fields
   with no applicable binding, unknown message headers, invalid types, and
   conflicting definitions. Ignore metadata in a known branch removed by a
   selector. Keep provider-specific attributes out of other SDK requests.
4. Derive a case-insensitive header lookup table from the catalog, including
   common, transport and instance prefixes and explicit field aliases. Reject
   ambiguous rendered names on startup, including collisions from hyphenated
   names. Never guess by splitting at a hyphen. Use comma lists for selectors
   and simple recipients. Use JSON arrays in the body for complex values.
   Reserve `x-chth-attachments-id` as a mail-level alias for `attachmentsId`.
   Reject conflicting aliases. Capture only allowed metadata and correlation
   at ingress. Do not forward arbitrary inbound headers.
5. Preserve explicit list order. Use lexical key order for maps and preserve
   each provider's prepared unit order. Report results in plan order even
   when calls complete out of order.

## Spring registration and execution

Use the ordered bean discovery pattern in IAM's `RealmsConfiguration`.
Support third-party Spring Boot auto-configuration outside the application's
component scan. Build the immutable catalog once per startup. Separate the
transport name, provider type, configured instance and physical adapter.
The same type may back several independently configured instances.

* `MessageTransport<T>` supplies `name()`, `attributes()` and
  `resolve(MessageContext)`. It normalizes and validates the transport view.
* `MessageProviderFactory<T>` supplies `type()`, `transport()` and
  `create(ProviderConfiguration)`. Bind its typed extension fields separately.
  Require explicit type information for compatibility checks at registration.
* `MessageProvider<T>.prepare(T, ProviderContext)` validates provider inputs
  and returns one or more independent immutable deliveries. Each exposes
  `target()` and `execute()`. No plugin receives a Camel exchange. No remote
  calls, token acquisition, persistence or sends occur during preparation.

Allow a conventional instance named for its type when explicitly configured
without an alias. Loading a jar alone never enables delivery. Fail startup on
duplicate registrations, missing transports for installed factories, incompatible
types, invalid configured instances and broken defaults. Validate logical SDK
names without probing remote systems. With no messaging configuration,
`deployment-all` can boot with no enabled outbound targets. A deployment
assembles the gateway library and chosen provider dependencies in its Spring
application. Keep plugin dependencies out of the gateway artifact.

The resolver and planner collect field errors with paths before any execution.
Reject an empty plan or a plan over the configured limit. Propose 100 units per
request and eight concurrent calls per gateway replica, with bounded admission
and finite SDK timeouts. Keep request identity and correlation explicit across
workers. Do not depend on thread-local inheritance. Dispatch each unit once.
One runtime failure leaves other units eligible. No rollback or automatic
replay. The remote adapter resolves external state such as a cached attachment
during execution. Preflight guarantees structural validity, never availability.

Return HTTP 400 for invalid input with no deliveries, 401/403 for authentication
or permission failures, and 503 for refused admission before dispatch. A
completed attempt returns 200 and the same report for one or many units.
Carry equivalent status and errors through the SDK. For example, a send with
one mail and one SMS unit might return

```json
{
  "successful": false,
  "deliveries": [
    {"unit":1,"transport":"mail","provider":"primary","status":"accepted"},
    {"unit":2,"transport":"sms","provider":"australia","status":"unknown","error":"Timed out awaiting response"}
  ]
}
```

Only all accepted gives `successful: true`. Acceptance means backend acceptance
or a committed inbox insert. Use `failed` for definite rejection or a known
failure before submission, `unknown` for indeterminate effects such as a lost
reply. Include a unit ordinal for correlation, a safe target where useful
and a provider reference when available. Use an explicit reply header allowlist
at each boundary, including the direct SDK path. Never expose Bcc, tokens, raw
exceptions or vendor bodies. A lost response to the entire call also leaves
the caller uncertain. Resubmitting can duplicate deliveries.

## Adapter contracts

Use canonical JSON and the platform's correlation, request/reply, error and
cluster peer conventions. Support direct standalone consumers, temporary and
exclusive JMS replies and the authenticated cluster HTTP exchange. Keep public
REST operations separate from the peer relay. Use dedicated destinations per
service and per named adapter, validate collisions including `bus-http`, and
allow independent server and SDK address overrides. Protect broker destinations
and cluster boundaries as described in [Operating bus-http](../../bus-http.md).
Names alone provide no tenant isolation. Partition deployments and credentials
when callers have different rights.

### Mail

```yaml
chthonios.adapter.mail.adapters:
  corporate:
    host: smtp.example.org
    port: 587
    starttls: true
    username: ${SMTP_USERNAME}
    password: ${SMTP_PASSWORD}
    from: notifications@example.org
  internal:
    host: relay.internal
    port: 25
    from: system@example.org
```

One Spring builder installs a send route per declared adapter. Follow
`HttpAdapters` for client lookup by convention and explicit overrides under
`chthonios.adapter.mail.clients`. Use a distinct `MAIL.` destination segment.
Support `MailAdapters.get(name).send(body, headers)` and the equivalent
`send(name, body, headers)` convenience overload for text and structured mail.
Apply the same mail validation and header precedence to direct calls. The
gateway sends a resolved mail object with correlation, without inherited
request credentials. Endpoints, SMTP credentials, timeouts and TLS settings
belong to deployment. Require negotiated TLS when STARTTLS is configured.
Forbid injection of arbitrary SMTP and MIME headers.

Mail supports `to`, `cc`, `bcc`, `from`, `replyTo`, `subject`, text or HTML
content and one `attachmentsId` naming a group of files. Use plain text by
default. Caller-supplied sender overrides the configured default. Leave sender
permissions to the relay. Validate addresses and reject line breaks in header
fields. Prepare one native message per provider with its complete recipient
envelope. Preserve visible To and Cc, omit Bcc from the transmitted headers.
A partial SMTP submission must never be reported as wholly accepted. Use an
indeterminate outcome if the accepted subset cannot be reported safely.

Keep the existing attachment upload, list and removal APIs. Make
`AttachmentsProcessor` reads non-destructive and update its documentation.
Handle a missing cache result explicitly in `Attachments.get`. A supplied
reference must resolve to a nonempty group of valid files before SMTP.
The ID refers to the files present at lookup time. Each file has independent
expiry and removal. Send all remaining files if some have gone. The existing
upload API has no manifest of the original set. Missing, empty, corrupt or
oversized groups fail that send. Use `MimeUtils`
and the original safe filenames. Apply finite attachment count and size limits.
Reading or sending never clears the group. TTL, existing idle expiry and
explicit removal govern lifetime. Treat IDs as sensitive, use unguessable
values and restrict access to the attachment and cache services. No arbitrary
URL fetching or local file paths.

### HTTP authentication

Extend startup binding in `bus-http` with a Spring-discovered backend
authentication strategy factory keyed by type. Build one strategy instance
per configured adapter. Existing static headers and exact-path overrides
continue unchanged when authentication is absent. Apply authentication only
to the final validated backend request, after path and header resolution.
Reject conflicting configured Authorization headers including overrides.
A client can never select a strategy or provide credentials through the SDK.

```yaml
chthonios.adapter.http.adapters.telstra:
  base-url: https://products.api.telstra.com
  base-path: /messaging/v3
  authentication:
    type: oauth2-client-credentials
    token-url: ${TELSTRA_TOKEN_URL}
    client-id: ${TELSTRA_CLIENT_ID}
    client-secret: ${TELSTRA_CLIENT_SECRET}
    scope: ${TELSTRA_SCOPE}
    client-authentication: client-secret-post
```

Use a dedicated bounded HTTPS token call with form encoding and no redirects,
cookies, automatic retries or recursive authentication. Require HTTPS for
the protected backend. Support credentials in the form for Telstra and HTTP
Basic as a configuration option. The token endpoint is deployment-owned and
independent of the backend origin. Keep secrets, form data and bearer values
out of Camel exchanges, SDK payloads, configuration diagnostics and logs.

Borrow the local concurrency model of `core-api`'s `ServiceToken`. Acquire
on demand, share a single in-flight acquisition per instance, use monotonic
elapsed time and renew shortly before the issued expiry. Require a nonblank
bearer token and positive finite `expires_in` in seconds, accepting a JSON
integer or decimal digit string as seen in [Telstra's SDK](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#OAuth).
Propose a safety margin of 10% capped at 60 seconds. Bound acquisition and
wait time inside the request budget. A failed acquisition fails that call
without sending to the backend. Share the failure with current waiters.
A 401 evicts only the token actually used if still current. Return the
original response. Never replay the request. The next call can acquire a new
token. Apply these rules to single and batch requests. No distributed cache
or changes to IAM login and service grants are required for this strategy.

### Initial HTTP providers

* **IM / Slack** prepares one `chat.postMessage` operation per channel. Map
  content to text and accept provider fields such as blocks and thread
  timestamp. Use a configured Slack HTTP adapter with its static bearer.
  Inspect both HTTP outcome and Slack's `ok` field. A 200 with `ok:false`
  fails delivery. Keep a safe message reference on success.
* **SMS / Telstra** prepares an outbound Messaging v3 `POST /messages`
  through the configured adapter. Map recipients, sender, content and tags
  to typed JSON fields `to`, `from`, `messageContent` and `tags`. Use a
  deployment sender default when omitted. Retain native multi-recipient
  submission where one response covers the group. Represent partial or
  ambiguous acceptance honestly. Validate the supported outbound schema
  against [Telstra's published API examples](https://github.com/telstra/MessagingAPI-SDK-Java)
  and contract fixtures. Keep protocol version settings in the adapter.
  No separate Telstra bus module or client-visible token operation.

Both providers translate application outcomes. The generic HTTP adapter still
returns HTTP results without interpreting vendor business errors. Preserve
escaping through typed serialization. A malformed success reply that leaves
acceptance uncertain yields `unknown`.

## Independent inbox service

`api-inbox` exposes a domain service, request/reply SDK, REST endpoints and
a per-inbox SSE stream. The `inbox` transport has a native `chthonios`
provider using the Inbox SDK. Prepare one delivery per inbox target. A
successful transaction returns the message ID. The gateway has no role in
subsequent reads, acknowledgment, dismissal, retention or streaming.

### Identity and access

Craig chose the pair `(realm, subject)` as the personal inbox key. An
authorized sender can deliver before the recipient's first sign-in. On first
delivery, create the inbox if needed, without an IAM account lookup. Use
the configured realm and the exact canonical subject spelling that IAM
issues. Resolve `me` only from checked `AuthenticationDetails`.

**Account lifecycle constraint.** Deleting or recreating an IAM account does
not change this key. A new holder of the same username in the same realm
could read the previous holder's retained notifications. Operators must stop
delivery to retired accounts and prevent reassignment until the old inbox
content, interactions and replay history have expired. IAM's own credential
expiry requirements also apply. No new IAM identifier or provisioning API
is required.

Provision named inboxes explicitly with a realm, name, retention and grants.
Propose deployment properties for named inboxes and grants in this release.
Persist by stable realm and name. Removing configuration stops access without
silently deleting history. Keep named and personal keys disjoint. Use bare
names such as `operations` for named targets and `user:<subject>` for personal
targets within the provider's configured realm. Give each realm its own
provider configuration and service identity. Clients cannot override realm
or credentials in the message.

Use the server's `ServiceChains` and `TokenChecker` pattern for the HTTP and
bus entry points. Explicitly require an authenticated identity and matching
service audience and scope on every operation. Keep each new service’s token
checker and trusted realms in a service-specific wrapper. Existing IAC beans
inject these types without qualifiers in the combined Spring context. Use
separate path matchers and verify that each service handles its own requests.
A peer passphrase admits a cluster hop only. Discard caller-manufactured
identity headers. The following policy applies across entry points.

* `message:send` authorizes use of the configured gateway destinations. Deploy
  separate gateway catalogs where authorities differ. An authenticated
  sender can invoke any enabled instance in that catalog.
* Resolve the inbox provider’s `client` to deployment-owned IAM credentials
  in the gateway. Acquire its service token only at execution. Use a
  deployment-owned service grant for inbox delivery with `inbox:deliver`
  and explicit permitted targets, including a configurable personal recipient
  domain within that realm. Check the ACL in the inbox service for every
  delivery. Never forward a message audience token as an inbox credential.
  Display the authenticated delivering service as the verified source. Treat
  any author label in notification data as content. Correlate the original
  caller in gateway audit records without delegating their identity.
* Require `inbox:read` plus ownership or a named reader grant to list, fetch,
  subscribe and change one's own seen or dismissed state. Require
  `inbox:ack` plus ownership or a named acknowledger grant and read access
  for shared acknowledgment. Operators manage grants and retention through
  configuration. No public grant-editing endpoint.
* Document service-specific audience, scope, token and realm setup. Test
  obtaining suitable tokens from this repository's IAM, including a personal
  credential for streaming and a machine credential for delivery. For the
  first test use a development account with an explicit realm grant where
  directory sign-in is enabled. For the second use a registered confidential
  client. Request a single service audience with `resource` and the required
  `scope` using
  [IAM client credentials](../../iam-realms.md#grants-and-scopes). Never
  enable password exchange to install a service. A site with that exchange
  disabled needs another approved way to issue personal bearer credentials.
  Use an authorized bearer request with a streaming HTTP client. Keep secrets out
  of URLs. Existing interactive IAC scopes confer no inbox access. No changes
  to the browser and CLI login experience are part of this release.

### Data and operations

Use service-owned relational storage with Flyway migrations for H2 standalone
and PostgreSQL shared deployments, following the existing service conventions.
A named or personal inbox owns a retention policy and ordered change history.

| Record | Meaning |
| --- | --- |
| Inbox | Stable identity, ownership, sequence and retention metadata |
| InboxMessage | Immutable content, optional subject and structured notification data, source, creation and expiry times |
| MessageInteraction | Message and principal, first seen time and current dismissed time |
| MessageAcknowledgement | One shared acknowledgment per message with actor and time |
| InboxEvent | Durable per-inbox sequence, change, visibility and replay data |

Use `/inbox/me` and `/inbox/inboxes/{name}` as user-facing roots. Provide
paged `GET /messages`, `GET /messages/{id}`, and POST actions under the ID for
`seen`, `dismiss`, `restore` and `acknowledge`. Use a separate SDK and
authenticated `POST /inbox/deliver` operation with an explicit target for new
notifications. Return 404 for inaccessible message IDs without disclosing
cross-inbox existence. Scope every lookup by realm and inbox.

List newest first, hiding dismissed messages by default. A dismissed item
remains individually retrievable until expiry. Restoring clears the dismissal.
Seen and dismissed state is private to each principal across sessions.
Subscribing and fetching have no side effects. The first authorized
acknowledgment wins atomically. Subsequent acknowledgments return the existing
actor and time. Acknowledgment leaves the message visible. Emit changes only
for effective transitions. Expiry removes content, interactions and
acknowledgments from access immediately, with bounded cleanup of stored data.

### Push and reconnection

Use Spring MVC SSE at `GET /stream` under either root. An initial
`?snapshot=true` streams the caller's current visible messages in chunks,
followed by a snapshot completion event carrying a cursor. Clients replace
local state only on completion. A live-only connection starts at the current
boundary. `Last-Event-ID` resumes strictly after the supplied cursor and takes
precedence over the initial snapshot flag. Discard incomplete snapshots on
disconnect and start over. Return a reset-required response (proposed HTTP 410) before
streaming when history is unavailable. Clients then request a fresh snapshot.

Serialize writes within an inbox using a transactional sequence protected by
its inbox row. Update state and append the event in the same transaction.
Read the snapshot and its high-water mark from one consistent database view.
Page the durable log forward from that mark, including events committed during
snapshot transmission. Use shared database polling for correctness across
replicas. Local wakeups are optional.

Bound snapshot memory by page. Stream all pages of the consistent read,
including when recovering from an expired cursor. A page limit never caps
the total visible history. Use a bounded producer queue and write timeout.
Cancel the database read promptly on disconnect or sustained backpressure.
Skip expired content, check access per page and close the read before live
tailing. If pruning overtakes a snapshot, signal reset and omit the completion
event.

Events cover receipt, acknowledgment, seen, dismissal, restoration and expiry.
Expose personal events only to that principal. For hidden messages suppress
content and send current state on restoration. Filter replay using current
access. Never return expired content. Emit an expiry tombstone for removal.
Maintain a replay floor when pruning, including when removing events that
contain expired content. Invalidate cursors crossing a gap. Retain a bounded
change history independently of active subscriptions.

Use opaque, tamper-resistant cursors bound to the realm, inbox, principal
and sequence, valid across replicas. Advance past private events without
exposing their contents. Recheck authorization on reconnect and end streams
at credential expiry or access loss. Bound subscriber buffers, heartbeat
idle connections and disconnect slow consumers. Clients resume and deduplicate
by event ID. This is at-least-once delivery within retained history.

## Verification and builder discretion

* Exercise both input forms and every precedence level, replacement, ambiguous
  headers, empty and unknown selections, unsupported attributes, cross-provider
  isolation and deterministic ordering. A late preparation error must leave
  all delivery counters at zero. Prove mixed outcomes, deadlines and bounded
  parallel execution with fakes.
* Start Spring contexts with no plugins, individual provider dependencies,
  third-party discovery and several instances of one type. Fail invalid
  catalogs before traffic. Verify independent packaging and the full bundle.
* Capture actual MIME at a local SMTP test server, including envelope versus
  headers, sender overrides, text, HTML and byte-for-byte attachment fan-out.
  Check missing and expired references, explicit removal and cache retention.
* Use local HTTP fixtures for Slack and Telstra. Exercise form encoding,
  secret redaction, concurrent acquisition, expiry and stale 401 races,
  separate adapter caches and no replay. Preserve existing static HTTP tests.
* Deliver before first sign-in and verify that the matching principal can
  read the notification while the same subject in another realm cannot.
  Test concurrent acknowledgment, private changes across sessions, retention,
  interrupted and multi-page snapshots after cursor expiry, replay across
  replicas, slow readers and revoked access. Exercise real service tokens.
* End to end, deliver one text request through multiple transports and named
  instances. Observe the inbox event and one stable report. Repeat with
  separate processes and the supported messaging profiles. No live vendor
  credentials or external sends in automated tests.

The builder chooses package layout, concrete Java signatures preserving these
contracts, executor and persistence details, migration numbering, bounded
operational defaults and test libraries. Document limits, settings, plugin
registration, sample requests, auth setup and failure handling. Keep telemetry
to correlation, configured logical names, duration and outcome. Exclude bodies,
recipients, attachment IDs, credentials and other sensitive values.
