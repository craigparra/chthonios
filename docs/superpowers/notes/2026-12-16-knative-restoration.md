# Restoring CloudEvents in Chthonios

**Source investigation for the next session · 16 December 2026**
This note records what survived the port and what the agent listener expects. See the [restoration design](../specs/2026-12-16-knative-restoration-design.md) for the contract and proposed implementation choices. No implementation is authorised by this note.

## Agreed module boundary

Restore the Knative transport as a separate `bus-knative` module. Chthonios services can use it independently of Integration as Code. Keep resource-specific knowledge and the rule and route integration in `api-iac`. The agent server remains an independent HTTP consumer.

The original `bus-kubernetes` also carried Fabric8 support for Kubernetes operations and watches. Leave that work and the removed Kubernetes proxy repository out of this restoration. Consumers needing Kubernetes resources call the Kubernetes APIs directly. Embedding the transport in IAC would prevent other services using it independently.

## Native publication selection

Use declarative publication policies and bindings in IAC to select native changes for external delivery. Keep this separate from the internal topic used by operators and from agent subscriptions at the destination. Avoid sending to unknown destinations. Preserve the removal of routine get and list notifications in `ac1e218`. Listing a collection once used to produce an event per resource. The current mutation feed also includes patch and delete.

### Agreed native publication modes

Set `chthonios.service.iac.publication.mode` independently of policy resources. This switch governs external forwarding of native IAC changes. Internal operators keep receiving the resource topic in every mode.

| Mode | Behaviour |
| --- | --- |
| `auto` (default) | With a verified empty policy set, forward eligible mutations only to the single configured default connection. The first policy anywhere in the server context closes automatic forwarding everywhere. Deleting the last policy restores the open behaviour once the empty configuration is verified. |
| `restricted` (recommended for production) | Require a matching policy and binding from startup. Removing the last policy stops forwarding. |
| `disabled` | Do not forward native changes externally. |

Without a configured destination, send nothing. Invalid, unavailable or still-loading configuration never counts as a verified empty set. In policy-controlled operation, a policy alone grants nothing. Matching bindings grant permission cumulatively. The server-wide switch differs from [RBAC](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceAuthenticator.java), which checks applicable rules for the operation and namespace.

### Agreed destination boundary

Deployment configuration owns trusted transport connections, including endpoint and authentication configuration. A declarative destination identifies a logical target by referring to a named connection. Keep secrets and credential selection outside Chthonios resources. Do not use Cryptographs for publication or transport credentials. Their existing RBAC use is unchanged.

### Agreed policy authority and scope

| Resource | Scope | Responsibility |
| --- | --- | --- |
| `ResourcePublicationPolicy` | Global, following `ResourceIndexPolicy` | Platform administrators select destinations and set optional upper bounds on namespaces, API groups, kinds and verbs. |
| `ResourcePublicationPolicyBinding` | Namespaced, following `ResourceLogPolicyBinding` | Delegated administrators select local resource changes and reference a global policy. |
| `CloudEventDestination` | Namespaced | Identify a logical target and refer to a deployment connection. |

Use existing RBAC to govern administration of all three. Creating the first global policy or deleting the last one changes forwarding across the server in `auto`. Creating or removing a binding has no effect on that switch. Keep namespaced policy definitions out of this design so a local binding administrator cannot switch the server between modes.

Bindings may only narrow a policy. Use the existing `ResourceRule` vocabulary. Reject a binding requesting Document when the policy permits only Event and Statement. Omitted policy restrictions allow a destination-only policy. Recheck bindings when the policy changes.

Resource scope alone grants no protection. Since unmatched operations are open under existing RBAC, include an example protecting global policy writes and changes to the destinations they reference. Verify that a delegated binding writer cannot redirect an approved destination or change global policies under those rules.

### Agreed default for automatic publication

In `auto` with no policies, `chthonios.service.iac.publication.default-connection` names one deployment connection. This works without creating IAC resources. If the default is absent or unresolved, send nothing, even if other connections exist. Adding a connection never grants it the feed.

