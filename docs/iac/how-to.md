# How-to guide

Commands for common IAC tasks. [Resource model](declarative-model.md) explains the terms, and
[Resource reference](resource-reference.md) lists every field.

- [Set up](#set-up)
- [Apply a resource](#apply-a-resource)
- [Read and search](#read-and-search)
- [Annotate, label and move](#annotate-label-and-move)
- [Delete](#delete)
- [Add a Camel route](#add-a-camel-route)
- [Add a kind](#add-a-kind)
- [Index a kind](#index-a-kind)
- [Keep revisions](#keep-revisions)
- [Grant access](#grant-access)
- [React to changes with rules](#react-to-changes-with-rules)
- [Store a file](#store-a-file)
- [Use the command line](#use-the-command-line)
- [Problems](#problems)

## Set up

The examples use two variables. `IAC` is the service's base URL. `AUTH` is the header that identifies you.

```bash
IAC=http://localhost:8080/iac
AUTH="Authorization: Bearer $TOKEN"
```

[Service authentication](../iam/iac-access.md#call-iac-with-a-token) shows how to get a token. To use a
[`Cryptograph`](resource-reference.md#cryptograph) passphrase instead, set
`AUTH="x-chth-iam-passphrase: $PASSPHRASE"`.

Requests and replies can be YAML or JSON. Set `Content-Type` for what you send and `Accept` for what you want back.

## Apply a resource

Save this as `my-config.yaml`.

```yaml
apiVersion: iac.chthonios.org/v1
kind: Resource
metadata:
  namespace: my-team
  name: my-config
  labels:
    tier: backend
spec:
  retries: 3
  endpoint: https://api.example.org
```

Check it, then apply it.

```bash
curl -sS -X POST "$IAC/resources?dryRun=true" -H "$AUTH" \
  -H 'Content-Type: application/yaml' --data-binary @my-config.yaml

curl -sS -X POST "$IAC/resources" -H "$AUTH" \
  -H 'Content-Type: application/yaml' --data-binary @my-config.yaml
```

The reply is a `ResourceList`.

```json
{
  "apiVersion": "iac.chthonios.org/v1",
  "kind": "ResourceList",
  "metadata": { "count": 1, "offset": 0, "size": 1, "continue": false },
  "spec": {
    "items": [
      {
        "apiVersion": "iac.chthonios.org/v1",
        "kind": "Resource",
        "metadata": {
          "namespace": "my-team",
          "name": "my-config",
          "labels": { "tier": "backend" },
          "annotations": {
            "iac.chthonios.org/state": "Active",
            "iac.chthonios.org/state-timestamp": 1797660000000,
            "iac.chthonios.org/revision": 1,
            "iac.chthonios.org/created-at": 1797660000000,
            "iac.chthonios.org/created-by": "jbloggs"
          }
        },
        "spec": { "retries": 3, "endpoint": "https://api.example.org" }
      }
    ]
  }
}
```

Apply the file again with a change to update it. The whole `spec` is replaced.

One file can hold several resources, separated by `---`. They are all stored, or none are.

## Read and search

```bash
# One resource
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/resources/my-config"

# A kind in one namespace, and in all of them
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/resources"
curl -sS -H "$AUTH" "$IAC/kinds/Resource"

# Everything in a namespace
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/-/resources"

# As YAML
curl -sS -H "$AUTH" -H 'Accept: application/yaml' "$IAC/namespaces/my-team/resources/my-config"
```

Filter with [selectors](declarative-model.md#selectors). `--data-urlencode` takes care of spaces and symbols.

```bash
curl -sS -G -H "$AUTH" --data-urlencode 'l=tier in (backend,worker)' "$IAC/namespaces/my-team/resources"
```

A server that [accepts expressions](declarative-model.md#selectors) also filters by any field. They are off by default.

```bash
curl -sS -G -H "$AUTH" --data-urlencode 'f=groovy(body.spec.retries > 2)' "$IAC/namespaces/my-team/resources"
```

Page with `offset` and `limit`. There is more while `metadata.continue` is `true`.

```bash
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/resources?offset=0&limit=50"
```

## Annotate, label and move

These change the resource without touching its `spec`. Each one adds a revision and sends an `update` event.

```bash
curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' -d '"jbloggs"' \
  "$IAC/namespaces/my-team/resources/my-config/-/annotations?key=my-team.example.org/reviewed-by"

curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' -d '"frontend"' \
  "$IAC/namespaces/my-team/resources/my-config/-/labels?key=tier"
```

To set several at once, leave out `key` and send an object.

Rename a resource, or move it to another namespace.

```bash
curl -sS -X POST -H "$AUTH" "$IAC/namespaces/my-team/resources/my-config/to/my-config-v2"
curl -sS -X POST -H "$AUTH" "$IAC/namespaces/my-team/resources/my-config-v2/to/other-team/my-config"
```

## Delete

```bash
# One resource
curl -sS -X DELETE -H "$AUTH" "$IAC/namespaces/other-team/resources/my-config"

# Every matching resource of a kind
curl -sS -G -X DELETE -H "$AUTH" --data-urlencode 'l=tier=backend' "$IAC/namespaces/my-team/resources"
```

Moving a resource into a namespace does not create a `Namespace` resource. Deleting a namespace needs one, and returns
404 without it.

**This deletes the namespace and everything in it.** Replace `old-team` with its name.

```bash
curl -sS -X DELETE -H "$AUTH" "$IAC/namespaces/old-team"
```

## Add a Camel route

```yaml
apiVersion: iac.chthonios.org/v1
kind: Route
metadata:
  namespace: my-team
  name: nightly-refresh
spec:
  id: nightly-refresh
  dsl: yaml
  definition:
    - route:
        id: nightly-refresh
        from:
          uri: "master:nightly-refresh:quartz:nightly-refresh?cron=0+0+2+*+*+?"
          steps:
            - to:
                uri: https://reports.example.org/refresh
```

Use the same value for `spec.id` and the route's own `id`. It must be unique in the whole service, not only in the
namespace.

**Every instance runs the route.** `master:<group>:` elects one instance to run it. Use it for timers, file pollers and
anything else that must happen once. It needs ZooKeeper, so the `standalone` and `in-memory` profiles reject it with
`Cannot auto create component: master`. They have only one instance, so leave the prefix out there.

A route that cannot be loaded is refused with `400`. An update stops the old route and starts the new one, so there is a
short gap.

Spring `${…}` settings are not replaced in a route. Camel's `{{…}}` placeholders are.

## Add a kind

```yaml
apiVersion: iac.chthonios.org/v1
kind: CustomResourceDefinition
metadata:
  name: DeploymentRequest
spec:
  apiVersion: myteam.example.org/v1
  kind: DeploymentRequest
  aliases: [deployment-request, deployment-requests, depreq, depreqs]
  verbs: [create, update, delete, delete-collection, get, list, approve, reject]
  schema:
    type: https://json-schema.org/draft/2020-12/schema
    schema:
      $id: https://iac.chthonios.org/json-schemas/myteam-example-org-v1-DeploymentRequest
      $schema: https://json-schema.org/draft/2020-12/schema
      type: object
      additionalProperties: false
      properties:
        apiVersion: { const: myteam.example.org/v1 }
        kind: { const: DeploymentRequest }
        metadata: { type: object }
        spec:
          type: object
          required: [service, version]
          properties:
            service: { type: string, minLength: 1 }
            version: { type: string, pattern: '^\d+\.\d+\.\d+$' }
```

Then create one, in a separate request.

```yaml
apiVersion: myteam.example.org/v1
kind: DeploymentRequest
metadata:
  namespace: my-team
  name: checkout-1-4-0
spec:
  service: checkout
  version: 1.4.0
```

Call its custom verb.

```bash
curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' -d '{}' \
  "$IAC/namespaces/my-team/depreq/checkout-1-4-0/approve"
```

A custom verb does nothing by itself. It runs the kind's [advice](resource-reference.md#advice) and sends an event for
[rules](#react-to-changes-with-rules) to act on.

Set `asynchronous: true` when creating an instance starts work that finishes later. The
[worked example](worked-example.md) shows one.

## Index a kind

An index policy lets `where` and `sort` use a field. Its name is the kind's name. Give the kind's `apiVersion` in
`spec`, or existing resources of a custom kind are not indexed.

```yaml
apiVersion: iac.chthonios.org/v1
kind: ResourceIndexPolicy
metadata:
  name: DeploymentRequest
spec:
  apiVersion: myteam.example.org/v1
  items:
    - name: service
      column: s0
      expression: { lang: groovy, expression: "body.spec?.service" }
    - name: created
      column: i0
      expression:
        lang: groovy
        expression: "body.metadata?.annotations?['iac.chthonios.org/created-at']"
```

```bash
curl -sS -G -H "$AUTH" --data-urlencode 'w=service=checkout' -d s=created "$IAC/namespaces/my-team/depreq"
```

Do not put quotes around the value. Existing resources are indexed in the background, so they can be missing from
results for a short time.

A kind has ten text columns, `s0` to `s9`, and ten number columns, `i0` to `i9`.

## Keep revisions

The binding and the policy it names must be in the same namespace.

```yaml
apiVersion: iac.chthonios.org/v1
kind: ResourceLogPolicy
metadata:
  namespace: my-team
  name: one-hundred
spec:
  count: 100
---
apiVersion: iac.chthonios.org/v1
kind: ResourceLogPolicyBinding
metadata:
  namespace: my-team
  name: DeploymentRequest
spec:
  rules:
    - apiGroups: [myteam.example.org]
      resources: [DeploymentRequest]
      scope: Resource
      verbs: [create, update, delete]
  policyRef:
    kind: ResourceLogPolicy
    name: one-hundred
    apiGroup: iac.chthonios.org
```

Later changes are kept.

```bash
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/depreq/checkout-1-4-0/-/revisions?limit=20"
```

A new server has the policies `seven-days`, `one-month`, `six-months`, `one-year` and `seven-years` in `default`, for
bindings in `default`. Those bindings cover every namespace.

## Grant access

See [Roles and bootstrap](rbac.md). On a new server, [secure it](rbac.md#secure-a-new-server) first.

## React to changes with rules

A `RuleSet` holds Drools rules. A `RuleSession` runs the rule sets its selector matches and says which events reach
them.

```yaml
apiVersion: iac.chthonios.org/v1
kind: RuleSession
metadata:
  namespace: my-team
  name: DeploymentRequestOperator
spec:
  kinds:
    myteam.example.org/v1/DeploymentRequest: [create, update, approve, reject]
  ruleSetSelector:
    matchLabels:
      DeploymentRequestOperator: active
---
apiVersion: iac.chthonios.org/v1
kind: RuleSet
metadata:
  namespace: my-team
  name: DeploymentRequestFlow
  labels:
    DeploymentRequestOperator: active
spec: |
  import org.chthonios.iac.model.core.Event
  import org.chthonios.iac.model.core.ResourceEventContext
  import java.util.Map
  global org.chthonios.iac.service.ResourceService resourceService;

  rule "deployment approved"
  when
    $ctx : ResourceEventContext(
             $req : resource,
             verb == "approve",
             resource.kind == "DeploymentRequest",
             resource.metadata.annotations["myteam.example.org/deploy"] == null)
  then
    var service = resourceService.withContext($ctx);
    service.annotate($req, Map.of("myteam.example.org/deploy", "Pending"));
    service.createEvent($req, Event.normal("Deployment approved").withNote($req.metadata.name));
  end
```

Approve the request, then read what the rule did.

```bash
curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' -d '{}' \
  "$IAC/namespaces/my-team/depreq/checkout-1-4-0/approve"
curl -sS -H "$AUTH" "$IAC/namespaces/my-team/depreq/checkout-1-4-0/events"
```

When you write a rule:

- **Make its own change stop it matching.** This rule matches only while the annotation is missing, and then sets it.
  Without that check, the `update` event from the rule's own change can start it again, without end.
- **Call `withContext($ctx)`.** The change is then made as the person who caused the event, with their access.
- **Never store `$ctx`.** It holds the caller's identity, and their passphrase if they used one. Do not pass it to
  `Event.withContext`.
- **Decide from the event alone.** Each event goes to one instance, and each instance has its own copy of the session. A
  rule cannot rely on having seen an earlier event.

Changing a rule set reloads every session. Set its label to another value to switch it off.

## Store a file

```bash
curl -sS -X POST -H "$AUTH" -F 'document=@report.pdf' "$IAC/documents/my-team"
curl -sS -H "$AUTH" -o copy.pdf "$IAC/documents/my-team/report.pdf"
```

The first command stores the file and creates a [`Document`](resource-reference.md#document) resource for it.

## Use the command line

`chth` is the script at the root of the repository. It sends commands to `api-cli`.

```bash
./chth login
./chth ctl apply -f my-config.yaml
./chth ctl get all -n my-team
./chth ctl get Route -n my-team -l tier=backend
./chth ctl get Route -A
./chth ctl history Route/heartbeat -n my-team
./chth ctl delete Route/heartbeat -n my-team
```

Add `-p` to send a `Cryptograph` passphrase instead of signing in.

`control` and `iac` are other names for `ctl`. [The `ctl` commands](cli.md) lists them all.

## Problems

**`400 … not supported for <apiVersion>/<kind>`.** The kind does not have that verb.

**`400 … depreq not supported`.** Nothing has that name. Check the spelling, and that its `CustomResourceDefinition`
exists.

**`400 Ambiguous unspecified apiVersion`.** Two API groups define the kind. Add `?apiVersion=<group>/<version>`.

**`401` or `403`.** See [How a request is authorised](rbac.md#how-a-request-is-authorised).

**A schema reference does not resolve.** A schema's `$id` must be
`https://iac.chthonios.org/json-schemas/<metadata.name>`.

**Nothing reacted to a change.** An update that changes nothing sends no event. Compare the `revision` annotation before
and after.

**A rule does not run.** Check that the rule set's label matches the session's selector and that both are in the same
namespace. Then look for `Error loading ruleSession` in the log. A rule set is compiled when you apply it only if a
session already selects it or it has no labels, so an error can be found later, when the session loads.

**A rule runs without stopping.** Its own change does not stop it matching. Add a check for what it writes.

**A scheduled route runs several times.** It needs the `master:` prefix.

**A resource stays `Pending`.** Its kind is asynchronous, and the rule or service that should finish it has not.
