# Send and receive CloudEvents with IAC

Use a **native publication** to report a committed resource change. Use an **explicit publication**
to ask a participant to do something. A broker can post a reply to a third, independent interface.
Only a trusted integration can turn that delivery into a local change. Delivery is asynchronous and
best effort throughout. Keep outstanding work in IAC resources so that an operator can discover it
after a dropped message.

## Run the review rehearsal

From the repository root, use Java 25 and Maven with the project dependencies available.

```sh
mvn -o -pl api-iac -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=ReviewPublicationTest test
mvn -o -pl deployment-all -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=StandaloneReceiverTest,StandaloneRealmsTest test
```

[ReviewPublicationTest](../../api-iac/src/test/java/org/chthonios/iac/core/ReviewPublicationTest.java)
starts the in-memory service, a direct HTTP capture endpoint and a forwarding HTTP server on
loopback. It installs [restricted-rbac.yaml](../../api-iac/src/test/resources/knative/restricted-rbac.yaml)
then [review.yaml](../../api-iac/src/test/resources/knative/review.yaml) one YAML document at a
time via `POST /resources` relative to the IAC base. The combined application uses `/iac` as that base.
The fixture uses synthetic token checks, a local service principal, a test Camel processor named
`finishReview` and a Spring queue named `observedReviews`. The latter two are examples of
deployment code. Supply your own implementations before installing these resources outside the
test. No agent process, external broker or Kubernetes cluster is required for the rehearsal.

1. The author creates `iac.chthonios.org/v1` Event `orders/request`. The direct endpoint receives
   `org.chthonios.iac.v1.Event`. A RuleSession reads the Ready Statement and writes Pending with
   the Event publication ID as the review ID, a five-minute expiry and the expected new revision.
2. The committed `context.chthonios.org/v1` Statement update goes directly to the audit endpoint
   as `org.chthonios.context.v1.Statement`. A second rule matches **that Pending revision** and sends
   the same Statement through the broker as `org.chthonios.context.evidence.review`. It keeps the
   correlation, assigns a fresh ID and names the native update as its cause. A later edit while
   Pending emits an ordinary native update without another review request.
3. The forwarder drops the first completion after accepting it. To see outstanding work, read
   `GET /namespaces/orders/Statement/ledger-dependency?apiVersion=context.chthonios.org/v1`
   with local read authority. Inspect `metadata.annotations.reviewState`, `reviewId` and `expires`.
   Reconcile with the participant before deliberately issuing a new request. There is no replay.
4. A later delivery reaches a Route. Its local handler checks the source, type, matching review ID,
   Pending state and locally stored expiry. It edits the annotation on the revision it read and
   submits that revision to `ResourceService.update`. On a conflict read and check again before
   deciding whether to write. A blind `annotate` would reload and could change a different review.
   Missing or denied authority and expired or mismatched reviews cause no write. The successful
   commit produces one native update and the RuleSession observes Completed. A sequential repeat
   then sees the closed review and makes no change. This handler reads and writes separately.
   If completions can overlap, serialise them per Statement or use an atomic conditional write
   that checks the pending review ID and revision.

A second test uses two Camel master candidates with a temporary file lock and a shared in-process
Artemis topic. It counts subscriptions and checks fresh routing on takeover. It substitutes an
empty configuration table and captures the handoff to the sender. The combined deployment tests
exercise both an inert transport and an enabled receiver alongside the IAC and IAM HTTP paths.

## Configure a deployment

Start with `restricted` and no automatic feed. A local example assuming two HTTP endpoints follows.
Supply the complete Authorization values via deployment secrets. Keep URLs and credentials out
of IAC resources, Cryptographs and log output. Use HTTPS outside the loopback rehearsal.

