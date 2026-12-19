# Mail

`bus-mail` sends mail through named SMTP adapters. `api-message` uses it for the `mail` transport, and you can also call
it directly.

- [How adapters work](#how-adapters-work)
- [Set up mail in one process](#set-up-mail-in-one-process)
- [Run a separate mail service](#run-a-separate-mail-service)
- [Send mail through the gateway](#send-mail-through-the-gateway)
- [Call from the SDK](#call-from-the-sdk)
- [Addresses and access](#addresses-and-access)
- [Wire contract and outcomes](#wire-contract-and-outcomes)

## How adapters work

Each local declaration under `chthonios.adapter.mail.adapters` installs one
Camel send route. With no declarations the bundle has no SMTP consumers,
credentials or mail relay. Client settings under `chthonios.adapter.mail.clients`
only control outbound addresses. Choose names matching `[a-z][a-z0-9-]{0,62}`.
Restart after configuration changes.

## Set up mail in one process

Run `deployment-all` with its standalone profile and the following settings.
The SDK and both adapters share the JVM. Use the embedded development profile
only in a trusted development environment.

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

Supply both credentials from protected deployment settings when using SMTP
authentication. Port 25 and plaintext are the defaults. Use plaintext only
for an isolated relay that permits it. Enable STARTTLS before sending
credentials. With `starttls: true` the server must negotiate TLS and present a
certificate trusted by the JVM for the configured host. Install the issuing
CA in the adapter's trust store when using a private CA. The adapter does
not fall back to plaintext. SMTP connect, read and write timeouts are
10, 30 and 30 seconds respectively.

## Run a separate mail service

Run the executable `bus-mail-<version>-exec.jar` with the corporate declaration
above and the following server settings. Configure the shared cache service
for attachments and the broker for the platform's remaining JMS traffic.
Terminate HTTPS on a trusted private listener in front of the service or
configure TLS directly on the server.

```properties
spring.profiles.active=http
chthonios.cluster.passphrase=${CLUSTER_PASSPHRASE}
```

Configure an SDK caller with the same profile and cluster secret. This example
sends just the corporate adapter to its own host.

```properties
spring.profiles.active=http
chthonios.cluster.passphrase=${CLUSTER_PASSPHRASE}
chthonios.adapter.mail.clients.corporate.sdk-uri=https://mail.example.org/mail/exchange/mail
```

Alternatively set `chthonios.service.http.url` to a shared cluster base URL
(default `http://localhost:8080`). The SDK appends `/mail/exchange/mail`.
Register only trusted peer URLs. The SDK attaches the cluster key to configured
POST targets, disables redirects and suppresses automatic HTTP retries.

## Send mail through the gateway

Add `spi-message-provider-smtp` beside `api-message`, and name an adapter in each provider instance. `deployment-all`
includes it. See [Choose providers](message.md#choose-providers).

## Call from the SDK

Inject `org.chthonios.core.sdk.MailAdapters` with its managed Camel transport,
Jackson and cluster configuration. Both entry points accept either text or
a `MailRequest`. A JSON-looking Java string remains literal plain text.

```java
var corporate = adapters.get("corporate");
var text = corporate.send("Build complete", Map.of(
        "x-chth-message-to", "ops@example.org",
        "x-chth-message-mail-subject", "Build report"));

var mail = new MailRequest(List.of("ops@example.org"), List.of(), List.of(),
        null, "support@example.org", "Details", "<p>Build complete</p>", true, null);
var structured = adapters.send("corporate", mail, Map.of());
```

Set `to`, `cc` and `bcc` as arrays in JSON or comma-separated addresses in
headers. At least one recipient and a content string are required. Use
`html: true` for HTML. Body fields are overridden first by
`x-chth-message-*` headers, then by `x-chth-message-mail-*` headers. Use
`reply-to` for `replyTo` and `attachments-id` for `attachmentsId`.
`x-chth-attachments-id` is also a mail-level alias. Conflicting values at
the same level are invalid. The adapter uses its configured sender when
`from` is absent. Addresses and header fields must be valid and free of
line breaks. The SMTP envelope includes Bcc recipients while the message
headers show only To and Cc. Arbitrary MIME and SMTP headers are unsupported.

### Reuse attachments

Use the existing upload, list and removal API or inject `Attachments`.
For example, cache a file for one hour and reuse the same reference.

```java
var upload = attachments.add(null, "report.txt", bytes, "3600");
var id = upload.getHeader("x-chth-attachments-id");
var headers = Map.of("x-chth-attachments-id", id, "x-chth-message-to", "ops@example.org");
corporate.send("Report", headers);
corporate.send("Review copy", headers);
attachments.remove(id, "report.txt");
```

The adapter resolves one group once per send. Reads and sends leave the files
in the cache. Each file has its own TTL and optional idle timeout in seconds.
Expiry, removal or a group clear changes subsequent sends. All remaining
files are attached, even if other files have expired. Missing or empty groups,
unsafe filenames, invalid contents, more than 32 files or over 10 MiB total
decoded data fail before SMTP. Account for Base64 and MIME overhead separately.
Use unguessable IDs, restrict access to the attachment and cache services
and never supply a URL or local path.

## Addresses and access

The last applicable transport profile wins, using Spring's default profiles
when none are active. The fallback is `amq`. For `corporate` the service name
is `adapter-mail-corporate`, the route ID is `corporate - Mail` and the request
destination is `PRIVILEGED.QUEUE.ADAPTER.MAIL.CORPORATE.REQ.V1`.

| Profile | Request and reply |
| --- | --- |
| `standalone` | Prefix the destination with `direct:` for an in-process request. |
| `amq` | Prefix it with `jms:queue:` and allow temporary reply queues. |
| `amq-exclusive-reply-to` | Use JMS and set `chthonios.service.replyto.suffix` uniquely per caller instance. For `node.1` the reply queue is `PRIVILEGED.QUEUE.ADAPTER.MAIL.CORPORATE.REP.V1.node.1`. |
| `http` | POST to the cluster relay. The server dispatches to its local `direct:` consumer. |

For custom addresses set `service-name`, `route-id` or `consumer-uri` under the
server declaration, and `service-name` or `sdk-uri` independently under the
client name. Match the transport and destination on both sides. For example,
a custom JMS queue and caller timeout use the following settings.

```properties
chthonios.adapter.mail.adapters.corporate.consumer-uri=jms:queue:CORPORATE.MAIL.REQ
chthonios.adapter.mail.clients.corporate.sdk-uri=jms:queue:CORPORATE.MAIL.REQ?requestTimeout=120000
```

Keep request queues separate from replies, including those of
[bus-http](../platform/http-adapters.md), and reserve exclusive replies per adapter and
instance. Coordinate addresses across deployments. The conventional JMS
request wait is 180,000 ms. HTTP uses the cluster response timeout, normally
180,000 ms. Allow time for queueing, attachment retrieval and SMTP submission.

Anyone able to submit a request can use that SMTP identity and override the
sender. Enforce permitted senders and recipients at the SMTP server. Protect
request and reply queues with broker ACLs. The cluster key authorizes every
local adapter on that relay. Separate deployments and credentials for
different trust boundaries. Restrict network access, broker management,
cache access and observability tools. Disable payload, header, protocol
and wire logging. Keep credentials, addresses, bodies, attachment IDs and
raw exceptions out of logs. Use opaque correlation IDs.

Rotate cluster keys by rolling `old,new`, then `new,old`, then `new`. Receivers
accept any configured key. Senders use only the first.

## Wire contract and outcomes

Send a UTF-8 JSON string or object. Direct and JMS callers supply the same
wire text and correlation header. The destination selects the consumer and
a supplied selector must match it. The HTTP relay requires exactly one
credential, local selector and correlation ID. For example, over TLS a peer
can send the following request.

```http
POST /mail/exchange/mail HTTP/1.1
Host: mail.example.org
Content-Length: 72
Content-Type: application/json
x-chth-cluster-passphrase: ${CLUSTER_PASSPHRASE}
x-chth-mail-adapter: corporate
x-chth-correlation-id: job-42

{"to":["ops@example.org"],"subject":"Report","content":"Build complete"}
```

The relay rejects missing, invalid or repeated credentials with HTTP 401.
Unknown or repeated selectors, invalid correlation, repeated message headers
and malformed UTF-8 give HTTP 400. The relay limits the JSON body to
8,388,608 bytes, including chunked input (413), and refuses forms and
multipart bodies (415). Only the requested local name selects a consumer.
No caller URI, authentication token or peer key is forwarded.

An HTTP 200 means the exchange returned a reply. The two application reply
headers are `x-chth-correlation-id` and `x-chth-mail-status`. The latter is
`400` for an invalid mail request, `503` for an attachment service failure
and `200` for a completed attempt, including rejected SMTP submissions or
invalid attachment groups. Always read `reply.getBody().status()` as well.

| MailResult status | Meaning |
| --- | --- |
| `accepted` | The SMTP server accepted the submission. Final delivery is still pending. |
| `failed` | Validation, attachment retrieval or SMTP submission failed. A partial recipient refusal cannot produce whole-message success. |
| `unknown` | The server might have accepted the message before the reply was lost. |

A transport error or unusable reply raises an SDK exception. Lost responses
and caller timeouts can follow successful submissions. The adapter does not
retry. Check for prior effects before resubmitting and account for broker
redelivery separately.
