# Tutorial: build a workflow

You will declare a new kind, `Machine`, and rules that move each machine through two steps: reserve an address, then
build it. You will play the part of the services that do the work. Nothing here is Java.

You need a running server with no roles, `curl` and `jq`. The `in-memory` profile gives you a clean one. `IAC` is its
address.

```bash
IAC=http://localhost:8080/iac
```

On a server that has roles, add your `Authorization` header to each command.

- [1. Declare the kind](#1-declare-the-kind)
- [2. Add the rules](#2-add-the-rules)
- [3. Start the session](#3-start-the-session)
- [4. Request a machine](#4-request-a-machine)
- [5. Report each step](#5-report-each-step)
- [6. Make a step fail](#6-make-a-step-fail)
- [7. Clean up](#7-clean-up)
- [How it works](#how-it-works)
- [Extend it](#extend-it)
- [What goes wrong](#what-goes-wrong)

## 1. Declare the kind

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: iac.chthonios.org/v1
kind: CustomResourceDefinition
metadata:
  name: Machine
spec:
  apiVersion: machine.example.org/v1
  kind: Machine
  aliases: [machine, machines]
  verbs: [create, update, delete, delete-collection, get, list, reboot]
  asynchronous: true
  schema:
    type: https://json-schema.org/draft/2020-12/schema
    schema:
      $id: https://iac.chthonios.org/json-schemas/machine-example-org-v1-Machine
      $schema: https://json-schema.org/draft/2020-12/schema
      type: object
      properties:
        spec:
          type: object
          required: [size]
          properties:
            size: { type: string, enum: [small, large] }
YAML
```

The reply contains the stored definition. The server now accepts `Machine` resources and checks them against the schema.

`asynchronous: true` leaves a new machine in the state `Pending`, for the rules to move on. `reboot` is a custom
verb. A role can allow it without allowing `delete`.

## 2. Add the rules

The first four rules each look for one situation and write annotations. The last one finishes a delete. The `machines` namespace is created if it does not exist.

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: iac.chthonios.org/v1
kind: RuleSet
metadata:
  namespace: machines
  name: MachineSteps
  labels:
    MachineOperator: active
spec: |
  import org.chthonios.iac.model.core.ResourceEventContext
  import java.util.Map
  global org.chthonios.iac.service.ResourceService resourceService;
  global org.chthonios.iac.service.ResourceRepository resourceRepository;

  rule "reserve an address"
  when
    $ctx : ResourceEventContext(
             $machine : resource,
             verb == "create",
             resource.kind == "Machine",
             resource.metadata.annotations["iac.chthonios.org/state"] == "Pending",
             resource.metadata.annotations["machine.example.org/address"] == null)
  then
    resourceService.withContext($ctx).annotate($machine, Map.of(
        "machine.example.org/address", "Pending"));
  end

  rule "build"
  when
    $ctx : ResourceEventContext(
             $machine : resource,
             verb == "update",
             resource.kind == "Machine",
             resource.metadata.annotations["machine.example.org/address"] == "Completed",
             resource.metadata.annotations["machine.example.org/build"] == null)
  then
    resourceService.withContext($ctx).annotate($machine, Map.of(
        "machine.example.org/build", "Pending"));
  end

  rule "ready"
  when
    $ctx : ResourceEventContext(
             $machine : resource,
             verb == "update",
             resource.kind == "Machine",
             resource.metadata.annotations["iac.chthonios.org/state"] == "Pending",
             resource.metadata.annotations["machine.example.org/build"] == "Completed")
  then
    resourceService.withContext($ctx).annotate($machine, Map.of(
        "iac.chthonios.org/state", "Active"));
  end

  rule "failed"
  when
    $ctx : ResourceEventContext(
             $machine : resource,
             verb == "update",
             resource.kind == "Machine",
             resource.metadata.annotations["iac.chthonios.org/state"] == "Pending",
             resource.metadata.annotations["machine.example.org/address"] == "Failed" ||
             resource.metadata.annotations["machine.example.org/build"] == "Failed")
  then
    resourceService.withContext($ctx).annotate($machine, Map.of(
        "iac.chthonios.org/state", "Failed",
        "machine.example.org/cleanup", "Pending"));
  end

  rule "remove"
  when
    $ctx : ResourceEventContext(
             $machine : resource,
             verb == "delete",
             resource.kind == "Machine")
  then
    resourceRepository.deleteResource(
        $machine.apiVersion, $machine.kind, $machine.metadata.namespace, $machine.metadata.name);
  end
YAML
```

## 3. Start the session

A rule set does nothing until a session selects it. This session sends `Machine` events to every rule set in its
namespace with the label `MachineOperator: active`.

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: iac.chthonios.org/v1
kind: RuleSession
metadata:
  namespace: machines
  name: MachineOperator
spec:
  kinds:
    machine.example.org/v1/Machine: [create, update, delete]
  ruleSetSelector:
    matchLabels:
      MachineOperator: active
YAML
```

## 4. Request a machine

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: machine.example.org/v1
kind: Machine
metadata:
  namespace: machines
  name: web-1
spec:
  size: small
YAML
```

Look at its state. You will do this after every step, so make it a function.

```bash
show() {
  curl -sS "$IAC/namespaces/machines/machines/$1" | jq '.metadata.annotations | with_entries(select(.key | test("state$|machine")))'
}
show web-1
```

The first rule has run.

```json
{
  "machine.example.org/address": "Pending",
  "iac.chthonios.org/state": "Pending"
}
```

If `address` is missing, wait a second and look again. Rules run after the request returns.

## 5. Report each step

In a real system, a service reserves the address and writes the result. Do it by hand.

```bash
report() {
  curl -sS -o /dev/null -X POST -H 'Content-Type: application/json' -d "\"$3\"" \
    "$IAC/namespaces/machines/machines/$1/-/annotations?key=machine.example.org/$2"
}
report web-1 address Completed
show web-1
```

The second rule has started the build.

```json
{
  "machine.example.org/address": "Completed",
  "machine.example.org/build": "Pending",
  "iac.chthonios.org/state": "Pending"
}
```

Finish the build.

```bash
report web-1 build Completed
show web-1
```

The machine is ready.

```json
{
  "machine.example.org/address": "Completed",
  "machine.example.org/build": "Completed",
  "iac.chthonios.org/state": "Active"
}
```

## 6. Make a step fail

Request a second machine and fail its first step.

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: machine.example.org/v1
kind: Machine
metadata:
  namespace: machines
  name: web-2
spec:
  size: large
YAML
sleep 1
report web-2 address Failed
show web-2
```

One rule covers a failure at any step.

```json
{
  "machine.example.org/address": "Failed",
  "machine.example.org/cleanup": "Pending",
  "iac.chthonios.org/state": "Failed"
}
```

The service that handles `cleanup` must cope with steps that never ran.

## 7. Clean up

Delete the machines. The kind is asynchronous, so a delete only marks a machine as `Terminating`. The `remove` rule then
removes it.

```bash
curl -sS -X DELETE "$IAC/namespaces/machines/machines/web-1"
curl -sS -X DELETE "$IAC/namespaces/machines/machines/web-2"
sleep 1
curl -sS "$IAC/namespaces/machines/machines" | jq .spec.items
```

This prints `[]`. If it prints a machine, look again before you go on. Without the rule, the machines would stay.

Then delete the session, the rules and the kind.

```bash
curl -sS -X DELETE "$IAC/namespaces/machines/RuleSession/MachineOperator"
curl -sS -X DELETE "$IAC/namespaces/machines/RuleSet/MachineSteps"
curl -sS -X DELETE "$IAC/namespaces/default/CustomResourceDefinition/Machine"
```

## How it works

```text
request ──> Machine stored as Pending ──> event ──> a rule writes "address: Pending"
                                                                    │
            ┌───────────────────────────────────────────────────────┘
            v
a service does the step ──> writes "address: Completed" ──> event ──> the next rule
```

Each step has an annotation. It is missing before the step starts, then `Pending`, then `Completed` or `Failed`. The
resource holds the whole state of the workflow, so a restart loses nothing.

A rule matches while its annotation is missing, and then writes it. That stops the rule matching again.

## Extend it

### Tell a service to do the work

A rule can send a CloudEvent when it starts a step. [Configure CloudEvents](knative.md#configure-a-deployment) first.
Without a producer source and a destination, the send fails. Add these globals to the rule set.

```java
global org.chthonios.iac.sdk.ResourceKnativeEvent knative;
global java.lang.String cloudEventSource;
```

Then send after the annotation is written, so that a fast reply does not arrive first.

```java
  resourceService.withContext($ctx).annotate($machine, Map.of(
      "machine.example.org/address", "Pending"));
  knative.sendCloudEvent(cloudEventSource, "machine.example.org/address", $ctx);
```

### Run steps in parallel

Write every annotation in one call, then send the CloudEvents.

```java
  resourceService.withContext($ctx).annotate($machine, Map.of(
      "machine.example.org/monitoring", "Pending",
      "machine.example.org/backup", "Pending"));
  knative.sendCloudEvent(cloudEventSource, "machine.example.org/monitoring", $ctx);
  knative.sendCloudEvent(cloudEventSource, "machine.example.org/backup", $ctx);
```

One call makes one revision and one event. The rule that follows matches when all of them are `Completed`.

### Limit the rate

Suppose `reboot` must run one at a time. [Advice](resource-reference.md#advice) on the kind passes the request to a
queue.

```yaml
  advice:
    - advice: before
      verbs: [reboot]
      actions:
        - uri: jms:queue:EXAMPLE.MACHINE.REBOOT?exchangePattern=InOnly
```

A route takes from that queue with one consumer on one instance.

```yaml
apiVersion: iac.chthonios.org/v1
kind: Route
metadata:
  namespace: machines
  name: machine-reboot
spec:
  id: machine-reboot
  dsl: yaml
  definition:
    - route:
        id: machine-reboot
        from:
          uri: "master:machine-reboot:jms:queue:EXAMPLE.MACHINE.REBOOT?concurrentConsumers=1&maxConcurrentConsumers=1"
          steps:
            - to:
                uri: "jms:queue:EXAMPLE.MACHINE.REBOOT.WORK?exchangePattern=InOut&requestTimeout=60000"
```

- `master:` selects one instance, and `concurrentConsumers=1` gives it one thread.
- `exchangePattern=InOut` makes that thread wait for the reply. With `InOnly` it would not wait, and nothing would be
  limited.
- `requestTimeout` must be longer than the slowest reboot. After it, the route takes the next request while the last one is
  still running.

This needs a broker and ZooKeeper, so it does not run in the `standalone` profile.

### Make it searchable

The state is in annotations, so index those.

```yaml
apiVersion: iac.chthonios.org/v1
kind: ResourceIndexPolicy
metadata:
  name: Machine
spec:
  apiVersion: machine.example.org/v1
  items:
    - name: size
      column: s0
      expression: { lang: groovy, expression: "body.spec?.size" }
    - name: state
      column: s1
      expression:
        lang: groovy
        expression: "body.metadata?.annotations?['iac.chthonios.org/state']"
```

```bash
curl -sS -G -H "$AUTH" --data-urlencode 'w=state=Pending' "$IAC/kinds/Machine"
```

## What goes wrong

**A rule runs without stopping.** It does not check for the annotation it writes.

**The workflow stops and nothing is logged.** A write that changed nothing sends no event. A service that writes
`Completed` twice causes one event.

**Two steps run at once.** Events can be handled at the same time and out of order. Each rule must check the annotations it
depends on, and not assume that an earlier rule has finished.

**Requests run out of threads.** `before` advice that calls a slow HTTP service holds the caller's request until it
replies. If that service calls back into IAC, it uses another thread. Pass slow work to a queue or a CloudEvent.

**The workflow does not move after a change to the rules.** Look for `Error loading ruleSession` in the log.