```properties
chthonios.service.iac.knative.producer.source=urn:orders
chthonios.service.iac.publication.mode=restricted
chthonios.service.iac.publication.default-destination=orders/workflow
chthonios.service.knative.connections.direct.url=http://127.0.0.1:9101/events
chthonios.service.knative.connections.direct.authorization=${AUDIT_AUTHORIZATION}
chthonios.service.knative.connections.broker.url=http://127.0.0.1:9102/ingress
chthonios.service.knative.connections.broker.authorization=${BROKER_AUTHORIZATION}
chthonios.service.knative.receiver.enabled=true
chthonios.service.knative.receiver.path=/knative/events
chthonios.service.knative.receiver.grants[0].source=urn:reviewer
chthonios.service.knative.receiver.grants[0].authorization=${TRIGGER_AUTHORIZATION}
```

Omit receiver settings for send-only deployments. Omit connections for receive-only deployments.
Without a producer source the native watcher stays off and explicit publication fails. A connection
alone selects nothing. Start with the receiver disabled until its trust mapping and topic access are
ready. The receiver path is relative to the servlet context. Choose a literal path which cannot
match another POST handler, including wildcard handlers. The combined application checks for
collisions at startup.

### Upgrade an existing server

The [primer](../../api-iac/src/main/java/org/chthonios/iac/conf/ResourceInitialiser.java) skips a
database containing the root `chthonios` Cryptograph. Preserve it. Back up current definitions and
use an authorised administrator to merge the three v1 entries from
[api-group/iac.yaml](../../api-iac/src/main/resources/org/chthonios/iac/api-group/iac.yaml) into
the existing `iac.chthonios.org` ApiGroup, preserving any site additions. Include `publish` on
CloudEventDestination. Under
[the primer directory](../../api-iac/src/main/resources/org/chthonios/iac), apply **all documents**
from the following files in `resource-schema/`, then their counterparts in `aliases/`.

- `cloud-event-destination.yaml`
- `resource-publication-policy.yaml`
- `resource-publication-policy-binding.yaml`

Check that the base and update schemas for each kind and the destination publish schema are
present. Use `apiVersion: iac.chthonios.org/v1` in each document and supply the API version
on reads, deletes and custom verbs. Install access rules before exposing the new operations.
Apply destinations first, then policies, then bindings. Create RuleSets before the RuleSession
that selects them. Reload the session after changing its selected rules.

## Limit what leaves the service

| `chthonios.service.iac.publication.mode` | Verified absence of policies | Policies present |
| --- | --- | --- |
| `restricted` | No forwarding | Matching bindings only |
| `auto` (default) | Only the named `chthonios.service.iac.publication.default-connection` | Matching bindings only |
| `disabled` | No forwarding | No forwarding |

An automatic connection such as `direct` must be trusted with the entire eligible feed.
The first global policy closes this path server-wide. Removing the last one can reopen it only
after a successful read with no outstanding bindings or invalid configuration. A missing default,
a failed match or unresolved reference never chooses another target. Internal operators continue
in every mode. Explicit calls use separate authority and the independent `default-destination`.

- A namespaced **CloudEventDestination** maps `spec.connectionRef` to one deployment connection.
- A global **ResourcePublicationPolicy** names every recipient as a namespace/name pair. Obtain
  approval for the **whole selected resource**, including metadata, annotations and spec, for
  each destination and downstream subscriber. Native selection makes this disclosure decision
  without rechecking a recipient's IAC read grants. Separate policies when recipients differ.
  Omitted `namespaces` or `rules` leaves that dimension unrestricted. An empty restriction is invalid.
- A namespaced **ResourcePublicationPolicyBinding** delegates selection under one policy for
  exactly its namespace. Protect `default`, which also selects global kinds. Every binding rule
  must fit one complete policy rule across API groups, canonical kinds, verbs and optional names.
  Split rules to avoid unapproved combinations. A whole `*` matches all values. Omitted or empty
  `resourceNames` matches every name. An invalid or unresolved binding loses all its sends.
  Valid grants combine once per logical destination per occurrence.

