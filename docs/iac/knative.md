# CloudEvents

IAC can send resource changes to other systems as CloudEvents, and receive CloudEvents from them.

- A **native publication** reports a committed resource change. Policies choose which.
- An **explicit publication** asks another system to do something. A rule or a caller sends it.
- The **receiver** puts an incoming CloudEvent on a topic. Your own route decides what to do with it.

**Delivery is asynchronous and best effort, and a message can be lost.** Record unfinished work in a resource, so that you can
find it. [CloudEvents reference](knative-reference.md) has the modes, headers, replies and limits.

- [Configure a deployment](#configure-a-deployment)
- [Publish an event](#publish-an-event)
- [Receive an event](#receive-an-event)
- [Send from rules](#send-from-rules)
- [Add CloudEvents to an existing server](#add-cloudevents-to-an-existing-server)

## Configure a deployment

Start with `restricted` and no automatic feed. A local example assuming two HTTP endpoints follows.
Supply the complete Authorization values via deployment secrets. Keep URLs and credentials out
of IAC resources, Cryptographs and log output. Use HTTPS for anything beyond your own machine.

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

## Publish an event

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

## Receive an event

This reply goes to the receiver path configured above. It reports that a review is finished.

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

An empty 202 confirms local ingress acceptance. 

The receiver creates no resource. Add a `Route` that reads the topic, checks the event and makes the change.

## Send from rules

- **Authority.** Use `resourceService.withContext($ctx)` for local authority. Use `annotate`
  or a checked revision update and wait for the committed notification before sending. Never
  persist the execution context with `Event.withContext($ctx)`. A safe Event can record a
  reviewed domain reference instead.

  ```java
  Event request = Event.normal("ReviewRequested").withContext(Map.of("statement", "ledger-dependency"));
  request.setMetadata(new ResourceMetadata("request", "orders"));
  resourceService.withContext($ctx).create(request);
  ```

- **Sending.** `knative.sendCloudEvent(cloudEventSource,
  type, $ctx)` extracts the resource. Its four-argument form accepts explicit content.
  `knative.sendCloudEventTo("orders/workflow", cloudEventSource, type, $ctx, content)` selects
  the named destination. Keep defaults out of rule, expression, predicate and Route resources.
- **Where `knative` is available.** The compiler binds `knative` and `cloudEventSource` for rules.
  Expressions and predicates get the same exchange properties. Routes can look up `knative`
  in the registry. The publisher checks the executing principal and rejects ambiguous rule
  origins. Unsafe bodies containing execution context or IAM details, even serialised, suppress
  a native occurrence or fail an explicit call. Stored data remains unchanged. This guard
  cannot establish that arbitrary application fields are safe to disclose.

## Add CloudEvents to an existing server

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
that selects them. Sessions reload when a rule set changes.
