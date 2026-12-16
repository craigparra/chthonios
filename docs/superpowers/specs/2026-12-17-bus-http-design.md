# Configuration-driven HTTP adapters in Chthonios

17 December 2026 · Server design for review

## Intent

Deploy one `bus-http` artifact with one or many named adapters. A caller supplies
a logical name and a relative HTTP request through the Chthonios SDK or the same
canonical JSON message. The platform owns the backend origin and credentials.
A downstream platform owner sets the authority of that identity. Adding a backend
requires configuration and a restart. Existing clients can call it by convention.

The same declarations work in a separate Kubernetes deployment per backend or
together in `deployment-all`. Keep adapter identities, queues, route IDs, metrics
and execution limits distinct even when two declarations use the same host.

## Approaches

1. **One Spring-managed Java DSL RouteBuilder** iterates over immutable definitions
   at startup. Craig chose this approach for its simplicity and familiar Camel
   lifecycle. It produces ordinary independently observable routes and requires
   no per-adapter Spring registration.
2. **Camel route templates** express the repeated topology concisely. They still
   need Java binding, validation, credential handling and per-adapter processors.
   Template parameters would add a second representation of the same settings.
3. **One dynamically registered builder bean per declaration** gives each
   adapter its own Spring lifecycle. The registration and ordering work buys
   little when all definitions share the same topology and lifetime.

## Scope and ownership

The agreed scope is the generic bridge used by GitLab, Jira, ServiceNow and
Slack. Leave the original projects untouched. Exclude Telstra, Slack's gateway,
named business operation queues, vendor DTOs, application error interpretation,
scripts, OAuth token acquisition, runtime configuration reconciliation and IAC
resources. A Slack HTTP 200 with `{"ok":false}` remains an HTTP 200. Typed SDKs
can interpret that payload separately.

The platform protects entry to each deployment through its messaging
infrastructure. No method or path permission language, per-request credential
selection or caller authentication override. A caller with access to an adapter
can exercise its configured identity within the exposed API surface. Use a
separate declaration and address for a different identity. A shared cluster HTTP
credential authenticates a peer across the endpoint. It provides no per-adapter
isolation. Put adapters with distinct access requirements behind separate
protected boundaries, or use separately secured JMS destinations.

**Backend trust boundary.** Register only APIs whose owner can enforce the
chosen identity. The bridge owns HTTP authentication and reserves credential
headers. It treats application queries, paths, forms and bodies as vendor data.
The owner must disable or constrain alternative login and impersonation through
those fields and any unreserved headers. Do not expose an API that reflects
credentials in a payload or ordinary response field. The bridge strips sensitive
headers and prevents leaks through its own diagnostics. It cannot guarantee
secrecy for arbitrary reflected content while faithfully relaying opaque bytes.
These are deployment requirements, with no vendor-specific payload inspection.

Craig selected startup binding, exact path overrides with field replacement,
conventional addresses with explicit overrides, client resolution without local
registration, both SDK styles, universal bounded batch support, structured
results, and inferred body representation with explicit overrides. The exact
property names, integration details, limits and validation below are proposed
engineering decisions for review.

## Configuration

Bind Spring Boot properties under `chthonios.adapter.http`. Bind server
definitions independently of client overrides. Only entries in `adapters`
create routes. The following YAML illustrates equivalent Spring properties.

```yaml
chthonios:
  adapter:
    http:
      adapters:
        gitlab:
          base-url: https://gitlab.example.org
          base-path: /api/v4
          headers:
            PRIVATE-TOKEN: "${GITLAB_TOKEN}"
          overrides:
            - path: /graphql
              base-path: /api
              headers:
                Authorization: "Bearer ${GITLAB_TOKEN}"
        jira:
          base-url: https://jira.example.org
          base-path: /rest/api/3
          headers:
            Authorization: "Basic ${JIRA_BASIC}"
          overrides:
            - path: /graphql
              base-path: /gateway/api
        servicenow:
          base-url: https://snow.example.org
          base-path: /api
          headers:
            Authorization: "Basic ${SNOW_BASIC}"
            Accept: application/json
        slack:
          base-url: https://slack.example.org
          base-path: /api
          headers:
            Authorization: "Bearer ${SLACK_TOKEN}"
```