The watcher consumes native create, update, patch, delete and custom-action notifications.
Reads, no-op changes, rollbacks, previews and the destination `publish` notification do not
produce this traffic. A custom action can be meaningful even at an unchanged revision. A
committed configuration change invalidates the local snapshot. Peers consume change events.
The directory also reloads at startup, on leadership change and every `refresh-interval` (30s
by default). A missed invalidation can leave old selection in use until refresh or `max-age`
(60s by default). Both settings are under `chthonios.service.iac.publication`. Invalidated,
expired or unavailable snapshots suspend selection. An already queued send can still arrive.

### Protect administration and delegated access

Existing [IAC access checks](../service-authentication.md) leave unmatched operations open
after scope checks. Publication mode installs no RBAC. The rehearsal's global platform role
matches every operation, including policy, destination, binding, Route, executable code and
RBAC changes. Its default-namespace binding is server-wide. **Use only in an isolated test as
written.** The name `platform` must map to a trusted administrator before applying such a role.
Audit other grants too, since a matching grant can still permit access.

The generic `move` operation is unavailable for CloudEventDestination, ResourcePublicationPolicy
and ResourcePublicationPolicyBinding. To rename or relocate one, use authorised CRUD operations.
Create the replacement, update references and then delete the old resource. Check the effective
grants during the transition, especially when adding recipients or removing the last global policy.

The delegate can manage Orders bindings and check that the namespace exists. The author can
create the request Event and separately has `publish` on `orders/workflow`. This grants the
ability to disclose arbitrary accepted JSON to that target. Limit it independently of both
destination reads and native export consent. The author and `client:completion` have get and
update for the one Statement. Existing RBAC grants access to the whole resource, including every
annotation. Account for inherited grants to child namespaces when designing your roles.

Provision the completion client locally with the IAC audience, `iac:write` and only the
required RoleBindings. Use verified, current service identity in a scoped handler, clear it
on exit and decline work if it is unavailable. The rehearsal injects test authentication
details. Never construct real authority from a payload, a CloudEvent header or broker credentials.

### Restrict queues and topics

The receiver accepts only a configured full Authorization value paired with the exact
`ce-source`. Empty grants deny all. Use separate credentials for the broker, its trigger,
direct destinations and IAC. Validate the broker's ability to assert each source. The ingress
credential authenticates only that delivery. A successful POST places the UTF-8 JSON and selected
headers on the local consumer queue. Receipt alone creates no resource and causes no echo.

- The default receiver topic is
  `seda:PRIVILEGED.TOPIC.KNATIVE.V1?multipleConsumers=true&discardIfNoConsumers=true`.
  For a shared broker set `chthonios.service.knative.receiver.topic=jms:topic:PRIVILEGED.TOPIC.KNATIVE.V1`
  and match the consuming Route URI. Only trusted receiver services may publish to this topic.
  Restrict subscriptions to approved integrations. Every subscriber can see the whole feed.
- Restrict both writing and reading `PRIVILEGED.TOPIC.SERVICE.IAC.V1.EVENT` and the
  `PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1*` queues to trusted service components. They can carry
  local authority. Keep these separate from inbound CloudEvents. Restrict who can install
  Routes, Producers, scripts or rules with access to in-process endpoints or the registry.
- Use `chthonios.camel.master.enabled=false` for a standalone local native topic. On a shared
  native topic run with master enabled, a working cluster service and the same IAC application
  ID on each candidate. Only the elected watcher forwards. Election does not deduplicate
  messages handled by your own consuming Routes.

## Publish or receive a binary CloudEvent

For a service-authorised explicit call use the following path relative to the IAC base.
Send a single JSON value in the body. The agent contract requires a complete native resource
and originating verb. Ordinary business consumers may use other JSON values.

