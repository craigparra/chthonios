# Restoring Knative CloudEvents in Chthonios

16 December 2026 · Chthonios server · Approved, including the proposed defaults

The [implementation plan](../plans/2026-12-16-knative-restoration.md) contains the downstream session prompt, test commands and checkpoints.

## Intent

A local rule can mark a review pending, send the committed Statement to a remote participant, then let a Route apply the result when it arrives. The same transport can carry a high volume of fine-grained resource changes or a small number of meaningful workflow milestones. Operators need to decide which changes may leave the service and which consumers may see them.

Recover the useful parts of the original bus and Launch 2 in the main Chthonios repository. Keep the agent server independently deployable. A direct HTTP service and Knative broker ingress are both valid destinations. Neither requires installing a Kubernetes client in Chthonios.

## Approaches

| Decision | Alternatives and trade-off | Agreed direction |
| --- | --- | --- |
| Transport | Porting all of `bus-kubernetes` brings back Fabric8 and proxy repositories. Embedding the producer in IAC ties every consumer to the resource model. | A standalone `bus-knative` module serves any bus client. IAC owns resource semantics. |
| Native forwarding | An always-on mirror is convenient in development but risks unintended disclosure. Mandatory policies from startup make first use harder. | A deployment switch supports both. A known destination is always necessary. |
| Publication authority | A namespaced policy could switch forwarding for the whole server. A destination-only policy lets a binding writer export any local kind. | Global policies set upper bounds. Namespaced bindings may narrow them. Existing RBAC governs changes. |
| Explicit sends | Inferring a destination from type couples workflow vocabulary to deployment. A RuleSession destination field would leave other callers with different semantics. | One publisher, an explicit-send default and a named variant. The destination itself exposes `publish`. |
| Inbound delivery | An inbound mapping resource would duplicate Route capabilities and require an operator. | Give trusted consumers a separate topic. Existing Routes decide when to invoke IAC. |

Use the existing Java, Spring, Camel and KIE stack. Exclude Kubernetes watches, cluster API facades, broker provisioning, agent subscription management, new workflow resource kinds, delivery windows, durable replay and exactly-once guarantees. Dropped events are acceptable. State needed for recovery stays in resources.

## Three paths

```text
IAC mutation → commit → native resource topic → publication watcher → selected destinations
                          └→ existing operators

Rule / Route / expression / predicate / HTTP publish → authorised publisher → one destination

Broker trigger → HTTP receiver → consumer queue → privileged CloudEvents topic → trusted Routes
```

The first two paths share the generic producer queue and HTTP sender. The receiving path has its own authentication, queue and topic. A received event alone creates no resource, fires no RuleSession and causes no return publication.

`bus-knative` owns the generic SDK, message encoding, connections, producer and receiver. It has no dependency on `api-iac`. IAC owns the watcher, resources, controller chain, publisher adapter and runtime hooks. Deployments without a configured transport must still compile and run ordinary rules. An attempted explicit send with no target fails visibly.

## Native publication

Observe the existing [resource topic producer](../../../api-iac/src/main/java/org/chthonios/iac/sdk/ResourceEvent.java). Preserve [ResourceService](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceService.java) announcement after commit where synchronisation is active and immediate announcement otherwise. Leave internal consumers running in every mode.

Eligible publications follow actual native create, update, patch, delete and custom-verb notifications. Do not reintroduce get or list traffic, infer changes from reads or emit a second notification for an annotation already announced as an update. Suppress no-op updates and patches. A successful custom verb such as `Producer.send` records an action even if the resource revision is unchanged. Preserve that notification with its own verb. Exclude dry runs, rollback and the destination `publish` operation itself. Send only the resource snapshot. Never include the execution input or result.

Configure `chthonios.service.iac.publication.mode` per deployment.

| Mode | Verified zero global policies | One or more global policies |
| --- | --- | --- |
| `auto` (default) | Forward eligible changes only to `chthonios.service.iac.publication.default-connection` | Only matching bindings |
| `restricted` (production recommendation) | Send nothing | Only matching bindings |
| `disabled` | Send nothing | Send nothing |

A connection being present never selects it automatically. Missing or unresolved defaults send nothing. In `auto` the first policy closes automatic forwarding server-wide, even with zero bindings. Removing the last policy reopens it only after a successful authoritative read confirms absence. An unavailable, invalid or loading configuration cannot establish absence. Never use a default to recover from a failed match or unresolved reference.

### Policy and binding contract

Register all three kinds under `iac.chthonios.org/v1`. A `CloudEventDestination` is namespaced and references a named deployment connection. A `ResourcePublicationPolicy` is global like `ResourceIndexPolicy`. It selects destinations and optionally limits namespaces and resource rules. A `ResourcePublicationPolicyBinding` is namespaced like `ResourceLogPolicyBinding`. It selects local changes under one global policy. A policy by itself grants no forwarding.