Secrets are references to deployment settings. Basic values above contain the
already encoded credential. Use a secret provider supported by the deployment.
Keep header values out of route definitions, endpoint URIs, configuration
dumps, metrics, logs and object string representations.

* An adapter key is a lowercase ASCII letter followed by up to 62 lowercase
  letters, digits or hyphens. Use the same validation in SDK and server. Reject
  ambiguous names, duplicate paths, conflicting route IDs or local addresses,
  invalid URIs, unresolved secrets, blank configured header values and invalid
  limits before starting any consumers. No declarations means zero adapter
  routes, including when bundled. No backend probing on startup.
* `base-url` is a fixed HTTP(S) origin, without credentials, query, fragment or
  path beyond root. `base-path` defaults to root. Normalise the joining slash
  once. Match an override against the exact case-sensitive request path before
  prefixing, excluding query, with a leading slash. No patterns, prefix matches
  or rewrite expressions. Preserve a meaningful trailing slash.
* An override can replace `base-path` and/or `headers`. Omission inherits.
  A supplied map replaces the entire default map, including an explicitly
  empty map where the property source preserves its presence. Support
  `clear-headers: true` with no map for an unambiguous empty replacement, including
  flattened property sources. Test actual property binding. Document the flag
  as the portable way to clear headers.
  No merging individual headers across an override and the default.
* GitLab `/graphql` becomes `/api/graphql` with Bearer alone. Jira `/graphql`
  becomes `/gateway/api/graphql` with Basic inherited. The literal version in a
  base path can use a Spring placeholder. No product-specific code is required.

## Routes, addresses and transports

Register `bus-http` under the existing `bus` Maven parent. Produce the normal
library and executable variants following `bus-ldap`. Include the library in
`deployment-all`. Scope the independent application's component scan to its
adapter and required core packages. Avoid duplicate registration in the bundle.
No dependency on IAC or vendor clients.

Bind and validate the whole set, then have `HttpAdapterRoutes.configure()`
emit the following per adapter, using GitLab as the example.

| Consumer | Route ID | Processing |
| --- | --- | --- |
| Single request address | `gitlab - Adapter` | Correlate, decode one context, invoke the internal route, serialise one result |
| Batch request address | `gitlab - Batch` | Correlate, validate batch, split with bounded parallelism, invoke the same internal route, restore index order and serialise once |
| `direct:bus-http.gitlab.execute` | `gitlab - HTTP` | Validate one item, select settings, perform HTTP, produce one result |

Each route captures its own immutable definition. Never use a caller-provided
name or Camel header to select a backend after ingress. Keep the HTTP execution
route private to the process. Split and aggregate typed objects inside Camel.
Only cross a Chthonios message boundary as JSON. Avoid nested JSON quoting.

### Naming

The key `gitlab` implies service `adapter-gitlab`, operation header
`x-chth-adapter-gitlab-operation` and addresses rooted at
`PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1`. Use locale-independent uppercase for
the address. Keep `basicRequest` and `parallelRequest`. Use the existing
`chthonios.adapter.http.parallel.queue.suffix`, default `.BATCH`, on the
destination **before** adding any URI options. Keep single and batch reply
addresses distinct. Derive route IDs from a configurable `route-id` stem.

* Default and `amq` use `jms:queue:` with temporary replies. In
  `amq-exclusive-reply-to`, use exclusive replies with the corresponding
  `REP.V1` destination, optional batch suffix and the instance's
  `chthonios.service.replyto.suffix`. Require the configured suffix for
  exclusive mode. Follow existing profile property precedence.
