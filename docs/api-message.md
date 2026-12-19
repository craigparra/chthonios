# Sending through the message gateway

`POST /message/send` prepares every selected delivery before calling any
provider. A send waits for an ordered report. The gateway has no durable job
store, rollback, fallback or automatic retry. **A lost reply can mean the
message was sent.** Investigate before resubmitting.

## Install and select providers

Build with Java 25 and Maven. Include `api-message` and the desired provider
libraries in the Spring Boot application. For mail, include
`spi-message-provider-smtp`, which brings `spi-message-transport-mail`, and configure
the [named mail adapters](bus-mail.md) locally or in another process. An
installed plugin stays inactive until the deployment names a provider
instance. An empty catalog can start and rejects sends.

For example, given mail adapters named `corporate` and `internal`, the
following catalog sends through `primary` by default. A caller can select
either or both instances.

```yaml
chthonios.service.message:
  default-transports: [mail]
  transports:
    mail:
      default-providers: [primary]
      providers:
        primary: { type: smtp, adapter: corporate }
        secondary: { type: smtp, adapter: internal }
```

Keep backend endpoints and credentials on the adapter. To add a plugin,
depend on `spi-message` and publish Spring beans for `MessageTransport<T>`
and `MessageProviderFactory<T>` through an auto-configuration listed in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
Factories declare their transport, provider type, typed extensions and
supported attribute class. When `type` is omitted it defaults to the
instance name. Type and instance names follow `[a-z][a-z0-9-]{0,62}`.
Restart to change the catalog. Duplicate registrations, incompatible types,
ambiguous headers and unresolved defaults fail startup.

Keep transport resolution and provider preparation free of external effects.
Use `IllegalArgumentException` for invalid caller fields. Each prepared
`Delivery.execute()` should make one bounded attempt. Pass correlation
explicitly and return only public logical labels and safe references.
Never put actual recipients or credentials in those fields, even if they
meet the identifier syntax.

### Slack in two workspaces

Add `spi-message-provider-slack` alongside `api-message`. It brings
`spi-message-transport-im` and the HTTP SDK. Run [bus-http](bus-http.md) locally
or on a peer. The `deployment-all` bundle includes all three modules.
Give each workspace its own named adapter and keep the bearer tokens in
protected settings on the adapter host.

```yaml
chthonios.adapter.http.adapters:
  slack-engineering:
    base-url: https://slack.com
    base-path: /api
    headers:
      Authorization: "Bearer ${SLACK_ENGINEERING_TOKEN}"
  slack-corporate:
    base-url: https://slack.com
    base-path: /api
    headers:
      Authorization: "Bearer ${SLACK_CORPORATE_TOKEN}"

chthonios.service.message:
  default-transports: [im]
  transports:
    im:
      default-providers: [engineering]
      providers:
        engineering: { type: slack, adapter: slack-engineering }
        corporate: { type: slack, adapter: slack-corporate }
```

Send this JSON to `POST /message/send` to select both workspaces. Engineering
replies in a thread in the inherited channel. Corporate replaces the channel
list and receives plain text in two channels. Use a nonempty `to` array of channel strings
and nonblank `content`. Supply optional `blocks` as an array of Slack block
objects and `threadTs` as a string. Scope these fields to the provider
when they apply to only one workspace.

```json
{
  "content": "Release 42 is live",
  "transports": {
    "im": {
      "to": ["C01234"],
      "providers": {
        "engineering": {
          "threadTs": "1700000000.000001",
          "blocks": [{"type": "section", "text": {"type": "plain_text", "text": "Release 42 is live"}}]
        },
        "corporate": {"to": ["C05678", "C06789"]}
      }
    }
  }
}
```

Each channel gets one `POST /api/chat.postMessage` with `channel`, `text`
and any `blocks` and `thread_ts`. Acceptance requires a successful HTTP
response and Boolean `ok: true`. A safe Slack timestamp becomes the delivery
reference. An explicit `ok: false` fails even on HTTP 200. A lost reply or
malformed success gives `unknown`. Direct HTTP SDK calls still return the
underlying HTTP result.

### Microsoft Teams