**Proposed field names and matching details.** Reuse [ResourceRule](../../../api-iac/src/main/java/org/chthonios/iac/model/core/ResourceRule.java) and the existing `ResourceRef` shape for a policy reference. Give destination references an explicit namespace because `ResourceRef` lacks one. This example permits a wider set of changes than the Orders administrator has chosen to send.

```yaml
apiVersion: iac.chthonios.org/v1
kind: CloudEventDestination
metadata: {namespace: default, name: analytics}
spec: {connectionRef: analytics-http}
---
apiVersion: iac.chthonios.org/v1
kind: ResourcePublicationPolicy
metadata: {name: external-analytics}
spec:
  destinations:
    - {namespace: default, name: analytics}
  namespaces: [orders, ledger]
  rules:
    - apiGroups: [iac.chthonios.org]
      resources: [Event]
      verbs: [create, update]
    - apiGroups: [context.chthonios.org]
      resources: [Statement]
      verbs: [create, update]
---
apiVersion: iac.chthonios.org/v1
kind: ResourcePublicationPolicyBinding
metadata: {namespace: orders, name: new-statements}
spec:
  policyRef: {apiGroup: iac.chthonios.org, kind: ResourcePublicationPolicy, name: external-analytics}
  rules:
    - apiGroups: [context.chthonios.org]
      resources: [Statement]
      verbs: [create]
```

- Require at least one destination per policy and one rule per binding. Only the policy selects destinations. Every valid binding uses the full current destination list. Adding a destination therefore expands all matching exports. Treat that change as a platform disclosure decision. Use separate policies when subscribers need different recipient sets.
- Omission of a policy restriction leaves that dimension unconstrained. Reject an explicitly empty policy restriction list. Within a rule match all dimensions, with alternatives inside each list. Match any complete rule. Use canonical kinds qualified by API group, verbs and optional resource names. Follow existing wildcard and all-names conventions. Logging granularity has no role here.
- A binding covers exactly its own namespace. No implicit extension to children. For global kinds use the platform-controlled `default` binding namespace, matching the server’s storage convention. Preserve the distinct global wire shape. Protect that namespace accordingly.
- Validate references and bounds on create and update. Reject the whole binding if any requested selection exceeds its policy. A straightforward containment test requires each binding rule to fit within one policy rule. Split a rule spanning multiple policy rules. An unrestricted binding dimension requires unrestricted permission there. Never infer that a wildcard is safe from today’s catalogue.
- Recheck after policy, binding or destination changes. Invalidate a now-overbroad or unresolved binding, report why and suppress its sends. Other valid bindings can still grant delivery. Combine matching grants, sending once per selected logical destination for each native occurrence. Keep the original publication ID across fan-out.
- Use [existing RBAC](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceAuthenticator.java). In a protected deployment restrict global policy writes, destination administration, privileged Route changes and the RBAC resources that delegate these powers. Delegate local binding writes separately. Unmatched operations remain open after scope checks. `restricted` controls native forwarding and does not install access rules.

**Proposed runtime.** Follow `ResourceLogOperator` for a single active watcher on a shared topic and the existing standalone behaviour for a local topic. Load a complete routing snapshot, index by namespace, group, kind and verb including wildcard candidates, and invalidate on committed configuration changes. Refresh from authoritative state on startup, leadership change and periodically to cover dropped notifications. Suspend forwarding while invalidated or expired. Bound the lifetime of a snapshot and document the propagation interval. Avoid a policy query per Statement. Do not log the original exchange.

## Explicit publication

Use the executing principal’s authority for `publish` on the resolved destination, including for default sends. Native publication policies neither grant nor remove this permission. Disabling native forwarding leaves authorised explicit calls available. An external caller that can publish arbitrary JSON can disclose that content to the target. Grant this separately from binding administration.

| Caller | Resolution |
| --- | --- |
| `knative.sendCloudEvent(source, type, ctx, resource)` | Deployment-configured default logical destination for explicit sends |
| `knative.sendCloudEventTo(destination, source, type, ctx, resource)` | Exactly the named destination |
| HTTP custom verb | Destination identified by the authorised IAC resource operation |

**Proposed resolution.** Use a qualified `namespace/name` for the named call and for `chthonios.service.iac.publication.default-destination`. Require an existing destination. This is independent of the connection used for automatic forwarding with zero policies. Require a configured source for the calling service and validate the SDK source against it. A missing, forbidden or unknown target fails without fallback. Resolve the trusted connection before accepting work. Deployment owns endpoint URLs, authentication material and credential selection. Keep these out of IAC resources and leave Cryptographs in their existing RBAC role.