* `standalone` uses matching `direct:` addresses without JMS options.
* `http` consumes on local direct addresses. SDKs POST to one cluster endpoint
  `/http/exchange/http` under `chthonios.service.http.url` (existing localhost
  default). Send the logical key in `x-chth-http-adapter` and the operation in
  the service operation header. Use the same metadata across transports. The
  server resolves the name only in its local declaration map and chooses the
  single or batch consumer. Reject unknown names, duplicate or conflicting
  selectors and unsupported operations before dispatch. Check multiplicity
  before the shared header reader reduces names to a single value. Never resolve incoming
  values as URIs. On JMS/direct the consumer address owns the selection.
  If selection metadata is supplied there, reject contradictions.
* Allow server `adapters.<name>.service-name`, `route-id`, `consumer-uri` and
  `batch-consumer-uri` overrides. Client-only `clients.<name>.service-name`,
  `sdk-uri` and `batch-sdk-uri` override producer defaults. Derive a missing
  batch URI from the single destination for JMS/direct and reuse the exchange
  URI for HTTP. Explicit complex reply options require a matching explicit
  batch URI when they cannot be derived safely. Validate paired addresses and
  transport types. Configure matching nonconventional identities on both sides.
  Client overrides never carry backend configuration.

Use the existing cluster exchange semantics of `AbstractMessageApi` and
`ClusterPassphrases`. Authenticate exactly one passphrase before selecting a
local consumer. Share the authentication and raw relay logic if a dynamic
consumer requires a small extension to the static binding. Register the exact
default and explicitly configured cluster exchange URLs for outbound cluster
credentials. No wildcard hosts or paths. Keep backend clients isolated from
that configurer. Never forward cluster credentials or control headers. Do not
expose the relay on deployments without local adapters or outside HTTP mode.
Use TLS between hosts. Preserve existing cluster services and key rotation.

## SDK and message contract

Keep the generic facade and shared types in `core` so SDK-only callers need no
adapter server or vendor dependency. A Spring-managed `HttpAdapters` resolves
a lightweight, thread-safe named client backed by a managed messaging client.
No dynamic bean registration. A syntactically valid name resolves without a
network call or local declaration. Missing destinations fail at exchange time
according to transport semantics. Avoid unbounded caches for unknown names.

```java
var gitlab = adapters.get("gitlab");
RemoteExchange<HttpResponseContext> one = gitlab.request(context);
RemoteExchange<List<HttpResponseContext>> many = gitlab.parallelRequest(contexts);
// These delegate to the corresponding named client.
adapters.request("gitlab", context);
adapters.parallelRequest("gitlab", contexts);
```

Preserve the template-and-bodies convenience overload with the same structured
outcomes. Reuse `AbstractClient` for correlation, canonical JSON and transport
errors. Evolve the unused HTTP-specific abstractions in place where sensible.
No concrete subclasses of `AbstractHttpClient` or `AbstractHttpProcessor` were
found in this server. The structured return type changes the old Java API.
Document migration for external users. Keep unrelated core consumers working.
Replace the HTTP path that currently strips nonprintable characters and wraps
all responses as strings. Do not change general message handling globally.

The message body is one request object or an ordered array of requests. Replies
are one response object or an array of responses. Correlation and operation
metadata travel as Chthonios headers outside these JSON bodies.

```json
{
  "method": "POST",
  "path": "/graphql",
  "headers": {"Accept": "application/json"},
  "queryParams": {},
  "contentType": "application/json",
  "body": {"query": "query { currentUser { username } }"}
}
```

```json
{
  "status": 200,
  "headers": {"ETag": ["\"version-1\""]},
  "contentType": "application/json",
  "encoding": "json",
  "body": {"data": {"currentUser": {"username": "example"}}}
}
```

* Retain the existing request fields, including string-valued header and query
  maps and GET default. `contentType` maps to HTTP Content-Type. Accept the
  existing header spelling as input, coalesce equal values and reject conflicts.
  A configured mandatory Content-Type takes precedence and conflicting caller
  values fail. Keep response Content-Type in one field. Return other permitted
  response headers as lists, including repeated values.