Once policies exist, only matching bindings select destinations. The default connection receives no implicit copy and never serves as fallback for an unmatched or invalid binding. Fan-out requires explicit policy selection or downstream broker routing.

### Agreed explicit publication API and authority

The publisher owns destination resolution, authorisation and transport. Rules, RuleSets, RuleSessions, Routes, Expressions and Predicates can call the injected publisher. Their resource definitions acquire no destination fields or defaults. Keep the existing globals and exchange properties as the integration points.

| IAC call | Destination |
| --- | --- |
| `knative.sendCloudEvent(source, type, ctx, resource)` | Use the deployment-configured default for explicit sends. Preserve the existing call shape. |
| `knative.sendCloudEventTo(destination, source, type, ctx, resource)` | Resolve only the named logical destination. |

The CloudEvent type describes what occurred. It never selects the transport destination. A downstream broker can still filter on type. In the original bus the IAC wrapper used the default producer and the generic SDK also supported targeted sends.

For both methods, check the executing principal’s permission to publish to the resolved destination. A missing, unknown or unauthorised target fails the send without fallback. Native publication policies confer no send permission. Disabling native forwarding leaves authorised explicit sends available.

### Agreed destination verb and external publication

Include this work in the **Chthonios server** restoration. Register `publish` as a supported custom verb on `iac.chthonios.org/v1` `CloudEventDestination`. An external client can publish a supplied payload through the named resource using the existing IAC HTTP interface. Apply the existing RBAC mechanism to `publish` on that destination. The publisher must apply the same authority to internal calls, including default sends.

Example relative to the IAC base, with a proposed destination named `agent-server` in `default`

```http
POST /namespaces/default/CloudEventDestination/agent-server/publish?apiVersion=iac.chthonios.org/v1
Content-Type: application/json
ce-type: org.chthonios.context.evidence.review
ce-verb: update

{"apiVersion":"context.chthonios.org/v1","kind":"Statement","metadata":{"namespace":"orders","name":"ledger-dependency"},"spec":{}}
```

Use the existing custom-verb route and controller chain. The named resource identifies the target. The caller supplies a JSON value as the entire request body and event metadata in headers. A business document is valid input. A destination such as the agent server can require a native resource and enforce its own contract. In this example, `publish` is the authorised IAC operation and `ce-verb: update` describes the originating resource change.

The request creates a new publication. The publisher uses the configured source, assigns one fresh publication ID, establishes correlation and emits a binary CloudEvents 1.0 message. Encode the JSON payload once, with no envelope in the body. Select permitted event headers explicitly. Resolve the endpoint and transport credentials from the trusted connection. Never forward the caller’s credentials or copy arbitrary request headers.

The separate Knative trigger receiver accepts an existing CloudEvent and preserves its source and ID. The design proposes separate local acknowledgements for these operations.

**Implementation references and checks for the downstream session**

- See `api-iac/src/main/resources/org/chthonios/iac/api-group/iac.yaml` for supported verbs and `ResourceControllerFactory.producerController` for the existing RBAC, schema, store-and-forward and kind controller chain. Compare `ProducerController.execute` handling `send` with the proposed destination controller handling `publish`.
- Trace `ResourceApi.executeResourceMapping` through `AbstractResourceApi.executeResource` to `ResourceService.execute`. The SDK and Camel path uses `Resources.execute` and `ResourceRoutes`. Both must enforce the resolved namespace, name and verb through `RoleBasedAuthenticationController.beforeExecute`. Use the same underlying publisher once per authorised operation. Avoid calling back into the public verb recursively.
- Check `AbstractApi.unmarshallRequestContent` and header selection through `execute`. Test a business document, a JSON string with escapes and a native resource. Verify the outgoing JSON value and preserve `ce-type` and the originating `ce-verb` without widening header forwarding for other verbs.
- Existing RBAC leaves unmatched operations open after scope checks. Verify both a restricted destination and an unmanaged one. A deployment default needs a stable logical identity for the same check. A native publication policy is independent of this permission.
- At `5a20424`, the HTTP mapping binds `drRun` and the API also reads `x-chth-iac-dry-run`. The service invokes the controller even during dry runs. Test the intended `dryRun` spelling and existing forms. No preview may dispatch a payload.
- The service currently performs a separate `get` after execution. Test a caller permitted to publish but denied destination reads. Avoid sending first and then failing the request on that lookup. The normal custom-verb event also carries execution context and result internally. Keep this distinct from the submitted CloudEvent. Test that automatic forwarding cannot echo the publish operation, disclose its payload or start a loop. Preserve other custom verbs.

