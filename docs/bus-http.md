# Operating bus-http

An adapter maps a logical name to a fixed backend origin and identity.
Every declaration accepts one relative HTTP request or an ordered batch.
The adapter treats vendor payloads as data. For example, Slack's
`{"ok":false}` in an HTTP 200 response is still a 200.

## Choose a deployment and protect it

* Build with Java 25 and `mvn -pl bus-http -am package`. Run the independent
  executable with `java -jar bus-http/target/bus-http-*-exec.jar --spring.profiles.active=amq`
  and provide the broker and adapter settings through Spring configuration.
  Use one deployment per backend or group backends with equivalent access
  requirements. Account for the platform's health and versions routes too.
  The versions topic still needs messaging infrastructure in HTTP mode.
* `deployment-all` already includes the library. Its `standalone` profile
  runs the adapters in the same JVM as callers. Use the same declarations
  in either deployment. One Spring builder installs three Camel routes per
  adapter at startup. Without `adapters` there are no adapter routes or HTTP
  relay. Startup validates the declarations together without probing backends.
* **Access to an adapter grants the authority of its configured identity.**
  Limit access to request and reply destinations with broker ACLs. In HTTP
  mode a shared cluster passphrase grants access to all local adapters at
  the relay. Use TLS and restrict network access. Separate deployments and
  peer credentials or separately secured JMS destinations are needed for
  different trust boundaries. Separate names alone provide no authorization.
* Use least-privilege identities and restrict backend egress. The API owner
  must constrain alternative login, impersonation and credential selection
  through paths, query parameters, forms, bodies and ordinary headers.
  Register only backends that will never echo secrets in payloads or ordinary
  response fields. Opaque content is relayed faithfully. There is no vendor
  inspection or per-method or per-path access policy.
* Supply secrets from protected deployment settings. Keep credentials out of
  URIs, messages, route IDs, logs, tracing and configuration dumps. Restrict
  access to management endpoints and disable wire and payload logging.
  Changes require restart. For backend rotation provision the replacement,
  roll all instances with the new secret, then revoke the old one. Rotate
  the separate `chthonios.cluster.passphrase` by rolling first `old,new`,
  then `new,old`, then `new`. Receivers accept either configured key during
  overlap and peers send only the first.

## Declare adapters

Each YAML block can stand alone or appear alongside the others. Use a key
matching `[a-z][a-z0-9-]{0,62}`. The `base-url` must be an HTTP(S) origin,
without credentials, path beyond root, query or fragment. The default
`base-path` is root. Basic placeholders below contain an already Base64-encoded
credential.

### GitLab

```yaml
chthonios.adapter.http.adapters.gitlab:
  base-url: https://gitlab.example.org
  base-path: /api/v4
  headers:
    PRIVATE-TOKEN: "${GITLAB_TOKEN}"
  overrides:
    - path: /graphql
      base-path: /api
      headers:
        Authorization: "Bearer ${GITLAB_TOKEN}"
```

`/graphql` becomes `/api/graphql` and uses only the Bearer header.
`/projects/group%2Frepo` becomes `/api/v4/projects/group%2Frepo` and
uses `PRIVATE-TOKEN`.

### Jira

```yaml
chthonios.adapter.http.adapters.jira:
  base-url: https://jira.example.org
  base-path: /rest/api/3
  headers:
    Authorization: "Basic ${JIRA_BASIC}"
  overrides:
    - path: /graphql
      base-path: /gateway/api
```

Jira's `/graphql` inherits Basic authentication and uses `/gateway/api/graphql`.

### ServiceNow

```yaml
chthonios.adapter.http.adapters.servicenow:
  base-url: https://snow.example.org
  base-path: /api
  headers:
    Authorization: "Basic ${SNOW_BASIC}"
    Accept: application/json
```

Both configured headers are mandatory, including on `PATCH` requests.

### Slack

```yaml
chthonios.adapter.http.adapters.slack:
  base-url: https://slack.example.org
  base-path: /api
  headers:
    Authorization: "Bearer ${SLACK_TOKEN}"
```

### GitLab links

