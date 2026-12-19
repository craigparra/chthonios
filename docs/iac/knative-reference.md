# CloudEvents reference

Publication modes and policies, access, headers, replies and limits. [CloudEvents](knative.md) shows how to set it up.

- [Publication modes and policies](#publication-modes-and-policies)
- [Access](#access)
- [Queues and topics](#queues-and-topics)
- [Headers](#headers)
- [Replies and limits](#replies-and-limits)
- [The review test](#the-review-test)

## Publication modes and policies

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

## Access

Existing [IAC access checks](../iam/iac-access.md) leave unmatched operations open
after scope checks. Publication mode installs no RBAC. The [review test](#the-review-test)'s global platform role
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

## Queues and topics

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

## Headers

On the wire, use CloudEvents 1.0 binary headers `ce-specversion`, `ce-source`, `ce-id` and
`ce-type` with one UTF-8 JSON body. Keep `ce-cid` and `x-chth-correlation-id` equal. For a native
change preserve the topic ID through fan-out, separate from `x-chth-iac-event-resource-id`.
Global resources omit the namespace in both body and headers. A same-source workflow triggered
by a native event uses `x-chth-causation-id` for that event's ID. Keep credentials per hop.

## Replies and limits

Rejects include ambiguous headers or malformed
JSON (400), invalid sender/source (403), excess input (413, `receiver.max-bytes` defaults to
1048576), content encoding (415) and unavailable local queue (503). The review can stay
Pending if there are no subscribers, a queue loses the message or HTTP delivery fails later.
Each local SEDA handoff queue holds 1000 items. HTTP delivery has a five-second connect
timeout and 15-second request timeout, with no redirect following or durable retry.
Record accepted IDs separately from
`KnativeProducerRoutes.failureCount()` for subsequent HTTP failures,
`ResourcePublicationOperator.failureCount()` for native conversion or handoff failures and
`ResourcePublications.rejectionCount()` for refused bodies. Avoid payload, token and URL logging.

## The review test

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
   Reconcile with the participant before issuing a new request. There is no replay.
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
