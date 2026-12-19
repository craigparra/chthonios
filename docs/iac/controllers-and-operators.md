# Controllers and operators

What happens inside the IAC service when a resource changes. Read this to change the service, or to find out why a
resource behaves as it does. To use the service, start with the [how-to guide](how-to.md).

- [From request to storage](#from-request-to-storage)
- [Controllers for each kind](#controllers-for-each-kind)
- [Custom kinds](#custom-kinds)
- [Events](#events)
- [Operators](#operators)
- [Leader election](#leader-election)
- [Rule sessions](#rule-sessions)
- [Write an operator](#write-an-operator)

A **controller** runs inside the request and decides what a verb does. An **operator** runs afterwards, when the event
arrives.

## From request to storage

```text
ResourceApi ──> Resources (SDK) ──> ResourceRoutes ──> ResourceService ──> controllers ──> database
                                                                                    └──> event topic, after commit
```

HTTP requests go through the same SDK and route as bus messages. `ResourceService` finds the controller for the kind and
calls it.

A controller is usually a chain. Each link extends `DelegatingController`, does something before or after the next
one, and passes the resource on. This is the usual chain.

```text
RoleBasedAuthenticationController      checks roles
 └─ ResourceSchemaValidationController    checks the document against its schema
     └─ StoreAndForwardController            sets the state and revision, and stores
         └─ NoopController                      ends the chain
```

`ResourceController` refuses every verb by default. A controller supports the verbs it overrides.

`StoreAndForwardController` does this.

| Operation | Before the next link | After it |
| --- | --- | --- |
| Create | Stores as `Pending`, revision 1 | Stores as `Active` |
| Update | Compares with the stored resource | Raises the revision if something changed |
| Delete | Stores as `Terminating` | Deletes |

`AsyncStoreAndForwardController` leaves a created resource `Pending` and a deleted one `Terminating`.

## Controllers for each kind

[`ResourceControllerFactory`](../../api-iac/src/main/java/org/chthonios/iac/service/ResourceControllerFactory.java)
builds the chains. All of them check roles first, and all but `ResourceIndexPolicy` check the schema next. The table
shows the links that are particular to a kind. Those before storage can refuse the resource. Those after it act on
what is stored.

| Kind | Before storage | After storage |
| --- | --- | --- |
| `Aliases` | Refuses names already in use | |
| `CloudEventDestination` | Checks the declaration | `publish` sends an event |
| `Cryptograph` | Digests the key | `encrypt`, `decrypt`, `digest`, `bind` |
| `CustomResourceDefinition` | Checks the kind and aliases are free. Creates its schema, API group entry and aliases. | |
| `Document` | Moves the content to the document store | |
| `Expression` | | `evaluate` |
| `Predicate` | | `matches` |
| `Producer` | | `request`, `send` |
| `ResourceIndexPolicy` | | Indexes existing resources. `reindex` does it again. |
| `ResourceLogPolicy` | Checks the limits | |
| `ResourceLogPolicyBinding` | Checks the policy exists. Refuses updates. | |
| `ResourcePublicationPolicy`, `ResourcePublicationPolicyBinding` | Check the declaration | |
| `ResourceScope`, `ResourceScopeBinding`, `ResourceScopePolicy`, `ResourceScopePolicyBinding` | Check the declaration | |
| `Role` | Checks its kinds and verbs exist. Refuses to delete a role in use. | |
| `RoleBinding` | Checks the role and subjects. Refuses updates. | |
| `Route` | Loads the route to check it | |
| `RuleSet` | Compiles the rules with each session that selects them | `fire` |
| `Template` | | `process` |

`ApiGroup`, `Event`, `Namespace`, `Resource`, `ResourceSchema` and `RuleSession` add nothing.

Routes, rule sessions and caches are not changed here. Operators do that.

## Custom kinds

A kind from a `CustomResourceDefinition` gets its chain when a request arrives.

```text
roles ──> schema ──> CustomResourceAdviceController ──> StoreAndForwardController ──> end
```

`asynchronous: true` selects `AsyncStoreAndForwardController` instead.

`CustomResourceAdviceController` runs the definition's [advice](resource-reference.md#advice).

## Events

`ResourceService` publishes after the database commits. It updates its own cache first, then sends to the topic. If the
topic cannot be reached, the change is still stored, and the request reports an error.

The body is the resource as JSON. The headers start with `x-chth-iac-event-`.

| Header ending | Holds |
| --- | --- |
| `id`, `timestamp` | The event's own ID and time |
| `verb` | What happened |
| `api-version`, `kind`, `namespace`, `name` | Which resource |
| `resource-id` | Its database ID |
| `exec-context`, `exec-result` | The input and result of a custom verb |

The event also carries the caller's identity. **If the caller sent a passphrase, the event carries that too**, so
limit who can read the topic.

| Setting | Default |
| --- | --- |
| `chthonios.service.iac.event.topic.uri` | `jms:topic:PRIVILEGED.TOPIC.SERVICE.IAC.V1.EVENT?concurrentConsumers=1&maxConcurrentConsumers=1` |
| `chthonios.service.iac.event.queue.uri` | `jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1.EVENT` |
| `chthonios.service.iac.event.queue.uri.params` | `?concurrentConsumers=200&maxConcurrentConsumers=200` |

## Operators

Operators extend `AbstractResourceEventWatcher`, which is a Camel route. It reads the topic, drops events for other
kinds and verbs, restores the caller's identity, and calls a method for the verb. They are in
[`service/operator`](../../api-iac/src/main/java/org/chthonios/iac/service/operator/).

These run on **every** instance.

| Operator | Does |
| --- | --- |
| `RouteOperator` | Starts, replaces and stops Camel routes. Loads the stored ones at startup. |
| `RuleSessionOperator` | Starts and stops the session that changed |
| `RuleSetOperator` | Reloads every session |
| `AliasesOperator`, `ApiGroupOperator`, `CryptographOperator`, `CustomResourceDefinitionOperator`, `NamespaceOperator`, `PublicationConfigurationOperator`, `ResourceIndexPolicyOperator`, `ResourceLogPolicyOperator`, `ResourceLogPolicyBindingOperator`, `ResourceSchemaOperator`, `RoleOperator`, `RoleBindingOperator` | Refresh this instance's cache |

These handle each event **once** across all instances.

| Operator | Does |
| --- | --- |
| `ResourceLogOperator` | Stores revisions, and removes old ones on a schedule |
| `ResourcePublicationOperator` | Sends [CloudEvents](knative.md) |
| `RuleSessionExecutionOperator` | Gives events to the rule sessions that want them |

An instance that is cut off from the broker keeps serving its cached roles, aliases and schemas.

## Leader election

A topic gives every instance a copy of each event. Operators that must act once extend
`AbstractLeaderElectedResourceEventWatcher`, which has two routes.

```text
topic ──> elected instance ──> queue ──> any instance
```

Only reading the topic is limited to the elected instance. The work goes through a queue, and any instance can take
it, on up to 200 threads. Events can therefore be handled **at the same time and out of order**.

`ResourcePublicationOperator` has no queue. The elected instance reads the topic and sends.

`chthonios.camel.master.enabled=false` turns election off. Do that only with a single instance, as the `standalone`
profile does.

## Rule sessions

`RuleSessionExecutionOperator` builds every session on every instance, at startup and when one changes.

- A session in a namespace selects rule sets in that namespace. A session without one selects them everywhere.
- Each session has its own thread, which fires rules as facts arrive.
- Each event goes to one instance. It inserts two facts, the resource and its `ResourceEventContext`.

The instances do not share facts. A rule that waits for two events can wait for ever, because they may have gone to
different instances. Keep what a rule needs to know in the resource's annotations, and match on those.

Facts stay in the session until a rule deletes them or the session reloads.

If a session does not load, the log has `Error loading ruleSession` and the other sessions still run.

## Write an operator

Most reactions to a change can be [rules](how-to.md#react-to-changes-with-rules). Write an operator for what rules
cannot do.

```java
@Component
public class DocumentAuditOperator extends AbstractResourceEventWatcher {

    @Override public String getWatcherId()  { return "IAC - Document Audit"; }
    @Override public String getApiVersion() { return "iac.chthonios.org/v1"; }
    @Override public String getKind()       { return "Document"; }

    @Override
    protected boolean filterVerb(String verb) {
        return "create".equals(verb) || "delete".equals(verb);
    }

    @Override
    public Resource createResource(Resource resource) throws Exception {
        // act on the new document
        return resource;
    }
}
```

- Override `filterVerb`. Without it, the operator also receives every read.
- Give it a `getWatcherId` that no other operator uses. It names the Camel route.
- Extend `AbstractLeaderElectedResourceEventWatcher`, and add `getWatcherMasterGroup`, if it must act once for each event.
- Expect an event more than once. The broker can deliver it again.
- For a custom verb, override `process(Exchange)` and call `getResourceEventContext(exchange)`.