### Agreed inbound delivery

The `bus-knative` HTTP receiver authenticates a broker delivery, validates the CloudEvent and hands it to the internal consumer queue. The consumer broadcasts it on a separate **privileged CloudEvents topic**. Preserve the event source, ID, correlation and payload. Select the event headers explicitly. The sender’s credentials and authority do not travel with the message.

Existing Camel Routes and other trusted services can subscribe. Keep subscription access privileged, including the ability to install a Route that reads the topic. Receiving a CloudEvent alone creates no IAC resource, emits no native change and triggers no automatic republication. Use existing Routes for the bridge into IAC. No new inbound binding resource or RuleSession fields are needed.

For example, a Route consuming `review.completed` checks that the Statement is still awaiting that review and calls `annotate` under local authority. The committed change reaches the native resource topic, where an interested RuleSession can advance the workflow. A repeat delivery finds the review already complete and causes no further write.

## Start the next session in Chthonios

> Read the approved design and the [downstream plan](../plans/2026-12-16-knative-restoration.md). Follow the session prompt at the end of the plan. Check the current checkout before editing. Trace one native change and one explicit workflow notification through a small annotation-driven example. Keep the agent server independently deployable. Treat the adjacent bus checkout as reference material.

The local checkouts at inspection were `chthonios` at `5a20424`, `../bus` at `ab312a6` and `../chthonios-context-agents-server` at `77a212d`. The bus checkout has a single initial commit. The Chthonios checkout already held unrelated staged and unstaged work, including a staged README. Preserve it.

## What the history establishes

- The initial Chthonios import, `22376b5`, already lacked the transport module, its SDK and the IAC resource publisher. The dependency in `api-iac/pom.xml` was commented out. Several hooks were already absent. Recover those by comparing the bus sources.
- Commit `5ad1ea8` removed `kieSession.setGlobal("knative", applicationContext.getBean("knativeServiceAdapter"))` from `CustomResourceAdviceController.fire`. The original lookup alone does not establish that a bean under that name exists or matches the compiled global.
- Commit `36f1580` added a local producer-to-consumer override and localhost source under `deployment-all`. Commit `7c7587e` removed those defaults there. Similar lines remain in `api-iac/src/main/resources/application-default.properties`. Check which settings actually bind. Standalone uses a Disruptor resource topic, while the core default is JMS.
- Keep the subsequent behaviour of `ac1e218` (no routine get/list publications), `66f7935` (cache change and transaction-aware announcement), `18b3f8d` and `2322d58` (IAM handling). An internal exchange can contain information a remote recipient must never receive.

Reproduce the search from the main service repository.

```sh
git log --all --oneline -G 'knative|Knative|KNATIVE_|sendCloudEvent' -- '*.java' '*.properties' '*pom.xml'
git show 5ad1ea8 -- '*CustomResourceAdviceController.java'
git grep -n -i knative 22376b5 -- '*.java' '*pom.xml'
git show 7c7587e -- 'deployment-all/src/main/resources/*.properties'
```

## Compare these paths

In `../bus/projects/esb-bus-kubernetes`, look under `src/main/java/com/tlclimited/corp/esb/kubernetes`.

