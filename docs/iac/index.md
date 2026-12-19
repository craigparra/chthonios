# Integration as Code

`api-iac` stores integrations as YAML or JSON and runs them. You post a Camel route, a Drools rule set, a JSON Schema
or a template, and every instance of the service loads it. There is no build and no restart.

The documents use the Kubernetes layout: `apiVersion`, `kind`, `metadata` and `spec`, with namespaces, labels, roles and
custom resource definitions. The behaviour behind them is different.
[Resource model](declarative-model.md#compared-with-kubernetes) lists the differences.

| To | Read |
| --- | --- |
| Learn by building something | [Tutorial: build a workflow](worked-example.md) |
| Do a common task | [How-to guide](how-to.md) |
| Secure a server and grant access | [Roles](rbac.md) |
| Send and receive CloudEvents | [CloudEvents](knative.md) |
| Decide on a set of resources without missing a change | [Resource scopes](resource-scope.md) |
| List resources that others refer to | [List expansion](list-expansion.md) |
| Understand documents, namespaces, verbs and events | [Resource model](declarative-model.md) |
| Understand what happens inside the service | [Controllers and operators](controllers-and-operators.md) |
| Manage resources from a terminal or Slack | [The `ctl` commands](cli.md) |
| Look up a kind | [Resource reference](resource-reference.md) |
| Look up CloudEvent modes, headers and replies | [CloudEvents reference](knative-reference.md) |
| Look up scope fields and replies | [Resource scope reference](resource-scope-contract.md) |
| Run scopes in production | [Operate resource scopes](resource-scope-operations.md) |

## Declare a route

`IAC` is the service's base URL. In `deployment-all` on your own machine it is `http://localhost:8080/iac`.

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: iac.chthonios.org/v1
kind: Route
metadata:
  namespace: my-team
  name: heartbeat
spec:
  id: heartbeat
  dsl: yaml
  definition:
    - route:
        id: heartbeat
        from:
          uri: timer:heartbeat?period=60000
          steps:
            - log:
                message: still here
YAML
```

The service checks that the route loads, stores it and sends an event. Each instance receives the event and starts the
route. The `my-team` namespace is created if it does not exist.

Delete the resource to stop the route.

```bash
curl -sS -X DELETE "$IAC/namespaces/my-team/routes/heartbeat"
```

## What a new server contains

The first start loads the API groups, aliases, schemas, retention policies and one namespace that the service needs. It
also creates a `Cryptograph` called `chthonios`, which is a passphrase that identifies an administrator. Its value is
`CHTHONIOS_PASSPHRASE`, or a generated phrase that is written to the log once.

It creates **no roles**. Until you add some, anyone who can reach the service can read and change everything.
[Secure a new server](rbac.md#secure-a-new-server) closes it.
