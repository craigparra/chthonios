# Inbox

`api-inbox` keeps personal and shared inboxes that people read over HTTP or as a stream.

- [What it stores](#what-it-stores)
- [Identity and grants](#identity-and-grants)
- [Send to the inbox from the gateway](#send-to-the-inbox-from-the-gateway)
- [HTTP operations](#http-operations)
- [Streaming and recovery](#streaming-and-recovery)
- [Storage, retention and transport](#storage-retention-and-transport)
- [Deployment examples](#deployment-examples)

## What it stores

`api-inbox` stores notifications, private interactions, shared acknowledgments and a replay log. The service runs
independently of the message gateway. A delivery receipt confirms a committed insert. It says nothing about whether a
user has seen the message.

## Identity and grants

Set `chthonios.service.iam.base-url` to the trusted issuer base, including `/iam` (local default
`http://localhost:8080/iam`). Use TLS outside loopback. The checked bearer supplies the realm and exact,
case-sensitive subject. Request a **single** service audience with `resource` and the required space-separated `scope`
at the realm's `/oauth2/token` endpoint. See [IAM grants and scopes](../iam/users-and-grants.md#grants-and-scopes).

* Register a dedicated confidential client per sending realm with the inbox audience and `inbox:deliver`. Use `grant_type=client_credentials` with its own credentials. Grant its subject `client:<id>` access to specific targets. The service records that subject as the source. Treat any author field in notification data as unverified content.
* Give readers an explicit inbox audience grant with `inbox:read`. Add `inbox:ack` for acknowledgment. Existing IAC grants confer no inbox access. For a private development realm already allowing directory sign-in, a development account with this grant can request a personal token using the existing password exchange. Never enable password exchange to install the service. Otherwise use an approved personal bearer issuance flow.
* JWTs use IAM issuer keys. For personal access token (PAT) introspection, set both `client.id` and `client.secret` under `chthonios.service.inbox` to a separate confidential client registered in the trusted realms. Without this pair PATs are refused. A PAT check can use cached success for up to one minute, subject to credential and evidence expiry. JWTs retain their signed grants until expiry. Bound lifetimes accordingly.

Example deployment settings follow. Supply the cursor secret from the deployment's secret store.

```yaml
chthonios.service.inbox:
  realms: [default]
  audience: https://service-inbox-v1.dev.chthonios.org
  named:
    - realm: default
      name: operations
      owners: [Alice]
      readers: [bob, carol]
      acknowledgers: [bob]
      senders: ["client:inbox-sender"]
  personal:
    - realm: default
      senders: ["client:inbox-sender"]
      subjects: [Alice, bob]
  retention:
    messages: 7d
    replay: 1d
    interval: PT1M
    named:
      - realm: default
        name: operations
        messages: 14d
  stream:
    cursor-key: ${INBOX_CURSOR_KEY}
```

`realms` and `audience` above show the defaults. Grant lists default to empty. Deploy identical settings on every
replica and restart them all to apply grant changes. Removing a named inbox hides its history. Restoring the same
realm, name and grants can expose retained history again.

| Operation | Scope | Required access in that realm |
| --- | --- | --- |
| Deliver | `inbox:deliver` | Listed client sender for that named inbox or personal recipient domain |
| List, get, subscribe, see, dismiss or restore | `inbox:read` | Personal owner, named owner or named reader |
| Acknowledge | `inbox:read inbox:ack` | Personal owner, named owner or named reader also listed as acknowledger |

Named inboxes have unique realm and name pairs. Names match `[A-Za-z0-9_-][A-Za-z0-9_.-]*`. Personal inboxes have
separate keys even if the text matches. In a personal grant specify exact IAM usernames in `subjects`, or replace that
field with `all-subjects: true` to allow delivery to every user in the realm. A username must be nonblank, with no
colon, control character or surrounding whitespace. Use the canonical spelling IAM issues. Delivery can precede first
sign-in and performs no account lookup.

**Do not reassign usernames while retained state survives.** Deleting an IAM account leaves its realm and subject key intact. Stop delivery to retired accounts. Before reuse, ensure old credentials have expired and cleanup has removed content, interactions, acknowledgments and replay history, including subsequent expiry events. Otherwise a new holder may read the previous holder's data.

## Send to the inbox from the gateway

Add `spi-message-provider-inbox` to the gateway. It brings `spi-message-transport-inbox`
and the core SDK. Run the inbox service locally or on a
peer. Configure IAM and inbox SDK routes for that deployment.

1. Register a dedicated confidential client in the sending realm. Append
   the following entry to `chthonios.service.iam.realms.default.clients`
   for this example. Supply an IAM-supported hash of the secret on IAM.

   ```yaml
   - id: inbox-sender
     secret: "${INBOX_SENDER_HASH}"
     audiences: [https://service-inbox-v1.dev.chthonios.org]
     scopes: ["inbox:deliver"]
   ```

2. On the inbox service, explicitly grant `client:inbox-sender` permission
   to send to the named inbox and personal subjects in that realm.
   The [inbox example](#identity-and-grants) grants both
   destinations below. Neither client registration nor gateway configuration
   creates any inbox grants.
3. On the gateway, supply the client secret from protected deployment
   settings. Use a separate provider and credential for each realm.
   Each provider must match exactly one `inbox-clients` entry by
   `realm` and client `id`. Missing, blank and unresolved secrets fail
   startup. Keep sender credentials separate from PAT introspection credentials.

```yaml
chthonios.service.message:
  default-transports: [inbox]
  inbox-clients:
    - realm: default
      id: inbox-sender
      secret: "${INBOX_SENDER_SECRET}"
  transports:
    inbox:
      default-providers: [native]
      providers:
        native: { type: chthonios, realm: default, client: inbox-sender }
```

Send this JSON to `POST /message/send`. For a text request, use
`x-chth-message-inbox-to: user:Alice,operations` with the same defaults.

```json
{
  "content": "Release 42 is live",
  "subject": "Deployment",
  "transports": {
    "inbox": {"to": ["user:Alice", "operations"], "data": {"release": 42}}
  }
}
```

* Use exact case. A bare name, even `me`, addresses a named inbox.
  `user:Alice` addresses Alice's personal inbox. Each provider prepares
  one delivery per distinct target in first occurrence order. `Alice` and
  `user:Alice` are different targets.
* Nonblank `content` is required. Optional `subject` is text and `data`
  can hold structured JSON. The canonical notification must fit **64 KiB**
  of UTF-8 including JSON punctuation and escaping. Oversize messages fail
  preflight. Inbox has no attachment, author, realm or credential fields.
  An author label inside `data` is unverified content.
* At execution each unit requests `client_credentials` with `inbox:deliver`
  and the single resource `chthonios.service.inbox.audience`. Its default
  is `https://service-inbox-v1.dev.chthonios.org`. Match the audience on IAM,
  the gateway and the inbox. Budget for both SDK calls in the unit timeout.
  The inbox sees the authenticated client as the source. Only the gateway
  audit links correlation to the original sender.
* A committed insert returns the message UUID as the delivery reference.
  Grant failures and explicit 4xx refusals give `failed`. A lost reply,
  malformed receipt or server error leaves the unit `unknown`. The
  gateway never retries it.

## HTTP operations

Send `Authorization: Bearer <token>` with each request. Keep credentials out of URLs, logs and shell history. Do not
supply identity or realm headers. A missing or expired credential gives 401. Insufficient access gives 403.

`POST /inbox/deliver` accepts `application/json` and returns a receipt with a UUID `id`. Use a bare named target
(including `me` for a named inbox literally called me) or `user:<subject>` for personal delivery.

```json
{"target":"operations","message":{"content":"Build complete","subject":"Build","data":{"build":42}}}
```

Only nonblank `content` is required within `message`. Neither `content` nor `subject` may contain U+0000. The
canonical notification JSON has a **64 KiB** UTF-8 limit including subject, data, punctuation and escaping. The
separate raw request envelope cap is 8 MiB. An oversized notification is rejected with 400 before insertion.
Attachments are unsupported.

Use either `/inbox/me` for self or `/inbox/inboxes/{name}` as the root for these paths.

| Method and path | Result |
| --- | --- |
| `GET /messages?limit=50` | Newest visible messages first, excluding dismissed items. Use a limit of 1–500. Pages also have a **4 MiB** budget. Pass the positive `nextBefore` value as `before` until it is null, even for short pages. |
| `GET /messages/{id}` | Current view including the caller's own dismissal. Missing, expired and foreign IDs return 404 in an authorized inbox. |
| `POST /messages/{id}/seen`, `/dismiss` or `/restore` | Private changes across that principal's sessions. Restore clears dismissal. |
| `POST /messages/{id}/acknowledge` | First acknowledgment wins. Later attempts return the original actor and time. The item stays visible. |
| `GET /stream` | Server-sent events for this principal and inbox. Reading and subscribing never mark an item seen. |

Actions require no body and return the current view. Only effective changes produce events.

## Streaming and recovery

Use a streaming HTTP client that supports bearer headers. For example, with a protected environment and curl reading
the header from standard input, start a fresh snapshot as follows.

```sh
printf 'Authorization: Bearer %s\n' "$INBOX_TOKEN" |
  curl --no-buffer --fail --header @- --header 'Accept: text/event-stream' \
    "$BASE/inbox/me/stream?snapshot=true"
```

* Stage the `snapshot.item` views separately. They have no event ID. Replace local state only on `snapshot.complete` and save its SSE `id`. The consistent snapshot may span many pages. Discard an interrupted snapshot and request it again from the start.
* With no cursor and no snapshot flag the stream starts at the current boundary. An initial comment opens the response. Idle comments keep the connection active. Comments never advance the cursor.
* Resume by sending `Last-Event-ID` with the last successfully applied ID on the same authenticated route. It takes precedence over `snapshot=true`. Delivery resumes strictly after that position, including changes made during the snapshot. Expect at-least-once delivery within retained history. Deduplicate by event ID and persist the cursor together with application of each event.
* Live events have a stable SSE ID, an event name and JSON with `id`, `type`, `messageId` and, when visible, the current `view`. Apply `message.received`, `message.seen`, `message.acknowledged` and `message.restored` as current state. Remove by message ID on `message.dismissed` or `message.expired`. These carry no view content. Other viewers' private events stay hidden.
* Cursors are opaque and bound to the realm, inbox and exact viewer. They confer no access. A malformed, mismatched or invalidated signature gives 400. A cursor crossing a pruned gap gives **410** before streaming. A gap discovered in the open stream produces `reset` and closes it. Discard the cursor and any partial snapshot and request a fresh snapshot. Reauthenticate on expiry or lost access before reconnecting.

## Storage, retention and transport

Configure `spring.datasource.inbox.jdbc-url`, `username` and `password` for the inbox database. Standalone H2 defaults
to `jdbc:h2:file:${chthonios.home}/data/inbox/inbox;DB_CLOSE_ON_EXIT=FALSE` with user `sa` and empty password. Use
shared PostgreSQL for replicas. Flyway maintains `inbox_schema_history`. Replicas poll the same committed log, so
reconnects can use another listener. Keep replica clocks synchronized.

All remaining properties in this table are relative to `chthonios.service.inbox`.

| Property | Default and operation |
| --- | --- |
| `retention.messages`, `retention.replay` | 7 days of messages, 1 day of replay. Positive durations. Optional `retention.named[i]` overrides either or both by exact `realm` and `name`. Delivery fixes expiry. Cleanup uses the current replay policy. |
| `retention.interval` | `PT1M`. Each pass removes up to 100 expired messages and prunes up to 100 obsolete events. Expired content is inaccessible even before cleanup. Pruning advances the replay floor independently of readers. |
| `stream.cursor-key` | Standard Base64 encoding of at least 32 random bytes shared by every replica. Missing, malformed or short keys disable streaming with 503. Rotation invalidates existing IDs. |
| `stream.snapshot-page-size` | 100 rows, range 1–500, subject to the same 4 MiB page budget. |
| `stream.buffer-size` | 256 queued events per subscriber. |
| `stream.heartbeat-ms` | 15000. Keep intermediary idle timeouts longer and disable proxy response buffering. |
| `stream.query-timeout-seconds` | 5. Positive deadline per inbox stream statement, including initial cursor checks, snapshot and live polling. A blocked query is cancelled when its subscriber disconnects. Keep driver network timeouts finite as well. |
| `stream.write-timeout-ms` | 30000. A stalled write or persistently full queue ends the subscription and releases the reader. Use positive values for buffer and timeouts. |
| `queue.uri`, `queue.uri.sdk` | Consumer and SDK producer. Standalone and in-memory use direct routes. AMQ uses JMS with temporary replies. Both use `PRIVILEGED.QUEUE.SERVICE.INBOX.REQ.V1`. The exclusive reply profile uses `PRIVILEGED.QUEUE.SERVICE.INBOX.REP.V1.<suffix>` with a unique `chthonios.service.replyto.suffix` per instance. |
| `http.url` | HTTP profile defaults to `chthonios.service.http.url` plus `/inbox`. Protect `/inbox/exchange/inbox` as a cluster-only hop with `chthonios.cluster.passphrase`. The hop still needs the caller's IAM token. |
| `reply-timeout-ms` | 30000 for HTTP and JMS. A lost reply leaves delivery uncertain. Do not automatically retry. |

The core `Inbox.deliver` and `Inbox.call` SDK methods accept a raw `x-chth-iam-token` or Bearer authorization and an
optional `x-chth-correlation-id`. Use `me` or `named:<name>` for read and action targets. Check `x-chth-inbox-status`
on the reply. A refusal has a null SDK body. Streaming uses the public HTTP routes.

## Deployment examples

The standalone `deployment-all` bundle runs the inbox in the same JVM
as IAM and the gateway. It opens a separate H2 file under
`${chthonios.home}/data/inbox`. The bundle's `in-memory` profile uses
a disposable database. No inbox permissions or outbound targets are
enabled by default.

For `compose` and `ide-to-compose`, run `db-schemas` before starting the bundle. It creates the `inbox` database and its
`inbox_blue` role, along with those of the other services. Set `SPRING_DATASOURCE_INBOX_PASSWORD` if the role's password
is not the development one.

Compose uses `jdbc:postgresql://postgres:5432/inbox`.
The desktop profile uses `jdbc:postgresql://127.0.0.1:5432/inbox`.
Both use `inbox_blue`. Override all three datasource properties when using
another database. The login needs permission to run inbox migrations.

For a separate process build `mvn -pl api-inbox -am package` and launch
the resulting `api-inbox-…-exec.jar` with an external settings file.
Combine the identity and grant settings above with, for example, these
settings for exclusive JMS replies.

```properties
spring.profiles.active=amq-exclusive-reply-to
spring.artemis.broker-url=${BROKER_URL}
spring.artemis.user=${BROKER_USER}
spring.artemis.password=${BROKER_PASSWORD}
spring.datasource.inbox.jdbc-url=${INBOX_JDBC_URL}
spring.datasource.inbox.username=${INBOX_USER}
spring.datasource.inbox.password=${INBOX_PASSWORD}
chthonios.service.replyto.suffix=inbox.1
chthonios.service.iam.base-url=https://identity.example.org/iam
```

Choose a unique suffix per instance. See [separate processes](deploy.md#run-separate-processes)
for the matching gateway configuration. To give the example account a reader
token, append this grant to `chthonios.service.iam.realms.default.grants`,
preserving existing grants. The account must already exist on IAM to sign in.

```yaml
- user: Alice
  audience: https://service-inbox-v1.dev.chthonios.org
  scopes: ["inbox:read"]
```