```http
POST /namespaces/orders/CloudEventDestination/workflow/publish?apiVersion=iac.chthonios.org/v1&dryRun=true
Authorization: Bearer <IAC token>
Content-Type: application/json
ce-type: org.chthonios.context.evidence.review
ce-verb: update

{"apiVersion":"context.chthonios.org/v1","kind":"Statement","metadata":{"name":"ledger-dependency","namespace":"orders"},"spec":{"subject":"ledger"}}
```

Preview returns 200 with `{"dryRun":true}`. A true `dryRun`, legacy `drRun` or
`x-chth-iac-dry-run` wins over false flags. Remove the preview flag to request delivery.
`ce-type` is required. Registered native types are reserved. The service supplies the source,
publication ID, URL and connection credentials. A 202 with `{"id":"…","correlationId":"…"}`
confirms local queue acceptance only. A failed handoff has no receipt.

A `RuleSet` `fire` preview also honours these flags. Rules still run. Nested resource changes
through ResourceService remain previews and workflow publications validate authority, content
and destination without allocating publication IDs or sending. Keep other rule side effects,
such as independent HTTP calls, out of previews.

On the wire, use CloudEvents 1.0 binary headers `ce-specversion`, `ce-source`, `ce-id` and
`ce-type` with one UTF-8 JSON body. Keep `ce-cid` and `x-chth-correlation-id` equal. For a native
change preserve the topic ID through fan-out, separate from `x-chth-iac-event-resource-id`.
Global resources omit the namespace in both body and headers. A same-source workflow triggered
by a native event uses `x-chth-causation-id` for that event's ID. Keep credentials per hop.

An example reply to the deployment path uses the outstanding review ID from the Statement.

```http
POST /knative/events
Authorization: Bearer <trigger token>
Content-Type: application/json
ce-specversion: 1.0
ce-source: urn:reviewer
ce-type: review.completed
ce-id: completion-1
ce-cid: review-trace

{"reviewId":"<outstanding review ID>"}
```

An empty 202 confirms local ingress acceptance. Rejects include ambiguous headers or malformed
JSON (400), invalid sender/source (403), excess input (413, `receiver.max-bytes` defaults to
1048576), content encoding (415) and unavailable local queue (503). The review can stay
Pending if there are no subscribers, a queue loses the message or HTTP delivery fails later.
Each local SEDA handoff queue holds 1000 items. HTTP delivery has a five-second connect
timeout and 15-second request timeout, with no redirect following or durable retry.
Record accepted IDs separately from
`KnativeProducerRoutes.failureCount()` for subsequent HTTP failures,
`ResourcePublicationOperator.failureCount()` for native conversion or handoff failures and
`ResourcePublications.rejectionCount()` for refused bodies. Avoid payload, token and URL logging.

## Reconcile the local IAC drafts

- **How-to.** Use `resourceService.withContext($ctx)` for local authority. Use `annotate`
  or a checked revision update and wait for the committed notification before sending. Never
  persist the execution context with `Event.withContext($ctx)`. A safe Event can record a
  reviewed domain reference instead.

  ```java
  Event request = Event.normal("ReviewRequested").withContext(Map.of("statement", "ledger-dependency"));
  request.setMetadata(new ResourceMetadata("request", "orders"));
  resourceService.withContext($ctx).create(request);
  ```

- **Resource reference.** Include the three v1 kinds above. `knative.sendCloudEvent(cloudEventSource,
  type, $ctx)` extracts the resource. Its four-argument form accepts explicit content.
  `knative.sendCloudEventTo("orders/workflow", cloudEventSource, type, $ctx, content)` selects
  the named destination. Keep defaults out of rule, expression, predicate and Route resources.
- **Controllers and operators.** The compiler binds `knative` and `cloudEventSource` for rules.
  Expressions and predicates get the same exchange properties. Routes can look up `knative`
  in the registry. The publisher checks the executing principal and rejects ambiguous rule
  origins. Unsafe bodies containing execution context or IAM details, even serialised, suppress
  a native occurrence or fail an explicit call. Stored data remains unchanged. This guard
  cannot establish that arbitrary application fields are safe to disclose.