### IAC hooks

Restore `org.chthonios.iac.sdk.ResourceKnativeEvent` as the common IAC adapter. Use the same destination checks at each entry point. Keep the default method and the context-only overload used by Launch 2. For context-only sends extract the resource. Explicit content can be a business document. Never serialise a whole `ResourceEventContext`, even when content is absent. Allow only approved metadata in any compatibility overload.

| Integration | Required behaviour |
| --- | --- |
| `RuleSetCompiler` and `RuleSessionExecutionOperator` | Resolve the declared `knative` global at compilation and bind its matching type at runtime. Retain `cloudEventSource`. |
| `RuleSetController` and `CustomResourceAdviceController` | Exercise standalone execution, inline advice and referenced rules. Use the same declared and injected types. |
| `ExpressionRoutes` and `PredicateRoutes` | Restore the `knative` exchange property alongside `cloudEventSource` on evaluated paths. |
| Dynamic Camel Routes | Expose the adapter by registry lookup and permit trusted consumption of the inbound topic. |

Do not add destination fields or defaults to Rules, RuleSets, RuleSessions, Routes, Expressions or Predicates. Preserve current execution authority across asynchronous boundaries. Evaluate access locally before handing the message to the generic producer. Never recover authority from a CloudEvent header.

### HTTP destination verb

Register `publish` on `CloudEventDestination` in the IAC API group. Use the normal custom-verb route and `CloudEventDestinationController.execute`. Example relative to the IAC base, assuming a separately configured `default/agent-server` destination.

```http
POST /namespaces/default/CloudEventDestination/agent-server/publish?apiVersion=iac.chthonios.org/v1
Content-Type: application/json
ce-type: org.chthonios.context.evidence.review
ce-verb: update

{"apiVersion":"context.chthonios.org/v1","kind":"Statement","metadata":{"namespace":"orders","name":"ledger-dependency"},"spec":{}}
```

Accept a JSON value, including ordinary business documents. Require `ce-type`. Use `ce-verb` for the originating domain action when applicable. The agent requires it. The authorised IAC operation remains `publish`. The publisher assigns the source and a fresh ID, and establishes correlation. Accept no caller overrides of publisher identity, endpoint or credentials. Preserve JSON types, escaped strings and single encoding through HTTP and Camel. Keep header selection specific to this operation.

**Proposed type protection.** Reserve native types for the native watcher under the service’s configured source. Reject an explicit send claiming a native type for any registered IAC resource, including through a rule or Route. Only a native notification can assert a committed resource change. An explicit workflow can still send the same resource and verb with its own distinct type.

**Proposed acknowledgement.** Return `202 Accepted` with `{"id":"…","correlationId":"…"}` after local authorisation, validation and successful handoff to the asynchronous producer. The receipt covers only local acceptance. Reject invalid requests, denied operations, unresolved connections and failed handoffs before acknowledging. Count later delivery failures without exposing credentials or payloads. For dry runs validate the same request and return a preview with no publication ID or side effect.

Integrate through `ResourceApi`, `AbstractResourceApi`, `ResourceService.execute` and the normal RBAC controller chain. Check the effective qualified resource once consistently across HTTP, SDK and Camel. Address three existing behaviours for this verb.

1. The mapping currently binds `drRun`. Honour `dryRun`, the legacy spelling and `x-chth-iac-dry-run`. A requested preview must never send, even with conflicting flags.
2. Execution currently precedes a separate `get`. Resolve the resource internally under `publish` authorisation so a caller lacking independent read access cannot send and then receive a read denial.
3. Keep the internal custom-verb notification separate from the explicit CloudEvent. Omit sensitive execution input and result on that notification and exclude it from native forwarding. Do not change unrelated verbs or recursively invoke `publish`.

## Transport contract

Send CloudEvents 1.0 in binary HTTP mode. Use a UTF-8 JSON body encoded once. For the agent send the entire native resource, including its original API version, kind and metadata. Global resources omit the namespace in both places. Preserve resource identity separately from publication identity.

| Metadata | Rule |
| --- | --- |
| `ce-specversion`, `ce-source`, `ce-id`, `ce-type` | `1.0`, configured source, one publication ID, event meaning. The sender never regenerates an assigned ID. |
| Native type and verb | Reverse API group labels and append version and kind, e.g. `org.chthonios.iac.v1.Event`. Preserve topic ID and `ce-verb`. |
| Explicit workflow | Fresh ID, explicit type and originating verb where applicable. For a same-source cause carry the triggering publication ID in `x-chth-causation-id`. |
| Correlation | Preserve or establish correlation. `ce-cid` and `x-chth-correlation-id` agree when both are present. |
| Optional resource headers | Allow only matching `x-chth-iac-event-` fields for id, resource-id, timestamp, api-version, kind, namespace, name and verb. Use publication time in epoch milliseconds. |
| Authentication | Use the destination connection’s credentials. Never copy caller tokens, IAM details, groups, passphrases, cookies, execution context, result or arbitrary exchange headers. |

