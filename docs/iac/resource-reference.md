# Resource reference

Every built-in kind: what it does, its fields and its verbs. [Resource model](declarative-model.md) describes what all
kinds share.

| Kind | Does |
| --- | --- |
| [`Aliases`](#aliases) | Gives a kind other names |
| [`ApiGroup`](#apigroup) | Lists the kinds in a group and their verbs |
| [`CloudEventDestination`](#cloudevents) | Names a place to send CloudEvents |
| [`Cryptograph`](#cryptograph) | Identifies a caller by passphrase, and encrypts |
| [`CustomResourceDefinition`](#customresourcedefinition) | Adds a kind |
| [`Document`](#document) | Stores a file |
| [`Event`](#event) | Records something about another resource |
| [`Expression`](#expression-and-predicate) | Evaluates an expression |
| [`Namespace`](#namespace) | Groups resources |
| [`Predicate`](#expression-and-predicate) | Evaluates an expression to true or false |
| [`Producer`](#producer) | Sends to a Camel endpoint |
| [`Resource`](#resource) | Holds any configuration |
| [`ResourceIndexPolicy`](#resourceindexpolicy) | Makes fields searchable and sortable |
| [`ResourceLogPolicy`](#resourcelogpolicy) | Says how long to keep revisions |
| [`ResourceLogPolicyBinding`](#resourcelogpolicybinding) | Says which kinds a log policy covers |
| [`ResourcePublicationPolicy`](#cloudevents) and [`ResourcePublicationPolicyBinding`](#cloudevents) | Say which changes to publish, and where |
| [`ResourceSchema`](#resourceschema) | Holds a JSON Schema |
| [`ResourceScope`](#resource-scopes), [`ResourceScopeBinding`](#resource-scopes), [`ResourceScopePolicy`](#resource-scopes), [`ResourceScopePolicyBinding`](#resource-scopes) | Define a set of resources to list and watch |
| [`Role`](#role) | Lists what may be done |
| [`RoleBinding`](#rolebinding) | Says who has a role |
| [`Route`](#route) | Runs a Camel route |
| [`RuleSession`](#rulesession) | Runs rule sets against events |
| [`RuleSet`](#ruleset) | Holds Drools rules |
| [`Template`](#template) | Renders text |

`Role` and `RoleBinding` are in `rbac.chthonios.org/v1`. The rest are in `iac.chthonios.org/v1`.

Unless an entry says otherwise, a kind accepts `create`, `update`, `delete`, `delete-collection`, `get` and `list`, and
belongs to a namespace.

## Response envelopes

A request for one resource returns it. Requests that can return several return a `ResourceList`.

| Field | Holds |
| --- | --- |
| `metadata.count` | How many the query found, before field and label selectors. Leaves out resources on this page that you may not read. |
| `metadata.offset` | Where this page starts |
| `metadata.size` | How many the query returned for this page, without those you may not read |
| `metadata.continue` | `true` if there are more pages |
| `spec.items` | The resources |

When an output transformer returns something other than resources, the kind is `ResultList` and the layout is the same.

## Aliases

Other names for a kind, for use in paths and roles. Names are stored in lower case. A name that is in use is refused.

| Field | Holds |
| --- | --- |
| `spec.apiVersion`, `spec.kind` | The kind |
| `spec.names` | Its other names |

Global. Custom kinds list their aliases in their definition instead.

## ApiGroup

The kinds in an API group, and the verbs each accepts.

| Field | Holds |
| --- | --- |
| `metadata.name` | The group, without a version |
| `spec.versions[].path` | The version, such as `v1` |
| `spec.versions[].resources[].kind` | A kind |
| `spec.versions[].resources[].verbs` | Its verbs |

Global. A verb that is missing from a listed kind is refused. A kind that is not listed at all is not checked here,
and its controller decides.

Read a server's own list with `GET /kinds/ApiGroup`.

## CloudEvents

`CloudEventDestination`, `ResourcePublicationPolicy` and `ResourcePublicationPolicyBinding` send resource changes to
other systems over HTTP. [CloudEvents](knative.md) describes them.

`CloudEventDestination` also accepts `publish`.

## Cryptograph

A passphrase that identifies a caller, and a key for encryption.

| Field | Holds |
| --- | --- |
| `spec.key` | The secret the caller sends in `x-chth-iam-passphrase`. Stored as a digest. |
| `spec.passphrase` | The secret used to encrypt and decrypt |
| `spec.salt` | Salt for the digest. Defaults to `passphrase`. |
| `spec.iterations` | Digest iterations. Defaults to 1. |
| `spec.digestAlgorithm`, `spec.encryptionAlgorithm` | Algorithms. Optional. |

```yaml
apiVersion: iac.chthonios.org/v1
kind: Cryptograph
metadata:
  namespace: my-team
  name: ci
spec:
  key: replace-with-a-long-random-value
  passphrase: replace-with-another-one
```

`key` and `passphrase` are both required. Replies hide `key`, `passphrase` and `salt`. To use it for access, name it
as a [subject](rbac.md#subjects) of a binding in the same namespace.

It also accepts `encrypt`, `decrypt`, `digest` and `bind`. Over HTTP, their input must pass the `Cryptograph` schema, so
use the encryption service for other values.

## CustomResourceDefinition

Adds a kind, with its own schema, verbs and aliases.

| Field | Default | Holds |
| --- | --- | --- |
| `spec.apiVersion` | | The kind's `<group>/<version>` |
| `spec.kind` | | The kind |
| `spec.aliases` | None | Other names |
| `spec.verbs` | The six standard verbs | Every verb it accepts, including the standard ones |
| `spec.global` | `false` | `true` if instances have no namespace |
| `spec.asynchronous` | `false` | `true` to leave new instances `Pending` and deleted ones `Terminating`, for a [rule](worked-example.md#2-add-the-rules) to finish |
| `spec.schema.type` | | `https://json-schema.org/draft/2020-12/schema` |
| `spec.schema.schema` | | The JSON Schema for a whole instance |
| `spec.advice` | None | [Actions](#advice) to run before or after a verb |

Global. [Add a kind](how-to.md#add-a-kind) has an example.

The definition creates the kind's schema, aliases and API group entry. Deleting it removes them.

> **Deleting a definition does not delete its instances, and is not refused while they exist.** They stay in the database,
> and requests for them fail with `not supported`. Apply the definition again to reach them. Delete the instances first if
> you do not want them.

### Advice

Advice runs inside the request. Use it to check or change a resource before it is stored, or to pass a request on.

```yaml
advice:
  - advice: before
    verbs: [create, update]
    actions:
      - uri: https://validator.example.org/check
```

`advice` is `before` or `after`. Each action has one of these.

| Field | Does |
| --- | --- |
| `uri` | Posts to a Camel endpoint as JSON, and uses the reply |
| `expression` | Evaluates an expression, given as `lang` and `expression` |
| `ruleSet` | Fires the rules in this text |
| `routeRef` | Sends to the address that a `Route` listens on |
| `expressionRef` | Evaluates an `Expression` |
| `ruleSetRef` | Fires the rules in a `RuleSet` |

References are written `name`, for the same namespace, or `name.namespace`.

- Actions run in order. Each gets the result of the one before, and the last result is what continues.
- For the standard verbs, the result must be the resource. For a custom verb it is the verb's input.
- Only the first entry that matches the phase and verb runs.
- A `400`, `401` or `404` from an HTTP endpoint stops the request with the same kind of error.
- `${…}` settings are not replaced in a URI.

The endpoint receives the caller's identity, the verb and the resource's coordinates as headers. It does not receive the
caller's groups.

## Document

A file. The resource describes it, and the content goes to a document store.

| Field | Holds |
| --- | --- |
| `spec.store` | The store |
| `spec.path` | The path in the store |
| `spec.contentType`, `spec.encoding` | What the content is |
| `spec.data` | The content, if sent in the resource |
| `spec.size`, `spec.contentId`, `spec.sha256` | Set by the service |

| Request | Does |
| --- | --- |
| `POST /documents/{namespace}` | Uploads a file as the form field `document` |
| `POST /documents/{namespace}/{kind}/{name}` | Uploads a file as a child of a resource |
| `GET /documents/{namespace}/{name}` | Downloads it. With `chthonios.service.iac.document.sandbox=true`, a browser runs no script in it |

## Event

Something that happened to another resource. Rules create events with `createEvent`, which makes the event a child of
the resource and gives it a name.

| Field | Holds |
| --- | --- |
| `spec.type` | `Normal`, `Warning` or `Error` |
| `spec.reason`, `spec.note` | What happened, in short and at length |
| `spec.action`, `spec.reporter` | What was being done, and by what |
| `spec.time` | When, in milliseconds |
| `spec.context` | Any other data |
| `spec.series.count`, `spec.series.lastObservedTime` | How often it has happened, and when it last did |

List a resource's events with `GET /namespaces/{namespace}/{kind}/{name}/events`. Events are indexed from the start.

## Expression and Predicate

A named expression to evaluate.

| Field | Holds |
| --- | --- |
| `spec.lang` | `groovy`, `python`, `js`, `jq`, `jsonpath`, `spel` or `simple` |
| `spec.expression` | The expression. The input is `body`. |

```yaml
apiVersion: iac.chthonios.org/v1
kind: Expression
metadata:
  namespace: my-team
  name: display-name
spec:
  lang: groovy
  expression: "body.service + ' ' + body.version"
```

`Expression` accepts `evaluate` and returns the result. `Predicate` accepts `matches` and returns `true` or `false`.

```bash
curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"service":"checkout","version":"1.4.0"}' \
  "$IAC/namespaces/my-team/expressions/display-name/evaluate"
```

Expressions run inside the service. Give `create` and `update` on them only to people you trust with the server. The
same goes for rule sets, routes, templates and index policies.

## Namespace

A group of resources. It has no `spec`. [Namespaces](declarative-model.md#namespaces) covers parents and deletion.

Global.

## Producer

A named Camel endpoint.

| Field | Holds |
| --- | --- |
| `spec.uri` | The endpoint |

`request` sends the input and returns the reply. `send` sends it and does not wait for one.

## Resource

Any document. `spec` is not checked. Use it for configuration that rules and routes read.

## ResourceIndexPolicy

Copies values from each resource of a kind into database columns, so that `where` and `sort` can use them.

| Field | Holds |
| --- | --- |
| `metadata.name` | The kind |
| `spec.apiVersion` | The kind's API version. Defaults to `iac.chthonios.org/v1`, so set it for any other kind. |
| `spec.items[].name` | The name to use in `where` and `sort` |
| `spec.items[].column` | `s0` to `s9` for text up to 512 characters, `i0` to `i9` for whole numbers |
| `spec.items[].expression` | `lang` and `expression`, with the resource as `body` |
| `spec.expansions` | Relationships for [list expansion](list-expansion.md) |

Global. Creating or changing a policy indexes existing resources in the background. `reindex` does it again.

[Index a kind](how-to.md#index-a-kind) has an example. For a free-text search, join several fields into one column in
lower case.

## ResourceLogPolicy

How many revisions to keep, or for how long.

| Field | Holds |
| --- | --- |
| `spec.duration` | A time, such as `7d`, `1M` or `1y` |
| `spec.count` | A number of revisions |

## ResourceLogPolicyBinding

Which resources a log policy covers.

| Field | Holds |
| --- | --- |
| `spec.rules` | [Rules](#rules) that select kinds and verbs |
| `spec.rules[].scope` | `Resource` to apply the limit to each resource. `Kind` to apply it to all of them together, which is the default. |
| `spec.policyRef` | The policy, in the same namespace |

A binding in `default` covers every namespace. If several policies apply, the longest limit is used, and `Resource`
rules take the place of `Kind` rules. A binding cannot be updated. Delete it and create it again.

## Resource scopes

`ResourceScope`, `ResourceScopeBinding`, `ResourceScopePolicy` and `ResourceScopePolicyBinding` define a set of
resources that a client can list and watch as one. [Resource scopes](resource-scope.md) describes them.

`ResourceScope` also accepts `observe`, `enumerate`, `coverage`, `condition`, `selectAcrossNamespaces` and `grant`.

## ResourceSchema

A JSON Schema, using draft 2020-12. Other schemas can refer to it.

| Field | Holds |
| --- | --- |
| `spec.type` | `https://json-schema.org/draft/2020-12/schema` |
| `spec.schema` | The schema |

`$id` must be `https://iac.chthonios.org/json-schemas/<metadata.name>`. References use that address.

`GET /json-schemas/{name}` returns the schema itself, with the server's own address in place of that one.

## Role

What may be done. [Roles and bootstrap](rbac.md) explains how roles work.

| Field | Holds |
| --- | --- |
| `spec.rules` | [Rules](#rules) |

A role cannot be deleted while a binding uses it.

### Rules

`Role` and `ResourceLogPolicyBinding` use the same rules.

| Field | Holds |
| --- | --- |
| `apiGroups` | Groups without versions, or `*` |
| `resources` | Kinds or aliases, or `*` |
| `verbs` | Verbs, or `*` |
| `resourceNames` | Names. Optional. All names match without it. |

## RoleBinding

Who has a role.

| Field | Holds |
| --- | --- |
| `spec.roleRef` | `kind: Role`, its `name` and `apiGroup: rbac.chthonios.org`. The role must be in the same namespace. |
| `spec.subjects` | The [subjects](rbac.md#subjects) |

A binding cannot be updated. Delete it and create it again.

## Route

A Camel route that runs on every instance.

| Field | Holds |
| --- | --- |
| `spec.id` | The route's ID, unique in the service |
| `spec.dsl` | `yaml`, or another Camel DSL that is installed |
| `spec.definition` | The route, as a YAML list or as text |

[Add a Camel route](how-to.md#add-a-camel-route) has an example and covers `master:`.

The API group lists `start` and `stop`, but the service does not implement them. They return `400`.

## RuleSession

A running Drools session.

| Field | Holds |
| --- | --- |
| `spec.kinds` | A map from `<apiVersion>/<Kind>` to a list of verbs. A kind with no list gets all verbs. Without `kinds`, the session gets every event. |
| `spec.ruleSetSelector` | `matchLabels` and `matchExpressions` that select rule sets |

A session with a namespace selects rule sets in that namespace. [Rule
sessions](controllers-and-operators.md#rule-sessions) describes how events reach it.

## RuleSet

Drools rules.

| Field | Holds |
| --- | --- |
| `spec` | The rules, as text |

[React to changes with rules](how-to.md#react-to-changes-with-rules) has an example. Declare the globals you use.

| Global | Type |
| --- | --- |
| `resourceService` | `org.chthonios.iac.service.ResourceService` |
| `resourceRepository` | `org.chthonios.iac.service.ResourceRepository` |
| `resourceRegistry` | `org.chthonios.iac.service.ResourceRegistry` |
| `knative` | `org.chthonios.iac.sdk.ResourceKnativeEvent` |
| `cloudEventSource` | `java.lang.String` |
| `applicationContext` | `org.springframework.context.ApplicationContext` |
| `environment` | `org.springframework.core.env.Environment` |

`resourceService.withContext($ctx)` acts as the person who caused the event. `resourceRepository` reads and writes the
database **without checking roles**.

`fire` runs the rules once against the input and returns it.

## Template

A Thymeleaf template.

| Field | Holds |
| --- | --- |
| `spec.type` | A name for the sort of template. Required. |
| `spec.mode` | `text`, `html` or `js` |
| `spec.contentType` | The content type of the result |
| `spec.definition` | The template |

`process` renders it with the input as its variables. `[(${name})]` inserts one. `header` and `footer` are also
available, and hold the standard mail layout.

```bash
curl -sS -X POST -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"service":"checkout"}' "$IAC/namespaces/my-team/templates/deployed/process"
```