| Original component | What to recover or reconsider |
| --- | --- |
| `sdk/Knative.java` | The shared client sent content and metadata asynchronously to a producer queue. It supported default and targeted cluster contexts. |
| `bus/KnativeRoutes.java` | The producer selected the destination and posted to broker ingress. The consumer fanned incoming messages out to a separate topic. Both the SDK and producer minted IDs. Preserve one publication ID throughout forwarding. |
| `api/KnativeApi.java` | The broker trigger receiver handed HTTP messages to the consumer queue. It copied all request headers. A receiving endpoint needs its own trust boundary and explicit header selection. |
| `sdk/Kubernetes.java`, `service/KubernetesWatcher.java` and Kubernetes routes | These also managed or watched cluster resources. Watching Broker and Trigger objects is separate from receiving their deliveries. |

Compare `../bus/projects/esb-api-iac/src/main/java/com/tlclimited/corp/esb/iac` with [the current IAC package](../../../api-iac/src/main/java/org/chthonios/iac).

| IAC path | Difference to investigate |
| --- | --- |
| `sdk/ResourceKnativeEvent.java` | Missing. Launch 2 used both context-only and explicit-content overloads. The wrapper could send the whole context and derive identity headers. An agent publication needs the native resource alone. |
| `bus/ExpressionRoutes.java`, `bus/PredicateRoutes.java` | The old exchange property `knative` came from the generic SDK bean. Both routes still supply `cloudEventSource`. Restore publisher access to both evaluation paths and verify the same destination checks as for rules. |
| `service/controller/RuleSetController.java` | Standalone rule compilation and execution lost the generic SDK declaration and runtime binding. |
| `service/controller/CustomResourceAdviceController.java` | Inline and referenced rule sets use the controller’s KIE container. Verify each execution path against its declared global type. |
| `service/controller/RuleSetCompiler.java`, `service/operator/RuleSessionExecutionOperator.java` | Generated DRL still declares `org.chthonios.iac.sdk.ResourceKnativeEvent knative`. The operator lost injection and `setGlobal`. Exercise compilation and actual firing separately. |
| `service/operator/RouteOperator.java` | Dynamic Camel routes already load. Check how a declared Route can call a publisher and consume the inbound topic. The original exchange-property hooks were in expression and predicate evaluation. |

## Existing boundaries and a useful rehearsal

[ResourceService.publishEvent](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceService.java) announces after commit when transaction synchronisation is active and immediately otherwise. [ResourceEvent](../../../api-iac/src/main/java/org/chthonios/iac/sdk/ResourceEvent.java) already assigns a publication ID, resource ID, verb, timestamp and qualified resource headers. The existing topic is the source for native notifications. A workflow rule creates a distinct publication. A return delivery reaching the consumer topic must not automatically become another native change.

The adjacent agent HTTP contract (`../chthonios-context-agents-server/docs/agent-dispatch.md`, “Send a publication”) requires a raw JSON resource, CloudEvents binary headers and locally verified sender credentials. Retain the native publication ID. Give an explicit workflow publication a new ID, preserve correlation and identify its cause separately. Omit empty namespaces for global kinds. Never forward caller credentials, IAM grants, groups, passphrases, execution context or results. Only send resources the destination is entitled to receive. Delivery is best effort.

Read “Known hazards” in the local draft `docs/iac/launch-v2.md` and compare `../bus/launch2_system_resources/rulesessions/LaunchResourceSetOperator.yaml` with `rulesets/LaunchResourceSetCreation.yaml` in that same tree. The original rule marks a step pending and sends the fact it matched. Chthonios now exposes `annotate` and `transform`. Verify which revision the write returns before publishing. A pre-write fact could describe the previous state.

A useful rehearsal would take a known resource through an authorised local transition to pending, deliver the committed revision to a remote participant, then apply its authorised completion. Check that the transition disables its own precondition. Exercise a direct HTTP destination and a broker-shaped loopback, rollback, a no-op update, a repeated notification and a dropped notification. Keep the recorded state discoverable without replay.

Reconcile the local drafts in `docs/iac/` (`how-to.md`, `resource-reference.md` and `controllers-and-operators.md`) with the tested bindings. They currently describe some missing hooks as available.