* Preserve the encoded relative path, including GitLab's encoded slash inside
  a repository or file identifier. Require a path, allow a missing leading
  slash, and reject absolute URLs, authority references, fragments, embedded
  queries, backslashes, invalid escapes and traversal including encoded dot
  segments. Verify containment after interpreting escaped separators. Encode
  query names and values once from raw strings, including spaces, plus signs,
  ampersands and Unicode. Avoid the current naive `paramString()` concatenation.
* Start a clean backend exchange from approved HTTP fields. Forward ordinary
  application headers. Reject credentials, cookies, protected headers and
  attempts to control host, connection, framing, routing or Camel/Chthonios
  internals, case-insensitively. Reserve every configured credential header
  across all variants, including PRIVATE-TOKEN. Do not allow an omitted
  variant header to be reintroduced by the caller. Apply selected mandatory
  headers last. Never copy outer message headers wholesale to or from HTTP.
  Drop credentials, cookies, hop-by-hop and internal response fields. Retain
  useful metadata such as Link, ETag, Retry-After and rate-limit headers.
  Do not follow redirects or maintain shared cookie state. Do not interpolate
  the body or request path into Camel endpoint options.

### Representation

Follow Document's distinction between content type and representation. The
request's optional `encoding` specifies its own body representation. Optional
`responseEncoding` requests a particular representation of the returned bytes.
These fields govern JSON serialisation across the bus. They do not change
Accept, Content-Type or HTTP Content-Encoding. Report the actual encoding with
every present response body. Preserve the original backend media type and
parameters, even on fallback.

| Encoding | JSON wire value | Default media types |
| --- | --- | --- |
| `json` | Native object, array, string, number, boolean or null | `application/json`, structured `+json` types |
| `UTF-8` | Escaped string, preserving whitespace and line endings | `text/*`, XML and `+xml`, YAML, form data and known textual RDF types |
| `base64` | Standard Base64 JSON string | Binary, unrecognised or absent content type |

Parse media types case-insensitively ignoring parameters for classification.
Use a shared core classifier alongside `MimeUtils.getMimeType`, which resolves
filenames. Keep filename guessing out of HTTP routing and leave Document
storage unchanged. Decode HTTP text using its declared charset or UTF-8 by
default. Use strict conversions in both directions. JSON uses UTF-8, a single
complete value, and preserves numeric precision. Native JSON promises value
semantics. Use Base64 for exact entity bytes.

For explicit Base64, retain the entity bytes after HTTP transfer framing and
before any content decompression. Preserve Content-Encoding with those bytes.
Disable transparent decompression at the backend client. For inferred JSON or
text and explicit JSON or text, decode a single gzip coding with bounded output
before interpreting the media type. Remove Content-Encoding when returning
decoded content. On unsupported or broken coding use the original bytes and
coding for inferred Base64, or report an explicit decoding failure. Apply
limits to both encoded and decompressed sizes. Never bypass a size failure via
fallback. Send precompressed request bytes only with Base64 and preserve their
declared content coding. Recalculate HTTP framing for each hop.

For an inferred response, try the media type's representation. Invalid JSON
falls back to losslessly decoded text, then Base64. Unsupported charset or
undecodable text falls back to Base64. An explicit choice is strict. A
representation failure retains available status and permitted metadata. Never
silently replace characters or convert a malformed JSON request into a different
request. Validate supplied request wire values before HTTP. On the wire a
JSON string under `json` is itself a JSON scalar. An explicit `UTF-8` value can
carry pre-serialised JSON text. Preserve the old Java string-body constructor
as a text convenience so existing JSON text is sent once. Give callers helpers
for native JSON values, text and raw bytes.

