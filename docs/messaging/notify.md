# Notifications

`api-notify` sends a notification of a named type to users and groups in a realm.

It resolves the recipients through
[`api-user`](users.md#resolving-recipients), chooses each recipient's channels from the type's policy and their
preferences, and sends through [`api-message`](message.md). It answers with a report per recipient. It keeps no
notification jobs: there is no queue, no retry beyond one fallback, no scheduling and no delivery receipts. **A lost
reply can mean the notification was sent.**

- [Identity and scopes](#identity-and-scopes)
- [Sending a notification](#sending-a-notification)
- [The report](#the-report)
- [Types](#types)
- [HTTP operations](#http-operations)
- [Settings](#settings)
- [How it uses the message gateway](#how-it-uses-the-message-gateway)
- [In deployment-all](#in-deployment-all)

## Identity and scopes

Set `chthonios.service.iam.base-url` to the trusted issuer base, including `/iam`. The checked bearer supplies the
realm and subject. A request never names a realm. Callers use the user gateway's audience, by default
`https://service-user-v1.dev.chthonios.org`, requested **alone** with `resource`. A token that also names another
audience gets 403.

| Scope | Allows |
| --- | --- |
| `user:notify` | `POST /notify`, sending a notification in the caller's realm. Grant it to producing services. A person may hold it too. |
| `user:notify:admin` | `GET`, `PUT` and `DELETE` on `/notify/types`, the realm's notification types. A client credential may hold it. |

Neither scope stands in for the other. An administrator changes only their own realm's types: a `partner`
administrator's override is invisible to `default`. Grant the scopes explicitly, for example:

```yaml
- group: release-tools
  audience: https://service-user-v1.dev.chthonios.org
  scopes: ["user:notify"]
- group: notify-admins
  audience: https://service-user-v1.dev.chthonios.org
  scopes: ["user:notify:admin"]
```

The service trusts only the realms listed under `chthonios.service.notify.realms`, or only `default` when none is
listed. A token from any other realm gets 401, and a realm with no configured types gets 403. For personal access
token (PAT) introspection, set both `chthonios.service.notify.client.id` and `client.secret`. Without that pair PATs are
refused.

The service calls two services of its own. It resolves with a client holding `user:resolve` on the user audience
(the development client `user-notify`), and sends with a client holding `message:send` on the message audience. A
bearer for each is fetched from IAM in the notification's realm, so each client must exist in every realm that sends.

## Sending a notification

The body is a JSON object with these fields and no others, up to **256 KiB**:

```json
{
  "type": "deploy/failed",
  "severity": "critical",
  "content": {
    "text": "<p>Deploy 412 of checkout <b>failed</b></p>",
    "extensions": {"mail": {"subject": "Deploy failed", "html": true}}
  },
  "users": ["alice", "bob"],
  "groups": [{"name": "ops", "expand": false}, {"name": "release-managers", "expand": true}]
}
```

* `type` and `severity` are required. The type must exist in the caller's realm, and the severity is `info`,
  `warning` or `critical`.
* `content.text` is required and not blank. `content.extensions` is optional. It is keyed by transport and allows only
  these fields: `mail` takes `subject` (a string) and `html` (a boolean: `true` sends `content.text` as HTML), `inbox`
  takes `subject` (a string) and `data` (any JSON value), and `sms` and `im` take none. Any other transport or field,
  including `to`, `cc`, `bcc`, `from` and `replyTo`, gives 400: callers never choose destinations or senders. So does
  an allowed field of the wrong type. Each transport's fields go into that transport's branch of every api-message request.
* `users` and `groups` default to empty, but together they must name at least one recipient (else 400) and at most
  2000. A blank user name, one with leading or trailing white space, or a group named twice (ignoring case) gives 400.
  Each group has both `name` and `expand`. `expand: true` notifies each member. `expand: false` notifies the
  group's own channel: its mail, or a group link such as a Slack channel.
* The people that expanded groups reach count toward the same limit of 2000, but only api-user knows that number:
  a notification whose groups expand past it is refused during resolve, so it is **503** and nothing is sent.

The body is parsed strictly: a duplicate key, a trailing token, an unknown field, a value of the wrong type or a null
entry gives 400.

### The processing order

1. **Validate.** Check the caller (`user:notify`), the type in the caller's realm, the severity and the body. Any
   failure is 400 or 401/403, before anything else happens.
2. **Resolve.** One bulk call to api-user resolves every user and group, with the type so that each person's
   preference comes back. If the call fails or answers with any status but 200, the notification is 503 and nothing is
   sent. If any group is refused `too-many-members` (an expanded group over api-user's member limit) or `no-channel`
   (an unexpanded group with neither mail nor a channel), **nothing is sent at all**: the report carries only the
   refusals. Other refusals (`unknown`, `not-a-person`) are reported and everyone else is notified. A stale directory
   snapshot is used as it is.
3. **Choose channels.** Each person's channels are their preference for the type, or the type's defaults for the
   severity when they have none. The floor's transports are then added after them, each once. Opt-out is honoured
   only where the severity has no floor: then the person is skipped `opted-out` with transport `all`. Where there is a
   floor, opt-out is ignored and only the floor's transports are planned. An unexpanded group uses the first of its
   channels whose transport is in the severity's defaults, or else its first channel, and its other channels after
   that.
4. **Find addresses.** Mail and mobile come from the directory card, IM from links verified under the person's
   current anchor, and the inbox from the subject (`user:<subject>`). Unverified matches are never addresses. A
   channel with no address is skipped with a [reason](#skip-reasons).
5. **Send.** Channels go to api-message, at most 4 requests at a time per round and `max-in-flight` across all
   notifications. Inbox and IM channels are batched, up to 100 units per request with every target distinct. Mail and
   SMS channels are sent **one request per recipient** with a single `to`, because their providers prepare one email
   or SMS for the whole message: a batch would show every recipient's address to every other. A channel with no
   provider goes to the instance named by `default-providers.<transport>`; when none is configured its line is
   `failed` with error `no-provider` and it is never sent.
6. **Fallback.** Round 1 sends each recipient's first channel. When that channel's transport is not in the floor, it
   also sends the first floor channel (the *floor delivery*), so a floor recipient may get two messages. Round 2 runs
   once: after a `failed` first channel, the next channel not yet tried; after a `failed` floor delivery, the next
   floor channel not yet tried. Nothing follows `unknown`, which might have been delivered.

An api-message reply that refuses the whole request before dispatch (400, 401, 403 or 503 with no deliveries) marks
its lines `failed` with error `refused`, or `no-grant` when no bearer could be fetched, so the fallback runs. A lost
reply, or one whose units do not match the request, leaves its lines `unknown`.

## The report

```json
{
  "successful": false,
  "recipients": [
    {
      "subject": "alice",
      "deliveries": [
        {"transport": "mail", "provider": "smtp", "status": "failed", "error": "rejected", "fallback": false},
        {"transport": "sms", "provider": "telstra", "status": "accepted", "reference": "t-91", "fallback": true}
      ],
      "skipped": [{"transport": "im", "reason": "no-verified-link"}],
      "floorUnmet": false
    },
    {"group": "ops", "deliveries": [{"transport": "im", "provider": "slack-ops", "status": "unknown",
      "error": "timeout", "fallback": false}], "skipped": [], "floorUnmet": false}
  ],
  "refused": [{"name": "carol", "reason": "unknown"}]
}
```

* Each recipient is a person (`subject`) or an unexpanded group (`group`), never both.
* `deliveries` lists each attempt in order, with api-message's `status` (`accepted`, `failed` or `unknown`),
  `reference` and `error`. `fallback` is true for a lower-ranked channel used after a failure.
* `skipped` lists the channels that were not tried and why.
* `floorUnmet` is true when the severity has a floor and either no floor address could be planned, or every attempted
  floor delivery ended `failed`. An `unknown` floor delivery does not set it. A `critical` notification with a floor
  always reaches a floor transport or reports `floorUnmet`; an opt-out never swallows it.
* `refused` is api-user's refusals, with the names as the request gave them.
* `successful` is true only when there is at least one recipient, **nothing was refused**, every recipient has an
  `accepted` delivery, and **no recipient has `floorUnmet`**. Naming one unknown user among many makes it false even
  though the rest were delivered, and so does a recipient whose preferred channel was accepted but whose floor
  deliveries all failed.

### Skip reasons

| Reason | Meaning |
| --- | --- |
| `no-address` | The directory has no mail or mobile for the person, or the channel's transport is not one the service knows. |
| `opted-out` | The person opted out of the type and the severity has no floor. The transport is `all`. |
| `no-verified-link` | The person has no verified link at the IM provider asked for (or at any, for plain `im`). |
| `lookup-failed` | An IM lookup for the person did not answer, so whether they have a link is not known. |

A floor channel that cannot be addressed is reported in `skipped` too.

### Lost replies

> **Warning:** a lost reply can mean the notification was sent. The service may have resolved and delivered it, in
> full or in part, before the reply was lost.

The SDK throws `IOException("Notification outcome unknown")` for a lost or unreadable reply. It never guesses a report
and never returns an empty one. Asking again may notify people twice, so decide per type whether a repeat is worse
than a miss. Each api-message request is a single attempt, and a lost api-message reply shows as `unknown` in the
report.

## Types

A type is `<service>/<event>`: two lower-case names of letters, digits and hyphens, such as `deploy/failed`. Types are
per realm. Producing services do not register types at runtime: they come from configuration at startup, and a realm
administrator can override them.

A type definition gives, per severity, the default channels in order and the floor:

```json
{
  "defaults": {"critical": ["im:slack-ops", "sms"], "warning": ["mail"], "info": ["inbox"]},
  "floors": {"critical": ["sms", "im"]}
}
```

* A channel is a transport (`mail`, `sms`, `im` or `inbox`), optionally with a provider instance:
  `im:slack-ops` or `mail:smtp-alerts`. The instance is used for that transport, and a channel without one goes to
  `default-providers`. Two instances of one transport, such as `mail:a` then `mail:b`, are two channels, so the
  fallback can move from one to the other. At most 8 per severity, with no duplicates.
* A floor lists transports, of which at least one must be reached. Floor transports that a recipient's channels lack
  are added after them in this order.
* A severity with no defaults has no channels unless a preference supplies them.

### Configuration

Each realm's types are configured under `chthonios.service.notify.realms.<realm>`. Bracket the type name: Spring Boot
drops a `/` from an unbracketed map key.

```properties
chthonios.service.notify.realms.default.types[deploy/failed].defaults.critical=im:slack-ops,sms
chthonios.service.notify.realms.default.types[deploy/failed].floors.critical=sms,im
chthonios.service.notify.realms.default.types[deploy/failed].defaults.info=inbox
```

An invalid configured type stops the service at startup.

### Overrides

`PUT /notify/types/{service}/{event}` stores a whole definition for the realm, replacing the configured one or adding a
type the configuration lacks. It records the administrator's subject and the time. The body is parsed strictly, and
an unknown severity or transport, a duplicate floor entry or a bad type name gives 400. `DELETE` removes the override.
A stored override that no longer validates is skipped with a warning, and the configured type, if any, applies.

## HTTP operations

Send `Authorization: Bearer <token>` with each request. Do not send identity or realm headers: they are ignored, and on
the bus a request with identity headers and no token gets 401. Every reply carries `x-chth-notify-status` with its
status, and `x-chth-correlation-id`. A refusal's body is `{}` and never echoes the request.

| Method and path | Scope | Result |
| --- | --- | --- |
| `POST /notify` | `user:notify` | Sends a notification. The reply is the [report](#the-report). |
| `GET /notify/types` | `user:notify:admin` | The realm's effective types: configured ones with the realm's overrides applied. |
| `PUT /notify/types/{service}/{event}` | `user:notify:admin` | Replaces the type `<service>/<event>` for the realm, or defines one the configuration lacks. The body is a [type definition](#types). The reply is the realm's effective types. |
| `DELETE /notify/types/{service}/{event}` | `user:notify:admin` | Removes the realm's override, returning the type to configuration. The reply is the realm's effective types. |

| Status | Meaning |
| --- | --- |
| 400 | An invalid request, including a body over its limit (256 KiB for a notification, 64 KiB for a type). Nothing was sent. See [Sending a notification](#sending-a-notification). |
| 401 | Missing, unknown or expired credential, or a token from a realm the service does not trust. |
| 403 | Wrong audience, a missing scope, or a realm with no configured types. |
| 404 | `DELETE` of a type the realm has not overridden. |
| 415 | A form or multipart body. |
| 500 | An unexpected failure, including a report that could not be written. **The outcome is unknown**: it may have come after sending. The SDK throws `Notification outcome unknown` for a notification. |
| 503 | The recipients could not be resolved. Nothing was sent. |

The correlation ID you send (or the one the service assigns) is carried by the resolve call and by every api-message
request for the notification, so one ID traces it end to end.

The core `Notifications` SDK has `notify(NotifyRequest, headers)`, `types(headers)`,
`overrideType(type, TypeDefinition, headers)` and `clearType(type, headers)`. Each takes optional headers as its last
argument: a raw `x-chth-iam-token` or Bearer authorization, and `x-chth-correlation-id`. Check
`x-chth-notify-status` on the reply. A refusal has a null body. A lost reply, a reply for another correlation, a
reply that cannot be read, or a 5xx other than 503 to `notify` throws `IOException` with the message
`Notification outcome unknown` (see [Lost replies](#lost-replies)). The SDK never retries.

## Settings

All properties in this table are relative to `chthonios.service.notify`.

| Property | Default and operation |
| --- | --- |
| `realms.<realm>.types[<service>/<event>].defaults.<severity>` | The default channels in order. Only listed realms are trusted. |
| `realms.<realm>.types[<service>/<event>].floors.<severity>` | The floor's transports. |
| `audience` | `chthonios.service.user.audience`, by default `https://service-user-v1.dev.chthonios.org`. The audience callers' tokens must name alone. |
| `client.id`, `client.secret` | Unset. The PAT introspection client. |
| `clients.user.id`, `clients.user.secret` | Unset. The client that resolves recipients (`user:resolve`). Without it every notification is 503. |
| `clients.message.id`, `clients.message.secret` | Unset. The client that sends (`message:send`). Without it every line is `failed` with `no-grant`. |
| `default-providers.<transport>` | Unset. The provider instance for a channel that names none. |
| `single-target-transports` | `mail,sms`. Transports sent as one request per recipient. |
| `max-in-flight` | 16. api-message requests in flight across all notifications. |
| `queue.uri`, `queue.uri.sdk` | Consumer and SDK producer on `PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1`. Standalone and in-memory use direct routes. AMQ uses JMS. The exclusive reply profile uses `PRIVILEGED.QUEUE.SERVICE.NOTIFY.REP.V1.<suffix>` with a unique `chthonios.service.replyto.suffix` per instance. Over HTTP, peers use `POST /notify/exchange/notify` with the cluster passphrase. |
| `reply-timeout-ms` | 900000. How long the SDK waits for a reply: a notification may take two api-message rounds, each bounded by api-message's own wait. A timeout is a lost reply. The wait can expire while the service is still sending a large notification, and the SDK then reports the outcome unknown. |

`chthonios.service.message.audience` (default `https://service-message-v1.dev.chthonios.org`) is the audience of the
send client's bearer. The override store uses `spring.datasource.notify.*`, an H2 file under `chthonios.home` by
default.

One INFO line per notification gives the realm, type, severity, counts and correlation ID. Subjects, group names,
addresses, content, tokens and references are never logged.

## How it uses the message gateway

api-notify signs in as its own
client, `chthonios.service.notify.clients.message` (`notify-message` in the
development profiles), with `message:send` and the gateway's audience. It
fetches the bearer in each notification's realm, so register the client in
every realm that sends notifications and list those realms in `realms`.
It always names the provider instance, from the notification channel or
from `chthonios.service.notify.default-providers.<transport>`, so the
gateway's default transports and providers never choose for it. Inbox and
IM requests carry up to 100 units each. Mail and SMS go as one request per
recipient with a single `to`, so no recipient sees another's address.
Every request for one notification carries its correlation ID. After
`failed` api-notify tries the recipient's next channel once. It never
resends after `unknown`.

## In deployment-all

The bundle includes api-notify beside api-user and api-message.

* The development profiles (`standalone`, `in-memory`, `compose`, `ide-to-compose`) resolve as the development client
  `user-notify` and send as `notify-message`, with the published secrets `user-notify-dev-secret` and
  `notify-message-dev-secret`. Everybody can read these values, so keep these profiles private.
* They send a channel with no provider to the api-message instances `native` (inbox) and `primary` (mail). These
  profiles enable no api-message instance, so until you configure instances with those names, or change
  `default-providers`, those deliveries fail.
* They configure one example type in `default`, `deploy/failed`: `critical` goes to the inbox then mail, with a floor
  of `inbox`, and `warning` goes to the inbox.
* Every other profile names the clients `user-notify` and `notify-message` and reads their secrets from
  `NOTIFY_USER_SECRET` and `NOTIFY_MESSAGE_SECRET`. Register both clients in every realm that sends, as in
  [Identity and scopes](#identity-and-scopes). Without the first every notification is 503. Configure the types and
  `default-providers` yourself.
* The override store uses the `notify` datasource (`spring.datasource.notify.*`). `standalone` keeps it in an H2 file
  under `${chthonios.home}/data/notify`, and `in-memory` in memory. `compose` and `ide-to-compose` use the Compose
  PostgreSQL database `notify` as `notify_blue` with the published development password `notify`. Every other profile
  reads `jdbc:postgresql://127.0.0.1:5432/notify` as `notify_blue`; supply the password through protected settings.
  `db-schemas` creates the database and the roles `notify_blue` and `notify_green`, with passwords from
  `chthonios.service.dbschemas.db.flyway.placeholders.notify.password.{blue,green}`.
