# Knative CloudEvents restoration implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let Chthonios selectively publish committed changes, issue authorised workflow notifications and consume broker deliveries on a privileged internal topic.

**Architecture:** `bus-knative` supplies the generic binary HTTP transport. `api-iac` owns selection, publication authority, resource conversion and integration hooks. A Route can turn an incoming completion into a local, authorised mutation.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson, Drools 10.0.0 and JUnit Jupiter.

**Spec:** [Approved design](../specs/2026-12-16-knative-restoration-design.md) and [source investigation](../notes/2026-12-16-knative-restoration.md). Read both before execution. The review proposals in the design are approved.

## Global Constraints

- Work only in the Chthonios repository. Baseline design commit `b17df5a`. Preserve unrelated work, especially the separately staged README, Compose changes and local IAC drafts. Use path-limited commits.
- `bus-knative` must build independently of `api-iac`. No Fabric8, Kubernetes proxy, new inbound mapping kind or broker provisioning.
- Binary CloudEvents 1.0, UTF-8 JSON encoded once, one publication ID through forwarding. Distinguish the publication ID, resource ID, correlation ID and cause.
- Delivery is asynchronous and best effort. No replay, delivery window, cross-request deduplication or change to internal topic consumers. No live backend or external broker needed for tests.
- Deployments own connection URLs, secrets and credentials. Use new outbound headers and safe diagnostics. No IAM propagation, execution input or result, Cryptograph-based transport secrets or caller-selected URL.
- `iac.chthonios.org/v1` owns the three new kinds. Supply the API version on every operation. No destination fields on rules, sessions, expressions, predicates or Routes.
- `chthonios.service.iac.publication.mode` defaults to `auto`. Keep `default-connection` for native forwarding separate from `default-destination` for explicit sends under that same prefix.

## Review Focus

- A sender changes header case or repeats a value. Reject ambiguity before local handoff (tasks 1, 2 and 7).
- A binding combines individually permitted terms into a forbidden cross-product. Reject the whole binding (task 3).
- A slow refresh completes after policy invalidation or a leadership change. It cannot reopen an old default (task 4).
- A persisted Event includes a serialised execution context. The native watcher and explicit adapter both refuse it (tasks 5 and 6).
- Preview flags conflict or the caller can publish without reading the destination. The operation cannot send during preview or fail on a second read after sending (task 7).

---

## Execution map

Run in dependency order. Tasks 1–2 deliver a reusable transport. Tasks 3–5 deliver the native path. Tasks 6–8 deliver explicit publication. Task 9 joins the paths. These are checkpoints in one plan because each IAC path shares the same wire contract and publisher.

Use these path prefixes from the repository root. A test file below lives under `BT` or `IT` with the indicated package path. Brace lists enumerate individual files.

```sh
B=bus-knative/src/main/java/org/chthonios/knative
BT=bus-knative/src/test/java/org/chthonios/knative
I=api-iac/src/main/java/org/chthonios/iac
IT=api-iac/src/test/java/org/chthonios/iac
R=api-iac/src/main/resources/org/chthonios/iac
```

| Area | Responsibility |
| --- | --- |
| `B/model`, `B/sdk`, `B/bus`, `B/api`, `B/conf` | Wire data, transport entry point, producers and consumer, HTTP ingress, trusted deployment settings |
| `I/model/core`, `R`, `I/service/controller` | Typed resources, registration, validation and custom verb |
| `I/service/publication`, `I/service/operator` | Matching, immutable snapshots, authority, safe payloads and native watcher |
| `I/sdk`, `I/api`, `I/bus` | Explicit SDK, HTTP and Camel integration |
| `docs/iac` | Reproducible operator guide and examples |