The [`gitlab` link type](api-user.md#gitlab-links) uses two adapters: one for the API with an admin token that can
read users, and one for GitLab's OAuth token endpoint, which carries the GitLab application's credentials as HTTP
Basic (`client_secret_basic`). `GITLAB_LINK_BASIC` is the Base64 of `<client-id>:<client-secret>`.

```yaml
chthonios.adapter.http.adapters.gitlab-api:
  base-url: https://gitlab.example.org
  base-path: /api/v4
  headers:
    PRIVATE-TOKEN: "${GITLAB_READ_USERS_TOKEN}"
  # A profile section has PT5S: keep admission and the call inside it.
  capacity-timeout: PT1S
  response-timeout: PT4S
chthonios.adapter.http.adapters.gitlab-oauth:
  base-url: https://gitlab.example.org
  headers:
    Authorization: "Basic ${GITLAB_LINK_BASIC}"
```

**Both `base-url`s must be HTTPS.** The link provider trusts GitLab's ID token without checking its signature,
because it fetched the token itself over TLS. When `bus-http` runs in the same process, the provider refuses to start
unless both origins are HTTPS, or HTTP on a loopback host for local fixtures. When `bus-http` runs in another service,
the provider cannot see their origins and cannot refuse plain HTTP, so the deployment must declare HTTPS.
A plain HTTP origin lets anyone on the path forge a person's GitLab account.

Each GitLab call must finish inside the user profile section's `PT5S` deadline. With `capacity-timeout` at most
`PT1S` and `response-timeout` at most `PT4S`, a slow GitLab leaves the section `unknown` rather than holding the
profile, and the adapter abandons the call. Over JMS, also keep the producer's request timeout near these values.

### Microsoft Teams

The [`teams` message provider](api-message.md#microsoft-teams) and the [`teams` link type](api-user.md#teams-links)
use two adapters with the bot's own app ID and secret. They differ in origin and token scope.

```yaml
chthonios.adapter.http.adapters.teams-connector:
  base-url: https://smba.trafficmanager.net
  capacity-timeout: PT1S
  response-timeout: PT4S
  authentication:
    type: oauth2-client-credentials
    token-url: https://login.microsoftonline.com/${TEAMS_TENANT_ID}/oauth2/v2.0/token
    client-id: ${TEAMS_BOT_ID}
    client-secret: ${TEAMS_BOT_SECRET}
    scope: https://api.botframework.com/.default
chthonios.adapter.http.adapters.teams-graph:
  base-url: https://graph.microsoft.com
  base-path: /v1.0
  capacity-timeout: PT1S
  response-timeout: PT4S
  authentication:
    type: oauth2-client-credentials
    token-url: https://login.microsoftonline.com/${TEAMS_TENANT_ID}/oauth2/v2.0/token
    client-id: ${TEAMS_BOT_ID}
    client-secret: ${TEAMS_BOT_SECRET}
    scope: https://graph.microsoft.com/.default
```

* **The connector's `base-url` must be the origin of the provider's `service-url`**, here
  `https://smba.trafficmanager.net` for `https://smba.trafficmanager.net/teams/`. The provider adds the path itself,
  so set no `base-path`. Nothing checks that the two agree: a different origin receives the message and the bot's
  token.
* **Graph needs `base-path: /v1.0`.** The provider and the link type name paths without the version.
* A single-tenant bot gets its tokens from its own tenant, not from `botframework.com`.
* The short timeouts keep a Graph call inside a profile section's `PT5S` and a first personal message inside the
  gateway's `unit-timeout-ms` (30 seconds). `bus-http`'s defaults allow 60 seconds for the Graph lookup alone, which
  api-message ends as `unknown`. See [timing](api-message.md#the-first-message-to-a-person).

### Equivalent Spring properties

```properties
chthonios.adapter.http.adapters.gitlab.base-url=https://gitlab.example.org
chthonios.adapter.http.adapters.gitlab.base-path=/api/v4
chthonios.adapter.http.adapters.gitlab.headers.PRIVATE-TOKEN=${GITLAB_TOKEN}
chthonios.adapter.http.adapters.gitlab.overrides[0].path=/graphql
chthonios.adapter.http.adapters.gitlab.overrides[0].base-path=/api
chthonios.adapter.http.adapters.gitlab.overrides[0].headers.Authorization=Bearer ${GITLAB_TOKEN}
chthonios.adapter.http.adapters.gitlab-api.base-url=https://gitlab.example.org
chthonios.adapter.http.adapters.gitlab-api.base-path=/api/v4
chthonios.adapter.http.adapters.gitlab-api.headers.PRIVATE-TOKEN=${GITLAB_READ_USERS_TOKEN}
chthonios.adapter.http.adapters.gitlab-api.capacity-timeout=PT1S
chthonios.adapter.http.adapters.gitlab-api.response-timeout=PT4S
chthonios.adapter.http.adapters.gitlab-oauth.base-url=https://gitlab.example.org
chthonios.adapter.http.adapters.gitlab-oauth.headers.Authorization=Basic ${GITLAB_LINK_BASIC}
chthonios.adapter.http.adapters.jira.base-url=https://jira.example.org
chthonios.adapter.http.adapters.jira.base-path=/rest/api/3
chthonios.adapter.http.adapters.jira.headers.Authorization=Basic ${JIRA_BASIC}
chthonios.adapter.http.adapters.jira.overrides[0].path=/graphql
chthonios.adapter.http.adapters.jira.overrides[0].base-path=/gateway/api
chthonios.adapter.http.adapters.servicenow.base-url=https://snow.example.org
chthonios.adapter.http.adapters.servicenow.base-path=/api
chthonios.adapter.http.adapters.servicenow.headers.Authorization=Basic ${SNOW_BASIC}
chthonios.adapter.http.adapters.servicenow.headers.Accept=application/json
chthonios.adapter.http.adapters.slack.base-url=https://slack.example.org
chthonios.adapter.http.adapters.slack.base-path=/api
chthonios.adapter.http.adapters.slack.headers.Authorization=Bearer ${SLACK_TOKEN}
```

Match the request path exactly before prefixing, excluding query. A missing
leading slash is added. The bridge percent-encodes raw non-ASCII characters in
configured and requested paths as UTF-8 before matching. It preserves existing
escapes. For example, `/中` matches `/%E4%B8%AD`. Case, escape spelling and
trailing slash matter. Malformed Unicode is rejected.
Each override inherits omitted fields and replaces each supplied field in
full. A headers map replaces all defaults. Use `clear-headers: true` without
a map to remove all headers even when a property source drops empty maps.
Names from all variants stay reserved. Duplicate paths, conflicting local
addresses or route IDs, unresolved credentials and invalid limits fail startup.

### OAuth 2.0 client credentials

Use an HTTPS origin in `base-url` and put the API prefix in `base-path`.
Set `token-url` to the complete HTTPS token endpoint, which may have a
different origin.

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

Omit `scope` if the issuer supplies a default. The default
`client-secret-post` sends client credentials in the form body. Use
`client-secret-basic` for HTTP Basic at the token endpoint. With
`authentication` configured, any static `Authorization` header, including
one in an override, fails startup. The strategy applies to every path
after validation and header selection, even with `clear-headers`.
The adapter adds the bearer header only to the outgoing backend request.

Each adapter caches one token per process. Concurrent single and batch
requests share an in-flight grant. The first valid request acquires a
token on demand. Renewal starts on demand when 10% of its lifetime
remains, capped at 60 seconds before expiry. Each replica acquires its
own tokens. To rotate client credentials, provision a replacement, restart
all replicas with the new settings, then revoke the old credentials.

A backend 401 invalidates only the grant used for that request if it
is still current. The caller receives the original HTTP result under
the usual body limits. The adapter never replays the request. The next
call can obtain a new token.

## Addresses and profiles

For `gitlab` the service is `adapter-gitlab` and the operation header is
`x-chth-adapter-gitlab-operation`. The key selects the following routes.

| Route ID | Operation | Destination |
| --- | --- | --- |
| `gitlab - Adapter` | `basicRequest` | `PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1` |
| `gitlab - Batch` | `parallelRequest` | `PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1.BATCH` |
| `gitlab - HTTP` | Internal execution only | `direct:bus-http.gitlab.execute` |

The last applicable active transport profile wins. With no active profiles
Spring's default profiles apply. The resolver falls back to `amq`.

* `amq` uses `jms:queue:` and temporary replies. `amq-exclusive-reply-to`
  uses exclusive replies. Set `chthonios.service.replyto.suffix` uniquely
  per caller instance. For `node.1` the replies are
  `PRIVILEGED.QUEUE.ADAPTER.GITLAB.REP.V1.node.1` and
  `PRIVILEGED.QUEUE.ADAPTER.GITLAB.REP.V1.BATCH.node.1`.
* `standalone` prefixes both destinations with `direct:`.
* `http` uses local `direct:` consumers and a single cluster POST endpoint
  at `${chthonios.service.http.url}/http/exchange/http`. The default base
  is `http://localhost:8080`. The SDK sends the peer passphrase only to
  configured cluster targets. Register explicit exchange URLs only on
  trusted hosts. A caller cannot choose an arbitrary URI at ingress.

Set `chthonios.adapter.http.parallel.queue.suffix` on both sides to change
`.BATCH`. It is added before URI options. Under `chthonios.adapter.http`,
server settings `adapters.<key>.service-name`, `route-id`, `consumer-uri`
and `batch-consumer-uri` override conventions. The client side reads
`clients.<key>.service-name`, `sdk-uri` and `batch-sdk-uri` independently.
Match the service and transport on both sides. A route ID changes only the
route name stem. Client settings alone create no consumers.

For example, with custom JMS queues and separate producer waits use
the following alongside the GitLab declaration.

```properties
chthonios.adapter.http.adapters.gitlab.consumer-uri=jms:queue:CODE.REQ
chthonios.adapter.http.clients.gitlab.sdk-uri=jms:queue:CODE.REQ?requestTimeout=30000
chthonios.adapter.http.clients.gitlab.batch-sdk-uri=jms:queue:CODE.REQ.BATCH?requestTimeout=180000
```

Omitting the batch URI derives it from the single URI and copies its options.
In HTTP mode both producers reuse the same exchange URL by default. Specify
both URIs when setting `replyTo` and choose distinct replies. In exclusive
mode use `replyToType=Exclusive`. Reserve each exclusive reply queue for a
single operation on one adapter and instance. Keep all reply queues separate
from request queues. The bridge checks configured clients and local consumers
at startup and checks conventional addresses against them at lookup. Coordinate
queue names across deployments. Never put reply options on direct URIs.

## Call from the SDK

A caller needs `org.chthonios:core`, the managed Camel transport, Jackson
configuration and the `org.chthonios.core.sdk` beans, including
`HttpAdapters`, `HttpAddresses` and `ClusterPassphrases`. Inject
`HttpAdapters adapters`. You can resolve a valid name without a local
adapter declaration, the server library or a network call. An unavailable
destination fails at exchange time.

```java
var gitlab = adapters.get("gitlab");
var project = new HttpRequestContext(null, null, "GET", "/projects/group%2Frepo", null);
RemoteExchange<HttpResponseContext> one = gitlab.request(project);
RemoteExchange<List<HttpResponseContext>> batch =
        adapters.parallelRequest("gitlab", List.of(project, project));

// Either entry point supports both shapes.
var sameSingle = adapters.request("gitlab", project);
var sameBatch = gitlab.parallelRequest(List.of(project));
```

When migrating from string replies, recompile callers and change the
`RemoteExchange` body type to `HttpResponseContext` or a list of them.
Read `getBody().failure()` first, then `status()`, `headers()`, `contentType()`,
`encoding()` and `body()`. The body is a Jackson `JsonNode`. Test for Java
`null` before calling `isNull()`. Use `stringValue()` for text and Base64.
The five-argument request constructor still accepts pre-serialized text,
including JSON text. The `parallelRequest(template, List<String>)` overload
sends those strings as text too. Use `withJson(node)`, `withText(value)`
or `withBytes(bytes)` to choose the representation. Set the HTTP media type
separately when required.

## Raw exchange

Send one UTF-8 JSON object for `basicRequest` or a JSON array for
`parallelRequest`. Keep correlation and selection headers outside the JSON.
For example, the HTTP peer sends the following over TLS.

```http
POST /http/exchange/http HTTP/1.1
Host: peer.example.org
Content-Length: 122
Content-Type: application/json
x-chth-cluster-passphrase: ${CLUSTER_PASSPHRASE}
x-chth-correlation-id: sample-42
x-chth-http-adapter: gitlab
x-chth-adapter-gitlab-operation: basicRequest

{"method":"POST","path":"/graphql","contentType":"application/json","body":{"query":"query { currentUser { username } }"}}
```

A possible result, with the correlation ID in the reply headers, is

```json
{"status":200,"headers":{"ETag":["v1"]},"contentType":"application/json","encoding":"json","body":{"data":{"currentUser":{"username":"example"}}}}
```

For JMS and direct request/reply, send the same JSON as a string, omit the
peer passphrase and use the corresponding address. That address selects the
adapter and operation. Optional selector headers must agree with it. A
cluster HTTP peer must send each selector and credential exactly once.
The relay authenticates before dispatch. The backend status lives in the
JSON, independently of the cluster HTTP status.

* `method` defaults to `GET`. `CONNECT` and `TRACE` are invalid. Supply a
  relative `path` with valid escapes. Absolute URLs, authority references,
  backslashes, traversal including escaped dot segments, fragments and
  embedded queries fail validation. Supply raw strings in `queryParams`.
  Names and values are percent-encoded once.
* Request `headers` map names to single strings. Both configured and caller
  header values must fit ISO-8859-1. The only permitted control character is
  a horizontal tab. `contentType` and a
  `Content-Type` header must agree with each other and any mandatory value.
  Credentials, cookies, reserved names, duplicate names differing only in
  case, internal headers, routing and framing controls are rejected. The
  selected backend settings supply mandatory headers. The bridge neither
  follows redirects nor retains cookies.
* Response `headers` map names to lists, including repeated fields.
  `contentType` carries the backend media type and parameters. Protected
  fields and hop-by-hop metadata are stripped. A configured request
  `Content-Encoding` does not suppress the backend response coding.

### Body representation

`encoding` on a request selects its body representation. `responseEncoding`
requests a strict response representation. When omitted the respective
Content-Type selects the default.

| Wire label | JSON value | Inferred for |
| --- | --- | --- |
| `json` | Native object, array, string, number, boolean or explicit null | `application/json` and `+json` |
| `UTF-8` | JSON string, preserving whitespace | `text/*`, XML, YAML, form data and recognized textual RDF |
| `base64` | Standard padded Base64 string | Binary, unknown or missing type |

A JSON string under `json` remains a string, even if it looks like a JSON
document. Use `UTF-8` for already serialized JSON. Text conversion uses the
declared HTTP charset or UTF-8. JSON uses UTF-8 and preserves values.
For exact bytes choose Base64. Omit `body` for no entity. Legacy `body: null`
without an encoding also means absent. Use `"encoding":"json","body":null`
for JSON null. Empty text and binary strings represent zero bytes. HEAD and
no-body responses such as 204 and 304 omit both body and encoding.

Inferred invalid JSON falls back to text, then Base64 if necessary. A
present response body reports its actual encoding. Explicit Base64 retains
the original entity bytes and Content-Encoding after transfer framing.
Text and JSON decode a single gzip coding and remove that header on success.
Broken or unsupported coding falls back to the original bytes and coding
when inferred. Explicit conversion failures return `REPRESENTATION`.
Use Base64 with the coding header for precompressed requests.

## Limits, deadlines and outcomes

The following settings apply under `chthonios.adapter.http.adapters.<key>`
per adapter per instance. Replicas multiply backend concurrency.

| Setting | Default | Scope |
| --- | ---: | --- |
| `max-batch-size` | 100 | Items in the incoming array |
| `max-concurrency` | 8 | Shared in-flight backend operations across singles and batches |
| `max-body-bytes` | 1,048,576 | Each backend entity, including coded bytes and bounded gzip output on decode |
| `max-message-bytes` | 8,388,608 | Each complete JSON request and reply separately |
| `capacity-timeout` | 5s | Admission, including split queue and permit wait |
| `connect-timeout` | 2s | Backend connection establishment |
| `response-timeout` | 10s | Whole backend call, including grant acquisition or wait, connect and response reads |

A bounded worker queue holds up to `max-batch-size` tasks and overflow
can run on the submitting thread under the same concurrency gate. Later
items consume admission time while earlier waves run. Expired work can
return `CAPACITY` only once it gets worker time. Broker backlog and time
before reaching the route add to caller latency. On loopback, 100 writes
with a 100 ms backend delay needed about 1.7 seconds across at least 13
waves, peaking at eight in flight. A one-second admission budget admitted
only 64 in that run. Size admission for your backend latency and contention.

Budget both hops. A default single may take 5 seconds for admission plus
10 seconds for HTTP, before transport overhead. Single JMS uses the Camel
component request timeout (20 seconds in the independent test, 60 seconds
in the bundle configuration). Conventional batch JMS sets `requestTimeout`
to 180,000 ms, leaving room for 13 ten-second waves plus transport overhead.
A long producer timeout does not extend admission. For custom JMS URIs set
your own timeout per producer. The HTTP SDK uses `responseTimeout` in
milliseconds on the exchange URI, defaulting to
`camel.component.http.response-timeout` or 180,000 for both operations.
Use separate `sdk-uri` and `batch-sdk-uri` options to tune them independently.
Direct calls wait in process. Align broker expiry, intermediary timeouts,
HTTP connection and read limits and the caller deadline with the chosen
settings. Allow for more waves when reducing concurrency.

Count the actual JSON bytes including metadata, escaping, array punctuation
and Base64 expansion (`4 × ceil(bytes / 3)`). An exact 1 MiB binary entity
needs 1,398,104 Base64 characters. Six such bodies already exceed 8 MiB
before metadata. Five fit with modest metadata. In an embedded Artemis
round trip, six 1,047,552-byte bodies produced an 8,380,801-byte request
and 8,381,251-byte reply. Seven overflowed. The safe maximum depends on
both envelopes and message overhead. Set broker, proxy and servlet limits
accordingly, including large-message storage, JMS text representation and
transport headers. Limit concurrent callers to fit heap and transport
capacity. The backend concurrency gate does not bound every inbound message.

| Result | Meaning |
| --- | --- |
| `status` and no `failure` | Backend response, including redirects, 4xx and 5xx |
| `INVALID_REQUEST` | Invalid item, path, method or headers |
| `REPRESENTATION` | Invalid request value or failed strict conversion |
| `SIZE` | Entity exceeded its byte budget |
| `CAPACITY` | Item could not enter before its admission deadline or adapter stopped |
| `AUTHENTICATION` | Backend grant failed before dispatch |
| `CONNECT`, `TIMEOUT`, `BACKEND_IO` | Backend connection failure, deadline or other exchange failure |
| Failed exchange | Transport, cluster authentication, selection, malformed envelope, oversized batch or unusable reply |

A failure carries `failure.code` and a safe `failure.message`. Available
status and permitted response metadata can survive a body failure.
Raw callers should check `x-chth-exception` and `x-chth-exception-message`
before decoding a reply, even on a successful HTTP relay response.
The SDK raises exchange errors. Malformed or oversized input envelopes fail
before backend dispatch. A valid array yields one result per item in input
order, including individual failures. An empty batch yields `[]`.

**There is no automatic backend retry or rollback.** Lost replies,
timeouts and aggregate overflow can follow completed writes. In the
overflow test all seven small writes completed before their combined large
reply failed. Reconcile effects or use a backend idempotency mechanism
before retrying. Account for broker redelivery separately.

Monitor the Micrometer timer `chthonios.http.requests` by `adapter` and
`outcome` (HTTP status class or failure code). It records item count and
execution time including permit wait, excluding time already spent in the
split queue. Track exchange failures and end-to-end latency separately.
Use opaque correlation IDs and route IDs for diagnosis without logging
requests, response bodies, credentials, full URLs or exception details.