Omitted body means no entity. Use a type-local presence-aware codec because
the shared Jackson mapper includes nulls by default. Do not change that global
setting. Treat legacy `body: null` without an encoding as absent.
Preserve explicit JSON null with a present
`body` and `encoding: json`. Empty text and binary strings represent zero bytes.
HEAD and no-body responses such as 204 and 304 omit body and encoding. Preserve
a present empty entity as an empty string in its applicable representation.
Provide round-trip tests for these distinctions across the actual mapper and
all transports.

### Outcomes and bounded execution

* Every backend HTTP response, including redirects, 4xx and 5xx, yields a
  normal result with integer `status`. Disable Camel's throw-on-status behaviour.
  Backend connection, timeout, validation, size and representation failures
  are structured per-item outcomes with `failure: {"code":"…","message":"…"}`
  and absent status when unavailable. Use stable codes and safe messages.
  Do not expose internal exceptions, endpoint options, bodies or stack traces in
  diagnostics. An HTTP error payload follows the same body rules as a success.
* Chthonios transport failure, authentication failure at the cluster boundary,
  malformed outer JSON, invalid dispatch, an oversized batch or an unusable
  aggregate reply fail the exchange. Validate the batch envelope and count
  before dispatching any item. Inside a valid array, reject invalid individual
  contexts independently. A failed item does not cancel its siblings. Return
  exactly one outcome per input, in input order, even if completions race.
  An empty array yields an empty array. No implicit backend retries, rollback
  or exactly-once promise. A lost reply can follow completed writes.
* Proposed initial per-adapter, per-instance defaults are `max-batch-size: 100`
  and `max-concurrency: 8`. Use a bounded executor and share the in-flight
  backend limit across both paths and simultaneous batches. Bound waiting,
  connection and response time. Map per-item capacity exhaustion to a stable
  failure. Do not create a worker pool per request or block workers waiting for
  work queued to the same pool. Shut down with Camel. Keep the aggregate and
  per-body sizes bounded, including Base64 expansion and transport overhead.
  The builder selects and documents byte limits and timeouts against actual
  transport budgets, including the effect of multiple batch waves on SDK
  deadlines. Test overflows, cancellation and slow backends. Record counts and
  latency per adapter and outcome without payloads, arbitrary URLs or secrets.

## Verification and delivery

1. Test Spring binding from YAML and properties, invalid and colliding declarations,
   client-only use, empty configuration and startup with multiple adapters.
   Inspect actual route IDs, consumers, batch destinations and exclusive reply
   options. Confirm profile changes leave the SDK and wire messages unchanged.
2. Exercise all four examples against local HTTP fixtures, including both
   GraphQL overrides, escaped GitLab paths, Jira query encoding, ServiceNow
   PATCH and Slack application errors. Check fixed origin, header ownership,
   cluster authentication, cross-adapter isolation, disabled redirects,
   credential-free logs and responses, and no accidental backend retry.
3. Verify canonical JSON on raw messages and both SDK entry points. Cover text,
   binary, malformed responses, strict overrides, empty entities, scalar JSON,
   repeated response headers, gzip byte fidelity, decompression bounds
   and heterogeneous out-of-order batches. Use
   barriers to verify limits and absence of head-of-line blocking between
   adapters. Verify partial success of non-idempotent operations.
4. Run actual direct, embedded Artemis including exclusive replies, and cluster
   HTTP round trips. Confirm no cluster secret goes to the backend. Verify an
   independent application with one declaration and `deployment-all` with
   zero and multiple declarations. Run affected Maven reactors and existing
   core, cluster and Document regressions. No real vendor access is required.
5. Publish configuration and SDK examples, address conventions and overrides,
   deployment isolation, secrets and restart guidance, failure and encoding
   contracts and old API migration notes with the implementation.

The builder chooses class factoring, cache or allocation strategy, exact Camel
DSL components, test fixture layout and tuning within these constraints. Changes
to vendor projects, deployment of live instances and migration of the upstream
message gateway are outside this design.