- [ ] Record `git status --short` and `git diff --cached --name-only`. Locate adjacent reference trees from the main checkout. Use local temporary homes, synthetic credentials and ephemeral loopback ports. Keep the existing service running untouched.
- [ ] Verify `mvn -version` reports Java 25. Record baseline results with `mvn -o -pl api-iac -am test`. If dependencies are absent, retry without `-o`. Isolate pre-existing failures.
- [ ] For each task, use the following command with its module and test class names. Verify the named tests actually run by checking the module’s Surefire report. An absent class is acceptable only for the initial red run. A skipped test is never a pass.

```sh
knative_test() {
  mvn -o -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

Each commit step applies only to files listed for that task. Expand exact new filenames before staging. Use `git add -- <files>`, `git diff --cached --check -- <files>` and `git commit -m '<message>' -- <files>`. Do not stage directory trees with other work.

### Task 1 — Send a binary CloudEvent to a configured connection

**Files.** Modify `bus/pom.xml`. Create `bus-knative/pom.xml`, `B/model/Publication.java`, `B/conf/KnativeProperties.java`, `B/sdk/Knative.java`, `B/bus/{BinaryCloudEvents,KnativeProducerRoutes}.java` and `BT/bus/KnativeProducerTest.java`.

**Interfaces.** Consume the existing bus parent and Camel facilities. Produce `Publication(String source, String id, String type, String correlationId, Map<String,String> extensions, JsonNode data)`, `Knative.send(String connection, Publication event)` returning `void` on local acceptance and throwing on failed handoff, and `BinaryCloudEvents.encode(Publication event)` returning `HttpRequest.BodyPublisher` with `headers(Publication event)` returning `Map<String,String>`. Use `tools.jackson.databind.JsonNode`. Give the queue an immutable snapshot.

- [ ] Register `../bus-knative` beside `../bus-ldap` and use the same parent. Include the required core, Camel, web and test dependencies, without the LDAP libraries.
- [ ] Write `preservesWireIdentity` against an ephemeral JDK HTTP server. Assert `assertEquals("p1", captured.getFirst("ce-id"))`, `assertEquals("1.0", captured.getFirst("ce-specversion"))` and `assertEquals(data, mapper.readTree(body))` for an object, escaped string, array and JSON null. Assert no inbound credential, exchange header or duplicate extension survives. Cover unknown connection, duplicate reserved header and queue rejection with `assertEquals(0, posts.get())`.
- [ ] Run `knative_test bus-knative KnativeProducerTest`. Expect missing producer or failed capture.
- [ ] Bind named connections under `chthonios.service.knative.connections`. Resolve credentials only at the HTTP sender. Use a dedicated producer queue and one HTTP POST per accepted item. Disable automatic redirects and redelivery. Build binary headers from the spec allowlist, validate conflicts case-insensitively and never mint a new ID here.
- [ ] Test a blocked HTTP response with a latch. Local handoff returns while the receiver is blocked. A later non-2xx increments the failure counter once. Capture logs and assert the synthetic credential and body are absent.
- [ ] Repeat the command. Expect all producer tests green and no dependency on `api-iac`. Commit `feat(bus): send binary CloudEvents to configured connections`.

### Task 2 — Receive broker deliveries independently

**Files.** Create `B/api/KnativeApi.java`, `B/conf/KnativeIngress.java`, `B/bus/KnativeConsumerRoutes.java` and `BT/api/KnativeReceiverTest.java`. Extend `B/conf/KnativeProperties.java` and `B/bus/BinaryCloudEvents.java`.

**Interfaces.** Reuse `Publication`. Add `BinaryCloudEvents.decode(Map<String,List<String>> headers, byte[] body)` returning `Publication`, `KnativeIngress.verify(String credential, String source)` returning `boolean` and `KnativeApi.receive(HttpServletRequest request)` returning `ResponseEntity<Void>`.

- [ ] Write `acceptsExistingPublication`. With the producer disabled assert `assertEquals(202, response.statusCode())`, `assertEquals(0, response.body().length)` and `assertEquals("p1", delivered.id())`. Two topic subscribers each see the original source and correlation. Neither receives the sender credential. Verify absence of any IAC dependency.
- [ ] Run `knative_test bus-knative KnativeReceiverTest`. Expect missing receiver.
- [ ] Configure a separate opt-in POST path under `chthonios.service.knative.receiver`, default path `/knative/events`. Validate a deployment-provided sender/source grant and a bounded UTF-8 JSON body before enqueueing. Preserve the event’s headers by explicit selection. Map `ce-cid` to the internal correlation header. Fan the dedicated consumer queue out to a privileged topic.
- [ ] Test missing and wrong credentials, untrusted source, malformed JSON, duplicate contract headers, correlation conflicts, exceeded byte limit, unsupported content type and refused queue handoff. Require a non-2xx status and zero deliveries. Test a disabled receiver with a working producer.
- [ ] Repeat `knative_test bus-knative KnativeReceiverTest` and run `mvn -o -pl bus-knative -am test`. Expect green. Commit `feat(bus): receive CloudEvents on a privileged topic`.

### Task 3 — Register publication resources and enforce upper bounds

**Files.** Create `I/model/core/{CloudEventDestination,CloudEventDestinationSpec,ResourcePublicationPolicy,ResourcePublicationPolicySpec,ResourcePublicationPolicyBinding,ResourcePublicationPolicyBindingSpec,DestinationRef}.java`, `I/service/publication/PublicationRules.java`, `I/service/controller/{CloudEventDestination,ResourcePublicationPolicy,ResourcePublicationPolicyBinding}Controller.java`, `R/{aliases,resource-schema}/{cloud-event-destination,resource-publication-policy,resource-publication-policy-binding}.yaml` and `IT/service/publication/PublicationRulesTest.java`. Modify `R/api-group/iac.yaml` and `I/service/ResourceControllerFactory.java`.

**Interfaces.** Consume `ResourceRule`, `ResourceRef` and the registry’s canonical kinds. Produce `DestinationRef(String namespace, String name)`, `PublicationRules.validate(ResourcePublicationPolicy policy, ResourcePublicationPolicyBinding binding)` returning `void` or a validation error, and `PublicationRules.matches(ResourceRule rule, Resource resource, String verb)` returning `boolean`.

- [ ] Load the design’s three YAML documents as text-block fixtures. In `narrowsButNeverWidens` assert `assertDoesNotThrow(() -> rules.validate(policy, orders))`. Assert rejection for Document, wrong namespace, wildcard escape, unbounded names against bounded names and a cross-product of allowed groups and forbidden kinds. Cover create and update.
- [ ] Run `knative_test api-iac PublicationRulesTest`. Expect missing models or validation.
- [ ] Register typed CRUD resources with the existing RBAC, schema and storage chain. Use `GlobalResource` only for the policy. Use the exact field names, list dimensions and policy reference in the approved YAML example. Require qualified destinations and a global policy reference. Reuse the log binding pattern but explicitly support and validate updates because `ResourceLogPolicyBindingController` currently rejects them. Reject missing references, empty restrictions, missing binding rules and any URL or credential field on a destination. Add `publish` only in task 7.
- [ ] Implement containment per complete rule. Each binding rule must fit one policy rule across all dimensions. Treat omitted policy restrictions as unrestricted. Reject a binding that needs to combine pieces of distinct policy rules. Check the binding namespace separately. Ignore logging granularity.
- [ ] Test create, read and update through the real controller chain. Assert the global policy serialises without a namespace and that delegated Orders binding authority cannot edit a policy or destination with the example RBAC grants installed.
- [ ] Repeat `knative_test api-iac PublicationRulesTest`. Expect green. Commit `feat(iac): constrain namespaced publication bindings by global policy`.

### Task 4 — Select destinations from complete, current configuration

**Files.** Create `I/service/publication/{PublicationSettings,PublicationSnapshot,PublicationDirectory}.java`, `I/service/operator/PublicationConfigurationOperator.java` and `IT/service/publication/PublicationDirectoryTest.java`. Modify `I/service/ResourceLocalCache.java` for committed invalidation.

**Interfaces.** Consume task 3 models and `PublicationRules`. Produce `void PublicationDirectory.invalidate()`, `void refresh()`, `resolve(DestinationRef target)` returning a connection name or failing, and `select(Resource resource, String verb)` returning `Map<DestinationRef,String>` of logical destinations to connection names. Represent an automatic connection with an internal key distinct from all stored destinations. Never expose that key through explicit resolution.

- [ ] In `firstAndLastPolicy` assert `assertEquals(Set.of("local"), Set.copyOf(selected.values()))` only for verified-empty `auto` with default connection `local`. Check no default, invalid config, loading, one policy without bindings, matching and overlapping bindings, last-policy deletion, `restricted` and `disabled`. Verify that adding a second destination expands a policy’s valid bindings.
- [ ] Run `knative_test api-iac PublicationDirectoryTest`. Expect missing directory.
- [ ] Load policies, bindings and destinations in one consistent read. In `PublicationConfigurationOperator`, invalidate on all three kinds across versions of the snapshot, including deletion of the last policy. Build an immutable index by exact namespace, API group, kind and verb plus wildcard candidates. Check names at match time. Use `default` for global storage, never inherit to child namespaces. Suppress invalid bindings individually. A failed load cannot become an empty set.
- [ ] Invalidate on committed changes locally and on peers, at startup and leadership change. Use a monotonically increasing generation to discard stale loads. Start with a configurable 30-second refresh and 60-second maximum age measured from load start. Deny native forwarding on invalidation or expiry until successful refresh. Explicit resolution still works in `disabled`.
- [ ] In `staleEmptyReadCannotWin` delay an empty read, install a policy, invalidate, complete the old load and assert `assertTrue(directory.select(statement, "create").isEmpty())`. Test fake-clock expiry, dropped invalidation, removed destination and a tightened policy. Assert repeated matches perform zero repository reads after refresh.
- [ ] Repeat `knative_test api-iac PublicationDirectoryTest`. Expect green. Commit `feat(iac): index publication grants and invalidate stale snapshots`.

### Task 5 — Forward native occurrences safely

**Files.** Modify `api-iac/pom.xml`, `I/Application.java`, `I/conf/IacSecurity.java`, `I/service/ResourceService.java` and `api-iac/src/main/resources/application-default.properties`. Create `I/service/publication/ResourcePublications.java`, `I/service/operator/ResourcePublicationOperator.java`, `IT/service/operator/ResourcePublicationOperatorTest.java`. Extend `IT/service/ResourceServiceChangeTest.java`.

**Interfaces.** Consume `PublicationDirectory.select` and `Knative.send`. Produce `ResourcePublications.nativeType(String apiVersion, String kind)` returning `String`, `safeData(Object content)` returning `JsonNode` or throwing on unsafe content, and `nativeEvent(Resource resource, Map<String,Object> headers)` returning `Publication`. Use `ResourcePublicationOperator.process(Exchange exchange)` for the full native verb.

- [ ] In `forwardsCommittedOccurrence` assert `assertEquals("org.chthonios.iac.v1.Event", sent.type())` and `assertEquals(topicId, sent.id())` across two matched destinations. Check update, delete snapshot, patch, an unchanged-revision `Producer.send` and a global kind. Verify zero posts for get/list, unchanged updates and patches, previews, rollback and destination `publish`.
- [ ] Run `knative_test api-iac ResourcePublicationOperatorTest,ResourceServiceChangeTest`. Expect missing watcher.
- [ ] Replace the commented bus dependency with `bus-knative`. Include `org.chthonios.knative` in IAC’s explicit component scan. Verify the deployment bundle discovers beans once. In the IAC-only application a blank API prefix matches all requests. Give only the enabled receiver’s exact POST path a separate filter chain before the IAC catch-all. Require receiver verification and reject path collisions with existing operations. Test that an ingress credential cannot invoke IAC. Remove the dormant producer-to-consumer shortcut. Bind the existing `chthonios.service.iac.knative.producer.source` explicitly in tests. Keep unconfigured startup inert.
- [ ] Build outbound data from the native resource alone. Reject embedded execution and IAM data before and after JSON conversion. Test a persisted `Event.withContext(ctx)` and the equivalent map. Allow harmless domain context. Preserve the topic resource ID header separately because `Resource.id` is ignored in JSON. Omit absent namespace fields. Check every optional header against the approved contract.
- [ ] Follow `AbstractLeaderElectedResourceEventWatcher` for shared-topic ownership. Override its API-version filter and fixed verb dispatch locally to handle qualified kinds and arbitrary custom verbs. Keep the isolated processor. Prevent full-exchange logging. Refresh on leadership acquisition. Preserve post-commit ordering and use revision value equality at the mutation source for no-op updates and patches. Keep custom action notifications independent of revision changes.
- [ ] Repeat `knative_test api-iac ResourcePublicationOperatorTest,ResourceServiceChangeTest`. Verify one failure cannot suppress another target or affect the local write. Confirm the ordinary operator still receives changes in disabled mode. Commit `feat(iac): forward eligible native occurrences after commit`.

### Task 6 — Authorise explicit publication through one adapter

**Files.** Create `I/sdk/ResourceKnativeEvent.java`, `I/service/publication/{ExplicitPublisher,PublicationReceipt}.java` and `IT/sdk/ResourceKnativeEventTest.java`. Extend `I/service/publication/ResourcePublications.java`.

**Interfaces.** Consume `PublicationDirectory.resolve`, `ResourceAuthenticator.authenticateResource`, `ResourcePublications.safeData` and `Knative.send`. Produce `PublicationReceipt(String id, String correlationId)` and `ExplicitPublisher.publish(DestinationRef target, String source, String type, String verb, String cause, Object data)` returning `PublicationReceipt`. Supply `validate` with the same parameters returning `void` for preview. Expose these `void` methods on the Spring adapter.

```java
sendCloudEvent(String source, String type, ResourceEventContext ctx)
sendCloudEvent(String source, String type, ResourceEventContext ctx, Object content)
sendCloudEventTo(String destination, String source, String type, ResourceEventContext ctx, Object content)
```

- [ ] Write `defaultAndNamedAreIndependent`. Give the default and the named destination different connections and send the same workflow type. Assert `assertNotEquals(ctx.id, sent.id())`, `assertEquals(ctx.id, sent.extensions().get("x-chth-causation-id"))` and `assertEquals(mapper.valueToTree(ctx.resource), sent.data())` for the context-only call. Test explicit JSON and preserved correlation.
- [ ] Run `knative_test api-iac ResourceKnativeEventTest`. Expect missing adapter.
- [ ] Resolve either the explicit default or a qualified `namespace/name`. Validate the executing principal for `publish` on that exact target using the existing scope and RBAC checks. Use the trusted execution context already established by IAC. Never take identity from caller-supplied message content. Validate source, nonempty type and payload. Reject reserved native types for every registered group/version/kind. Use the actual triggering verb and only a verified same-source cause. Treat the native type catalogue as dynamic so a newly registered kind acquires the same protection.
- [ ] Assign a new ID once per accepted call. Inherit or generate correlation. Hand off to the generic producer exactly once. Ensure preview performs no handoff or ID allocation. Prove an invalid default, forbidden target, wrong source, copied execution context or reserved type cannot fall back. Assert authorised sends work with native forwarding disabled.
- [ ] Repeat `knative_test api-iac ResourceKnativeEventTest`. Expect green. Commit `feat(iac): authorise default and targeted workflow publications`.

### Task 7 — Expose the destination custom verb

**Files.** Modify `R/api-group/iac.yaml`, `I/service/ResourceControllerFactory.java`, `I/service/controller/CloudEventDestinationController.java`, `I/service/ResourceService.java`, `I/api/{ResourceApi,AbstractResourceApi}.java`, `I/bus/ResourceRoutes.java` and `I/sdk/Resources.java`. Create `I/service/publication/PublishRequest.java` and `IT/api/DestinationPublishTest.java`.

**Interfaces.** Consume task 6 `publish` and `validate`. Use `PublishRequest(String type, String verb, JsonNode data, boolean dryRun)` as the internal operation input. Preserve `Object execute(String namespace, String name, String verb, Object context)` and the existing public SDK signature. The HTTP result is a `PublicationReceipt` or a preview.

- [ ] In `publishesWithoutDestinationRead` use the approved HTTP example. Give the authenticated principal `publish` and deny `get`. Assert `assertEquals(202, reply.statusCode())`, `assertEquals(sent.id(), receipt.id())` and `assertEquals(1, posts.get())` after draining. Check equivalent SDK and Camel operations with the same grants.
- [ ] Run `knative_test api-iac DestinationPublishTest`. Expect unsupported verb or missing controller behaviour.
- [ ] Register `publish` and retain the normal RBAC chain. Resolve the effective operation before parsing. Reject conflicting operation selectors. Preserve the raw JSON value through the destination-specific path, including quoted strings, null, arrays and objects containing `headers` and `body`. Keep `ce-type` and optional `ce-verb` separate from `x-chth-iac-verb`. Prevent global forwarding changes.
- [ ] Perform authorised resolution inside the controller. Use an internal destination lookup for the normal local notification, avoiding a second client `get`. Keep the local notification free of execution input and result. Pass a safe preview through `validate` if any of `dryRun`, `drRun` or `x-chth-iac-dry-run` requests it. Reject malformed or ambiguous metadata. Preview returns HTTP 200 with `{"dryRun":true}`, without a receipt or notification.
- [ ] Use the configured source. Return 202 only on successful local handoff. Test denied, unresolved and queue-full requests, repeated headers and conflicting preview flags. Assert zero sends for each rejection and preview. Verify unrelated custom verbs retain existing HTTP behaviour.
- [ ] Repeat `knative_test api-iac DestinationPublishTest`. Expect green. Commit `feat(iac): expose publish on CloudEventDestination`.

### Task 8 — Restore the rule and route integration points

**Files.** Modify `I/service/controller/{RuleSetController,RuleSetCompiler,CustomResourceAdviceController}.java`, `I/service/operator/RuleSessionExecutionOperator.java`, `I/bus/{ExpressionRoutes,PredicateRoutes}.java` and `I/sdk/ResourceKnativeEvent.java`. Create `IT/core/KnativeHooksTest.java`.

**Interfaces.** Use task 6’s public adapter. Expose `org.chthonios.iac.sdk.ResourceKnativeEvent knative` and `String cloudEventSource` through KIE globals, expression and predicate exchange properties, and the adapter as the Camel registry bean `knative`.

- [ ] Write `firesThroughEveryHook` as a parameterised test. Exercise standalone RuleSet, RuleSession, inline advice, referenced advice, expression, predicate and dynamic Route. Assert `assertEquals(1, accepted.size())` for each authorised invocation and `assertTrue(accepted.isEmpty())` after a denied call in a fresh fixture. Exercise both method names.
- [ ] Run `knative_test api-iac KnativeHooksTest`. Expect missing global, missing property or failed invocation.
- [ ] Match generated DRL declarations to the injected runtime type in all KIE paths. Bind globals only when declared. Supply the same bean to evaluated expressions, predicates and a Route loaded by `RouteOperator`. Keep existing source properties and the current local principal. Verify successive executions cannot reuse a previous caller’s permission.
- [ ] Compile and fire the reduced Launch 2 call from the source investigation. Exercise context-only and explicit-content overloads. Validate ordinary rules without any connection configured.
- [ ] Run `knative_test api-iac KnativeHooksTest,RuleSetTests,CustomResourceAdviceControllerTest`. Expect green. Commit `feat(iac): restore CloudEvent hooks across rules and routes`.

### Task 9 — Rehearse the complete handoff and document deployment

**Files.** Create `IT/core/ReviewPublicationTest.java`, `api-iac/src/test/resources/knative/{review,restricted-rbac}.yaml` and `docs/iac/knative.md`. Reconcile `docs/iac/{how-to,resource-reference,controllers-and-operators}.md` with the tested examples where tracked. The original checkout has untracked drafts of these three files. Keep their proposed edits as a short reconciliation section in `knative.md` if they remain untracked. Preserve the drafts.

**Interfaces.** Consume the approved binary HTTP contract and task 2 inbound topic. Drive the public API and existing Route and RuleSession resources. No new production interface.

- [ ] Create `reviewSurvivesDroppedDelivery` using the in-memory service and two local endpoints, one a direct capture server and the other a broker-shaped forwarder. Assert `assertEquals("Pending", stateAfterDrop)`, `assertEquals("Completed", finalState)` and `assertEquals(1, completionWrites.get())` after a repeat delivery.
- [ ] Run `knative_test api-iac ReviewPublicationTest`. Expect failure until the workflow resources and grants are installed.
- [ ] Add a rule that marks a test Statement pending and a second rule that sends the committed revision. Verify one native Event, one Statement notification and a distinct explicit review with matching cause and correlation. Compare wire data with `../chthonios-context-agents-server/docs/agent-dispatch.md`. Keep the adjacent checkout read-only. Test the direct path and the broker path without requiring agent execution.
- [ ] Consume `review.completed` on a privileged Route. Verify review identity and pending state before a conditional annotation under a provisioned local service principal. Test missing authority, expired review, repeat completion and dropped notification. A local RuleSession observes the committed result. Verify receipt alone creates no resource and no outbound echo.
- [ ] Include restricted grants for global policy, destination, binding, Route and RBAC administration, plus a separate publish grant. Document local connection setup, queue/topic privileges, receiver trust, snapshot expiry, best-effort responses, safe Event creation and the distinction between `resourceService.withContext(ctx)` and embedding a context in an Event.
- [ ] Repeat `knative_test api-iac ReviewPublicationTest`. Exercise master-enabled shared-topic ownership and standalone delivery using isolated fixtures. Verify a single active subscription across two candidates and a fresh configuration load on takeover. Inspect the combined application for a receiver path collision with the IAC security chain and verify broker credentials only authenticate ingress.
- [ ] Run `mvn -o -pl bus-knative,api-iac,deployment-all -am test` and `git diff --check`. Require all new tests to execute, zero new failures, no leaked listeners and no whitespace errors. Record any baseline exceptions with exact failing tests. Commit `test(iac): demonstrate review completion over direct HTTP and broker delivery`.

## Execution review

Review the plan in the downstream session. I recommend subagent-driven execution with independent checks after each task because the same disclosure and authority rules must hold at several separate entry points. Native execution in that session is also possible, with one independent review after the integrated suite passes.

The planning defaults are a configurable `/knative/events` receiver path, a 30-second refresh, a 60-second maximum snapshot age and a 200 response to a successful preview. A missed configuration notification can leave earlier permissions effective until refresh or expiry. Review this interval against deployment requirements before enabling production delivery.

## Downstream session prompt

> Work in the Chthonios server repository. Read `docs/superpowers/plans/2026-12-16-knative-restoration.md` and the linked approved design and investigation. Use the execution approach selected by the user. If none is recorded, review the plan and agree the execution approach before coding. Check the current tree and baseline tests, then execute the plan in order using Superpowers. Preserve unrelated changes. Use only isolated test services. Report commits, tests, unresolved risks and the minimal direct and broker examples. Leave the agent server, toolkit and original bus unchanged.