Add `spi-message-provider-teams` alongside `api-message`. It sends plain text through the Bot Framework connector to
a channel of a team that has the app, or to a person's own chat with the bot. `deployment-all` includes it, with no
instance configured.

#### Register the bot

1. In Microsoft Entra, register an application as **single tenant** and create a client secret. Its application
   (client) ID is the bot's app ID.
2. In Azure, create an **Azure Bot** resource of type *Single Tenant* with that app ID and tenant ID, and add the
   *Microsoft Teams* channel. The bot only sends, so the gateway serves no messaging endpoint.
3. On the Entra application, add these Microsoft Graph **application** permissions and grant admin consent.

   | Permission | For |
   | --- | --- |
   | [`TeamsAppInstallation.ReadWriteSelfForUser.All`](https://learn.microsoft.com/graph/api/userteamwork-post-installedapps) | Finding this app's installation for a person, installing it, and reading the chat it opens |
   | [`User.Read.All`](https://learn.microsoft.com/graph/api/user-get) | Only the [link type](api-user.md#teams-links): showing a linked account's name in a profile with `GET /users/{id}` |

   The connector needs no Graph permission.
4. Build the Teams app manifest with a `bots` entry for the app ID and the scopes `personal` and `team`, and a
   `webApplicationInfo` with a `resource` URL. **`webApplicationInfo.id` must be the bot's app ID.** If it is missing
   or differs, Graph [lists no installation](https://learn.microsoft.com/graph/api/userteamwork-list-installedapps)
   even for people who have the app, so every personal message fails with `rejected` (see [diagnosing](#the-first-message-to-a-person)).
5. Publish the app to the organisation's app catalog and allow it for the people it should reach. Graph can install
   only a published app. Take `app-catalog-id` from the catalog: it is the `id` that
   `GET /appCatalogs/teamsApps?$filter=externalId eq '<manifest ID>'` returns, not the manifest's own ID. That lookup
   needs `AppCatalog.Read.All`, which the gateway itself does not.
6. For channel messages, add the app to the team.

#### Configure the instance

Configure the [two adapters](bus-http.md#microsoft-teams), then the instance. All settings are required.

```yaml
chthonios.service.message.transports.im.providers:
  teams:
    type: teams
    adapter: teams-connector
    graph-adapter: teams-graph
    service-url: https://smba.trafficmanager.net/teams/
    bot-id: ${TEAMS_BOT_ID}
    tenant-id: ${TEAMS_TENANT_ID}
    app-catalog-id: ${TEAMS_APP_CATALOG_ID}
```

| Setting | Meaning |
| --- | --- |
| `adapter` | The connector adapter. Its `base-url` must be the origin of `service-url`. |
| `graph-adapter` | The Microsoft Graph adapter, with base path `/v1.0`. |
| `service-url` | The connector's base URL for the tenant. HTTPS. Prefer the `serviceUrl` of an activity Teams sent the bot. Without one, Microsoft's [public endpoint](https://learn.microsoft.com/microsoftteams/platform/bots/how-to/conversations/send-proactive-messages) is `https://smba.trafficmanager.net/teams/`. |
| `bot-id` | The bot's app ID. |
| `tenant-id` | The Entra tenant's GUID. A [Teams link](api-user.md#teams-links) that delivers here must name the same tenant. |
| `app-catalog-id` | The app's ID in the organisation's catalog. |

Address each message to `channel:<channel ID>`, such as `channel:19:abc@thread.tacv2`, or `user:<Entra object ID>`.
Anything else fails preflight. Each target is one delivery.

A 2xx reply with an activity ID is `accepted` and the ID becomes the reference. The reference can be absent on an
accepted delivery: api-message drops an activity ID its reference pattern refuses, for example one with a colon. A
refusal such as 401, 403 or 404 is `failed` with `rejected`. A timeout, a lost reply, a 408 or a server error is
`unknown`, and the gateway never sends again.

Callers never see `no-chat`. When Graph gives no chat for a person, the provider posts nothing and reports `failed`
with a provider code that api-message replaces with `rejected`, the same as a refusal by the connector. To tell them
apart, read the log (below).

#### The first message to a person

The first message to a person looks for the app's installation, installs the app if it is absent, looks again and
reads the chat. The chat is then remembered for 24 hours on that replica.

* **The first delivery right after an install can fail with `rejected` and work the next time**, when Graph does not
  list the new installation yet. The provider does not wait for it.
* Deliveries to one person at the same time share one lookup. One that waits for another's lookup gives up after 20
  seconds and fails without posting, which callers also see as `rejected`.
* **Keep the Graph adapter's timeouts at the [example](bus-http.md#microsoft-teams) values** (`capacity-timeout`
  `PT1S`, `response-timeout` `PT4S`). A lookup makes up to four Graph calls (list, install, list, chat). `bus-http`'s
  defaults allow 60 seconds for those alone, and the gateway's `unit-timeout-ms` (30 seconds) then ends the delivery
  as `unknown`, with no fallback to another provider. The 30 seconds cover the whole delivery: the lookup, the post,
  and when the cached chat is stale (the connector answers 404) a second lookup and post. With 5 second calls the
  lookup is at most 20 seconds, and the wait of 20 seconds matches it. With slower timeouts a waiter can give up
  while the first lookup still runs.

##### Diagnosing a setup mistake

When a lookup fails, the provider logs one `WARN` from `PersonalChats`: `Teams chat lookup failed at step <step>
(HTTP status <status>)`, where the step is `list`, `install` or `chat`, and the status is the HTTP status Graph
answered, or `no HTTP status` for a timeout or a lost reply. Deliveries that wait on that lookup log nothing. The
line never holds an object ID, a chat or installation ID, a body, a token or an exception message. A 403 at `list`
or `install` means the Graph permission or its admin consent is missing, and a `list` or `chat` failure with a 200
means the manifest's `webApplicationInfo.id` is not the bot's app ID or the app is not in the catalog. Expect one
line per failed lookup, so a Graph outage logs often.

### SMS through Telstra Messaging v3

Add `spi-message-provider-telstra` alongside `api-message`. It brings
`spi-message-transport-sms` and the HTTP SDK. Run [bus-http](bus-http.md)
locally or on a trusted peer. The `deployment-all` bundle includes these
modules. This example selects the `australia` instance by default.

```yaml
chthonios.service.message:
  default-transports: [sms]
  transports:
    sms:
      default-providers: [australia]
      providers:
        australia:
          type: telstra
          adapter: telstra
          max-recipients: 500
          defaults:
            from: "${TELSTRA_SENDER}"

chthonios.adapter.http.adapters.telstra:
  base-url: https://products.api.telstra.com
  base-path: /messaging/v3
  headers:
    Telstra-api-version: "3.1.0"
    Accept: application/json
    Accept-Charset: utf-8
    Content-Language: en-au
  authentication:
    type: oauth2-client-credentials
    token-url: https://products.api.telstra.com/v2/oauth/token
    client-id: "${TELSTRA_CLIENT_ID}"
    client-secret: "${TELSTRA_CLIENT_SECRET}"
    scope: "messages:write"
    client-authentication: client-secret-post
```

Set `TELSTRA_SENDER` on the gateway. Supply the client ID and secret
from protected configuration on the adapter host. Keep both endpoints
on HTTPS with trusted certificates and protect the gateway-to-adapter
connection. Check the version header and scope for your account. The
[adapter](bus-http.md#oauth-20-client-credentials) acquires a bearer on
demand and caches it per process and named adapter. A grant failure
prevents submission. A 401 invalidates the token without replaying the SMS.

Send JSON to `POST /message/send`. This group uses the configured sender.
Supply `from` inside `sms` or set `x-chth-message-sms-from` to override it.

```json
{
  "content": "Release \"42\"\nComplete",
  "transports": {
    "sms": {
      "to": ["0491570006", "+61491570007"],
      "tags": ["release", "operations"]
    }
  }
}
```

* Supply nonblank text and a nonempty array of destination strings.
  Use Australian mobile numbers in `04xxxxxxxx` format or international
  numbers in E.164 format with a leading `+`. Set `max-recipients` to
  **5 for trial accounts** and use registered trial numbers. Paid plans
  allow up to 500 per request. The setting accepts 1–500 and defaults to
  500. The gateway rejects an oversized group before dispatch.
* Use a provisioned virtual number in national format or an authorized
  sender name of up to 11 ASCII letters and digits on eligible plans.
  The resolved sender is required. Optional `tags` accepts up to ten
  nonblank strings. An empty array clears inherited tags.
* Each selected instance makes one `POST /messaging/v3/messages` with
  `from`, `messageContent`, optional `tags` and a scalar `to` for one
  recipient or an array for a group. See Telstra's [request model](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#SendMessagesRequest),
  [destination limits](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#SendMessagesRequestTo)
  and [response model](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#MessageSent).

A group counts as one delivery. A successful HTTP response must contain
`queued`, `sent` or `delivered` in `status`, the full `to` list in request
order, one distinct `messageId` UUID per recipient and no `errors` field.
Only a single recipient's UUID becomes a report reference. A partial,
reordered or malformed success yields `unknown`, as do timeouts and server
errors. A definite HTTP refusal such as 400 or 401 yields `failed`.
Check an uncertain outcome before resending any part of the group.

### Native inbox notifications

Add `spi-message-provider-inbox` to the gateway. It brings `spi-message-transport-inbox`
and the core SDK. Run [the inbox service](api-inbox.md) locally or on a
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
   The [inbox example](api-inbox.md#identity-and-grants) grants both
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

## Authorize senders

Each request needs a bearer token from a trusted IAM realm with the gateway
as its sole audience and the exact scope `message:send`. This grants access
to **every enabled destination** in that gateway. Separate deployments,
catalogs and credentials where permissions differ. IAC access grants no
message rights.

Set `chthonios.service.iam.base-url` to IAM's public base URL with no trailing
slash. Configure the IAM SDK transport for key retrieval and, if enabled,
introspection. Under `chthonios.service.message`, `realms` is an indexed or comma-separated
list of trusted realm names (default `default`), and `audience` defaults to
`https://service-message-v1.dev.chthonios.org`. Issuers are
`<base-url>/realms/<realm>`. JWT validation needs no gateway secret.
To accept personal access tokens, supply both `client.id` and `client.secret`
from protected settings for a dedicated confidential introspection client in
each trusted realm. Without this pair the gateway rejects PATs.

Register the machine sending messages as a separate confidential client.
Add this entry to the existing `chthonios.service.iam.realms.default.clients`
list. Preserve the other registrations when replacing a Spring list.

```yaml
- id: release-sender
  secret: "${RELEASE_SENDER_HASH}"
  audiences: [https://service-message-v1.dev.chthonios.org]
  scopes: ["message:send"]
```

Use an [IAM-supported password hash](iam-realms.md) for the registration.
For personal access, grant the same audience and scope explicitly to the
user or group and use the site's approved bearer issuance process. Leave
password exchange disabled wherever it is disabled today.

### Notifications from api-notify

[api-notify](api-notify.md) is one such caller. It signs in as its own
client, `chthonios.service.notify.clients.message` (`notify-message` in the
development profiles), with `message:send` and this gateway's audience. It
fetches the bearer in each notification's realm, so register the client in
every realm that sends notifications and list those realms in `realms`.
It always names the provider instance, from the notification channel or
from `chthonios.service.notify.default-providers.<transport>`, so this
gateway's default transports and providers never choose for it. Inbox and
IM requests carry up to 100 units each. Mail and SMS go as one request per
recipient with a single `to`, so no recipient sees another's address.
Every request for one notification carries its correlation ID. After
`failed` api-notify tries the recipient's next channel once. It never
resends after `unknown`.

## Send a request

This example uses Bash, curl and jq. Curl prompts for the sender's secret.
Keep shell tracing off. Send the bearer header through stdin and use HTTPS.

```bash
REALM=https://iam.example.org/iam/realms/default
GATEWAY=https://notify.example.org/message
TOKEN=$(curl -fsS -u release-sender "$REALM/oauth2/token" \
  -d grant_type=client_credentials \
  --data-urlencode resource=https://service-message-v1.dev.chthonios.org \
  --data-urlencode scope=message:send | jq -er .access_token) || exit 1
printf 'Authorization: Bearer %s\n' "$TOKEN" |
  curl -sS -H @- -H 'Content-Type: text/plain; charset=UTF-8' \
    -H 'x-chth-message-to: ops@example.org' \
    --data-binary 'Deployment succeeded' "$GATEWAY/send"
unset TOKEN
```

Public HTTP accepts literal UTF-8 `text/plain` and `application/json`.
A JSON string is literal text even if it looks like an object. For a
structured request, send the following object as JSON.

```json
{
  "content": "Deployment succeeded",
  "subject": "Release 42",
  "transports": {
    "mail": {
      "to": ["ops@example.org"],
      "providers": {
        "primary": {},
        "secondary": {"to": ["team@example.org"], "content": "Release 42 is live"}
      }
    }
  }
}
```

* `x-chth-message-transports: mail` and
  `x-chth-message-mail-providers: secondary,primary` replace the corresponding
  map selections while retaining matching metadata. A field override cannot
  select a destination. Omission uses configured defaults. An empty selector,
  unknown destination, duplicate name, repeated header, duplicate JSON key,
  null field or conflicting alias is invalid.
* Apply configured `defaults` at the common, transport and instance levels,
  then request fields in that same order. At each request level headers win
  over body fields. For example, `x-chth-message-mail-secondary-to` overrides
  `x-chth-message-mail-to`, which overrides `x-chth-message-to`. Each value
  replaces the whole field, including lists. Use comma lists for simple
  recipients or JSON arrays in the body. `x-chth-attachments-id` aliases
  mail's `attachmentsId`. Treat attachment IDs and Bcc as sensitive.
* Only declared fields are accepted. Shared fields apply to selected branches
  that understand them. Metadata on a known, deselected branch is ignored.
  Explicit lists keep their order. Maps use lexical key order.

### Java and the request/reply bus

Inject `org.chthonios.core.sdk.Messages`. This example uses the SDK's text
overload. Pass a `MessageRequest` instead for a structured root field map.

```java
var result = messages.send("Deployment succeeded", Map.of(
        "Authorization", "Bearer " + token,
        "x-chth-correlation-id", UUID.randomUUID().toString(),
        "x-chth-message-to", "ops@example.org"));
String status = result.getHeader("x-chth-message-status");
DeliveryReport report = result.getBody();
```

The SDK sets `x-chth-message-operation: send` and sends a single JSON
string or object. Bus and peer callers supply the raw bearer in
`x-chth-iam-token` and an opaque `x-chth-correlation-id`. Use a fresh
non-sensitive correlation ID for each call. The SDK can generate one.
Caller-provided identity headers have no authority. The gateway emits
`MessageSecurity.SendAudit` with checked realm, subject and correlation to
in-process listeners on authorization. Register only protected audit sinks.
No sender credentials pass to plugins.

## Replies and duplicate risk

Public HTTP status and `x-chth-message-status` carry the application result.
The bus returns that status and correlation. For an authenticated cluster
hop, HTTP 200 carries the same application status in the header. A failed
hop or missing or mismatched reply leaves the overall outcome uncertain.

| Status | Meaning |
| --- | --- |
| 400 | Invalid input or plan. The JSON `errors` list contains safe field descriptions. |
| 401 / 403 | Missing or invalid bearer, or insufficient audience or scope. |
| 503 | IAM unavailable or admission refused before dispatch. |
| 500 | Internal failure, including unexpected plugin preparation errors. |
| 200 | Completed attempt. Inspect each unit, even for a single delivery. |

On a refusal the SDK returns an unsuccessful report with an empty delivery
list. For 400 it also supplies the JSON array in `x-chth-message-errors`.
A completed report can look like this.

```json
{
  "successful": false,
  "deliveries": [
    {"unit":1,"transport":"mail","provider":"primary","status":"accepted"},
    {"unit":2,"transport":"mail","provider":"secondary","status":"unknown","error":"timeout"}
  ]
}
```

Ordinals start at one in plan order. Only all accepted yields success.
Acceptance records backend acceptance. A definite rejection or known
non-submission is `failed`. An uncertain effect is `unknown`. One failure
leaves siblings eligible. Camel redelivery is disabled on the gateway
route. Broker redelivery, a caller retry or a proxy replay can still
duplicate side effects. Correlation IDs do not deduplicate sends.

## Capacity and wait budgets

The gateway limits input to 8 MiB of UTF-8 wire bytes before decoding,
including JSON quoting on the bus. Larger inputs return 400. Align broker,
server and proxy size limits. The following positive settings live under
`chthonios.service.message`.

| Setting | Default | Scope |
| --- | ---: | --- |
| `max-units` | 100 | Prepared deliveries per request |
| `concurrency` | 8 | Concurrent provider calls per replica |
| `max-plans` | 16 | Admitted requests per replica |
| `max-outstanding` | 100 | Running and queued units together, at least `max-units` |
| `unit-timeout-ms` | 30000 | One provider call |
| `reply-timeout-ms` | 450000 | SDK wait for JMS or peer HTTP |

Admission reserves the whole plan. The dispatch deadline is
`ceil(max-outstanding / concurrency) × unit-timeout-ms` from admission.
The defaults allow 13 waves or 390000 ms, plus 60000 ms for authorization,
planning and transport. Configure the same reply budget on callers and
gateway. It must exceed the dispatch deadline. Allow additional time for
pre-admission queueing on proxies and external clients. Explicit endpoint
timeouts take precedence. Direct calls wait synchronously.

Give each remote adapter a finite timeout that fits the unit budget,
including attachment retrieval. The [mail defaults](bus-mail.md) can exceed
30 seconds. Increase the unit and reply budgets together where needed.
A timed-out running call can still complete and occupies capacity until it
exits. Unstarted work that expires is skipped.

## Transport and access controls

When combining `standalone`, `http`, `amq` and `amq-exclusive-reply-to`, list
the desired transport last. Its defaults apply to both ends of the exchange.
Explicit destination settings take precedence.

The request destination is `PRIVILEGED.QUEUE.SERVICE.MESSAGE.REQ.V1`.
Set `chthonios.service.message.queue.uri` on the server and
`chthonios.service.message.queue.uri.sdk` on clients to override addresses
independently. Match the transport and destination. Keep these queues
distinct from all other requests and replies, including mail and HTTP adapters.
Startup checks cover JMS destinations declared in the same application for
the gateway, inbox and these adapters. Coordinate queue names across deployments
for destinations the application cannot see.

| Profile | Request and reply |
| --- | --- |
| `standalone`, `in-memory` | Local `direct:` consumer. |
| `amq` | JMS `jms:queue:` consumer with a temporary reply queue. |
| `amq-exclusive-reply-to` | JMS with `PRIVILEGED.QUEUE.SERVICE.MESSAGE.REP.V1.<suffix>`. Give each caller a unique `chthonios.service.replyto.suffix`. |
| `http` | SDK posts to `/message/exchange/message`. The server relays to its local `direct:` consumer. |

Restrict JMS send, consume, browse and reply rights with broker ACLs,
including temporary queue creation. Protect broker storage, expiry queues,
dead letters and backups. Only trusted callers and the gateway should
access requests carrying tokens and full recipient envelopes.

In HTTP mode set `chthonios.service.message.http.url` to a trusted HTTPS
service root ending in `/message`. The default appends `/message` to
`chthonios.service.http.url`. Configure `chthonios.cluster.passphrase` on
both sides. Senders use the first key and receivers accept any configured
key during rotation. Limit relay access to trusted peers. A cluster key
admits only that hop. The gateway independently checks the bearer.
Provision platform messaging for the versions topic even in HTTP mode.
Keep credentials out of URLs, forms and configuration dumps. Disable
payload, header, broker message and wire logging. Protect management
endpoints and use opaque identifiers in telemetry.

## Run all four transports

For the private development bundle, build `deployment-all` with its
dependencies and run its `-exec.jar` with the default standalone profile.
No destination is enabled at startup. Keep the listener on loopback.
Combine the mail, Slack, Telstra and inbox examples above into **one**
`chthonios.service.message.transports` map. Keep the accompanying adapter
settings, sender registration and [inbox grants](api-inbox.md#identity-and-grants).
Include a reader grant for Alice on IAM as well. Explicit selection works
without a default transport.

For example, send one literal text body to `POST /message/send` with the
gateway bearer and these headers. Each transport gets its own destination
list. This example submits real deliveries when pointed at live adapters.

```http
Content-Type: text/plain
x-chth-message-transports: mail,im,sms,inbox
x-chth-message-mail-to: ops@example.org
x-chth-message-im-providers: engineering,corporate
x-chth-message-im-to: C01234
x-chth-message-sms-to: 0491570006
x-chth-message-inbox-to: user:Alice
```

Expect five results in selection order. Check each outcome. A successful
inbox UUID remains valid even when Slack refuses or a Telstra reply is lost.
Use Alice's own reader bearer to [resume her stream](api-inbox.md#streaming-and-recovery).
A validation error in the last branch stops the entire request before dispatch.

### Separate processes

Build `bus-http`, `bus-mail` and `api-inbox` and run each service's
`-exec.jar` with its own configuration file and listener. Run the gateway
with `org.chthonios.message.Application` as the main class. Use a runtime
classpath built from the plain `api-message` JAR, the four provider JARs
and their transitive runtime dependencies, including the transports.
The gateway executable alone has no providers. Keep backend credentials on
the adapters, the native sender secret on the gateway and the cursor key and
database credentials on the inbox.

Supply the gateway settings explicitly when launching the plain JAR
with its plugins. For instance, put these defaults in the gateway's
external configuration alongside its provider settings. Set a distinct
listener port and reply suffix for each process.

```properties
server.port=8081
camel.main.name=camel-context
camel.main.run-controller=true
chthonios.service.name.message=service-message
chthonios.service.health.category=MESSAGE
chthonios.service.versions.audience=https://service-message-v1.dev.chthonios.org
chthonios.service.replyto.suffix=message.1
logging.level.org.apache.activemq.audit=OFF
```

Set `spring.profiles.active=amq` and point `spring.artemis.broker-url` at
the same protected broker on each service, IAM and the calling SDK. For
exclusive replies select `amq-exclusive-reply-to` instead and assign a
unique `chthonios.service.replyto.suffix` to each process. Set
`chthonios.service.iam.base-url` consistently with the issuer on each
service that verifies tokens.

For cluster HTTP use the `http` profile with the same platform broker
for topics. The following settings show the caller and gateway peer
addresses. The shared HTTP root here points at the HTTP adapter. Override
the mail client for each named mail adapter in use. Supply the cluster
key at every participating peer and configure the IAM URL on the inbox too.

```properties
spring.profiles.active=http
chthonios.cluster.passphrase=${CLUSTER_KEY}
chthonios.service.iam.base-url=https://identity.example.org/iam
chthonios.service.iam.http.url=https://identity.example.org/iam
chthonios.service.message.http.url=https://gateway.example.org/message
chthonios.service.inbox.http.url=https://notifications.example.org/inbox
chthonios.service.http.url=https://bridge.example.org
chthonios.adapter.mail.clients.corporate.sdk-uri=https://mail.example.org/mail/exchange/mail
chthonios.adapter.mail.clients.internal.sdk-uri=https://mail.example.org/mail/exchange/mail
```

To add a provider for an existing transport, follow
[SlackConfiguration](../spi-message-provider-slack/src/main/java/org/chthonios/message/provider/slack/SlackConfiguration.java).
For example, return a `MessageProviderFactory<InstantMessage>` of type
`team-chat` from an auto-configuration bean in a new library depending on
`spi-message-transport-im`. List that configuration class in the library's
Spring imports file, add the library to the gateway classpath and configure
`transports.im.providers.support.type=team-chat` under
`chthonios.service.message`, along with the factory's adapter settings.
After restart select it with `x-chth-message-im-providers: support`.

### Local smoke test

From the reactor root, build the artifacts first. Then exercise both JMS
reply styles and authenticated HTTP with separate processes and disposable
loopback SMTP, HTTP and HTTPS servers. The test uses synthetic IAM and adapter
credentials and a temporary broker.

```sh
mvn -pl deployment-all -am package -DskipTests
mvn -pl deployment-all -am test -Dmessaging.packaged=true \
  -Dtest=MessagingProcessesTest -Dsurefire.failIfNoSpecifiedTests=false
```