Build outbound headers from an allowlist. Agents validate their own source, type and resource contract. Ordinary JSON destinations have no IAC schema requirement. Because eligible resource bodies leave intact, configure an automatic default only for a recipient trusted with the entire eligible feed. Use `restricted` and explicit bounds in production. Keep sensitive data out of logs.

**Proposed handling of embedded context.** The local how-to calls `Event.withContext($ctx)`, which places a [ResourceEventContext](../../../api-iac/src/main/java/org/chthonios/iac/model/core/ResourceEventContext.java) inside the persisted body. A header filter cannot remove that exposure. For IAC publications suppress the entire native occurrence, or reject an explicit send, if the body contains an execution context or IAM details, including their serialised form. Test a persisted Event with populated `spec.context.authenticationDetails`, `executeContext` and `executeResult`. Count the rejection without logging the body. Preserve the stored resource and allow ordinary domain context. Update examples to keep `resourceService.withContext($ctx)` for local authority while recording only safe references and annotations on the Event. Arbitrary application data still requires a trusted recipient.

### Trigger reception

Independently authenticate the broker or direct sender and validate the existing binary CloudEvent. Preserve source, ID, type, correlation and payload. Map correlation into the local exchange. Do not import caller authority. Proposed first increment uses a deployment-configured HTTP POST path, trusted sender/source mapping, bounded JSON input and an empty `202` on local consumer queue acceptance. Reject malformed, conflicting, unauthorised or excess input before dispatch. The producer and receiver must be individually deployable.

Broadcast only on the privileged CloudEvents topic. Restrict broker access and the ability to install consuming Routes. A trusted Route can inspect an event and perform an authorised `annotate`, `transform` or explicit rule invocation. A resulting committed mutation enters the normal IAC feed. No implicit storage, inbound mapping resource or automatic echo.

**Proposed local authority.** For the completion example, run the consuming integration under its deployment’s service identity with explicit local RBAC grants for the relevant reads and mutation. Follow the service-owned operation model in the [IAM design](2026-12-14-iam-service-delegation-design.md). Use a provisioned local principal in the test. If its authority is missing, do not attempt the write anonymously. The transport provisions no identities and introduces no per-Route identity schema.

## Acceptance and handoff

1. Deploy with no transport configured. Ordinary rules compile and execute, local events continue, and no network request occurs. Exercise direct HTTP and a broker-shaped loopback with a local capture endpoint. Check both standalone and shared-topic wiring.
2. Exercise zero, first and last policy transitions, missing defaults, invalid snapshots, no bindings, restricted and disabled modes. Prove a delegated Orders binding can select Statement creates, cannot select Document or another namespace and stops sending after its policy narrows. Test wildcard escapes, overlapping grants, destination removal and forbidden administration.
3. Deliver a native Event and a fine-grained Statement change. Compare the wire payload with the adjacent agent server’s `docs/agent-dispatch.md` and listener fixtures. Test global and namespaced kinds, deletion snapshots and absence of read, rollback and no-op traffic. Verify safe headers with a fully populated internal exchange.
4. Compile and fire every restored hook. Exercise both send variants, a missing default, denied publish, publish without get, dry runs, arbitrary JSON and a failed local handoff. Assert one send, a stable ID and no recursive forwarding.
5. Run one Launch 2 style transition. An authorised rule marks a Statement pending. Have a rule observing the committed pending revision send the review request once with its cause. A Route consumes `review.completed`, verifies the matching outstanding review and applies the completion under local authority. A RuleSession observes the committed update. Repeat the completion and verify no further change. Drop a delivery and confirm pending state remains discoverable without replay.
6. Update the IAC resource reference, controller guide and how-to with tested examples, a restricted RBAC deployment and a minimal local connection. Record local acceptance and later failures separately using safe identifiers.

The builder chooses concrete Java classes, property layout beyond the named settings, Camel endpoints, queue limits, refresh interval, cache mechanics and test tooling. The proposed defaults above are design choices for review. Keep this implementation in Chthonios and use the neighbouring repositories as references only.

### Start the downstream session

> Work in the Chthonios server repository. Read this design, the [source investigation](../notes/2026-12-16-knative-restoration.md) and the linked implementation plan. Follow the downstream session prompt at the end of the plan. Compare the original bus and Launch 2 locally. Do not modify the agent server or restore the Kubernetes proxy.
