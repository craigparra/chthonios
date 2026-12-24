# Resource model

How IAC documents are laid out, changed, found and acted on. For commands, see the [how-to guide](how-to.md).

- [Documents](#documents)
- [Namespaces](#namespaces)
- [Reserved annotations](#reserved-annotations)
- [Verbs](#verbs)
- [Create and update](#create-and-update)
- [Parents and relations](#parents-and-relations)
- [Revisions](#revisions)
- [Selectors](#selectors)
- [Events](#events)
- [Load order](#load-order)
- [API groups, aliases and schemas](#api-groups-aliases-and-schemas)
- [Compared with Kubernetes](#compared-with-kubernetes)

## Documents

```yaml
apiVersion: iac.chthonios.org/v1
kind: Template
metadata:
  namespace: my-team
  name: deployed
  labels:
    channel: mail
  annotations:
    my-team.example.org/owner: jbloggs
spec:
  type: message
  mode: text
  contentType: text/plain
  definition: "Deployed [(${service})]."
```

| Field | Holds |
| --- | --- |
| `apiVersion` | `<group>/<version>` |
| `kind` | The kind, in PascalCase. Requests also accept its [aliases](resource-reference.md#aliases), such as `templates`. |
| `metadata` | `name`, `namespace`, `labels` and `annotations` |
| `spec` | Whatever the kind defines |

Labels are strings, and selectors match them. Annotations hold any JSON value. The service keeps a resource's state in
annotations, and there is no `status` field.

A kind is built in, or it comes from a [`CustomResourceDefinition`](resource-reference.md#customresourcedefinition).
Some kinds are global and have no namespace.

## Namespaces

An absent namespace, an empty one and `default` are the same namespace. Creating a resource in a namespace that does not
exist creates the namespace.

A namespace can have a parent. The parent is named in an annotation.

```yaml
apiVersion: iac.chthonios.org/v1
kind: Namespace
metadata:
  name: web
  annotations:
    iac.chthonios.org/parent-resource: iac.chthonios.org/v1/default/Namespace/my-teams
```

Role bindings in `my-teams` now also apply in `web`. The names themselves mean nothing: `my-teams-web` is not a child of
`my-teams` unless the annotation says so. Bindings in `default` apply everywhere.

**Deleting a namespace deletes everything in it.** `default` cannot be deleted.

## Reserved annotations

The service writes these. All start with `iac.chthonios.org/`.

| Annotation | Holds |
| --- | --- |
| `state`, `state-timestamp` | The lifecycle state, and when it last changed |
| `state-failed-reason` | Why the state is `Failed` |
| `revision` | A number that goes up with each change |
| `created-at`, `created-by` | When the resource was created, and by whom |
| `modified-at`, `modified-by` | When it last changed, and by whom |
| `parent-resource` | The parent, as `<apiVersion>/<namespace>/<kind>/<name>` |
| `resource-relations` | Comma-separated relations, each a reference followed by `/<relation>` |
| `moved-from` | The previous `<name>.<namespace>` after a move |
| `indexes` | Values stored by a [`ResourceIndexPolicy`](resource-reference.md#resourceindexpolicy) |

Times are in milliseconds since 1970. `created-by` and `modified-by` are absent when the caller was anonymous.

| State | Meaning |
| --- | --- |
| `Pending` | Stored, not finished |
| `Active` | Created |
| `Terminating` | Being deleted |
| `Failed` | Something recorded a failure |
| `Completed` | Finished |

Most resources are `Active` by the time the request returns. An instance of a custom kind with `asynchronous: true`
stays `Pending` until something changes it. The [worked example](worked-example.md) uses this.

## Verbs

| Verb | Request |
| --- | --- |
| `create`, `update` | `POST /resources` |
| `get` | `GET /namespaces/{namespace}/{kind}/{name}` |
| `list` | `GET /namespaces/{namespace}/{kind}` |
| `delete` | `DELETE /namespaces/{namespace}/{kind}/{name}` |
| `delete-collection` | `DELETE /namespaces/{namespace}/{kind}` |
| `patch` | Over the bus and from rules. It has no HTTP request. |
| Any other | `POST /namespaces/{namespace}/{kind}/{name}/{verb}` |

A verb must pass two checks.

1. The kind supports it. If the kind's [`ApiGroup`](resource-reference.md#apigroup) lists verbs for it, the verb must be in
   the list. The kind's controller must also implement it. Otherwise the reply is `400`.
2. The caller may use it. See [How a request is authorised](rbac.md#how-a-request-is-authorised).

Custom kinds declare their own verbs. Calling one runs any [advice](resource-reference.md#advice) for it and publishes
an event that rules can act on.

## Create and update

`POST /resources` creates what does not exist and updates what does. The body is one resource or several, as a YAML
stream or a JSON array.

- All the resources in a request are stored, or none are.
- An update replaces the whole `spec`.
- An update that changes nothing leaves the revision alone and sends no event.
- `?dryRun=true` checks the request and returns the result without storing it. It needs the same role as the real request.

## Parents and relations

`POST /namespaces/{namespace}/{kind}/{name}/-/resources` creates resources as children of the one in the path. The child
gets a `parent-resource` annotation and an `ancestor` relation to its parent and its parent's parent.

```http
GET /namespaces/{namespace}/{kind}/{name}/{childKind}
GET /namespaces/{namespace}/{kind}/{name}/-/parent
```

An [`Event`](resource-reference.md#event) is a child of the resource it describes.

## Revisions

The service keeps old revisions of a kind only when a
[`ResourceLogPolicyBinding`](resource-reference.md#resourcelogpolicybinding) covers it. It keeps them for a time or up
to a count.

```http
GET /namespaces/{namespace}/{kind}/{name}/-/revisions?from=&to=&offset=&limit=
```

## Selectors

List requests accept these query parameters. Each can be repeated, and all of them must match.

| Parameter | Short | Matches |
| --- | --- | --- |
| `labelSelector`, `selector` | `l` | Labels |
| `fieldSelector` | `f` | Any field, with an expression |
| `where` | `w` | Indexed columns |
| `sort`, `sortBy` | `s` | Sorts by indexed columns |
| `outputTransformer`, `output` | `o` | Passes the result through a transformer |

`fieldSelector` and `outputTransformer` **run code in the server**, for anyone who may read a resource, so they are off by
default. The server answers `400`, over HTTP and the bus. The `ctl(...)` table still works. Only where you trust every
caller, turn them on with `chthonios.service.iac.request-expressions=true`.

Label selectors take `=`, `==`, `!=`, `<>`, `in (a,b)`, `notin (a,b)`, `key` and `!key`.

`where` and `sort` need a [`ResourceIndexPolicy`](resource-reference.md#resourceindexpolicy) for the kind. Field
selectors do not. They differ in what they do to paging.

| | `where` | Field and label selectors |
| --- | --- | --- |
| Runs | In the database query | In memory, on the page the database returned |
| `metadata.count` | Counts the matches | Counts everything, matching or not |
| Pages | Are full until the last | Can be short, or empty, with more to come |
| Unknown name | `400` | Depends on the expression |

A kind you may not list at all is left out before the page is cut, and `metadata.count` doesn't include it. When you may
read only some resources of a kind, the others are left out after the page is cut. `metadata.count` leaves out those on
this page, but still includes any on other pages. Go by `metadata.continue`, not the count, to know when to stop.

## Events

A committed change sends an event to a topic. Reads and custom verbs send one too.

| Operation | Event verb |
| --- | --- |
| Create | `create` |
| Update that changed something | `update` |
| Patch | `patch` |
| Delete | `delete`, one for each resource |
| Get, list | `get`, and `list` for each item |
| Custom verb | The verb, with its input and result |

The event carries the resource and the identity of the caller. The service's own
[operators](controllers-and-operators.md#operators) receive it and load routes, start rule sessions, refresh caches and
write revisions. Your rules receive it through a
[`RuleSession`](resource-reference.md#rulesession).

A rule that changes a resource causes another event, which can match the same rule. Write the rule so that its own
change stops it matching. See [React to changes with rules](how-to.md#react-to-changes-with-rules).

## Load order

A resource must exist before another refers to it. When you load an empty server from files, use this order.

1. `CustomResourceDefinition`, and any extra `ResourceSchema`
2. `Namespace`
3. `Role`, then `RoleBinding`
4. `ResourceLogPolicy` and `ResourceIndexPolicy`, then `ResourceLogPolicyBinding`
5. `Expression`, `RuleSet`, `Route`, then `RuleSession`
6. Everything else

A role and its binding can be in one request if the role comes first.

Keep one directory for each namespace and one below it for each kind.

```text
resources/
├── default/
│   ├── CustomResourceDefinition/DeploymentRequest.yaml
│   ├── Namespace/my-team.yaml
│   ├── Role/index.yaml
│   └── RoleBinding/index.yaml
└── my-team/
    ├── Role/index.yaml
    ├── RoleBinding/index.yaml
    ├── RuleSet/DeploymentRequestFlow.yaml
    └── RuleSession/DeploymentRequestOperator.yaml
```

Global kinds go under `default`. The service does not read this layout. It is for the script that posts the files.

## API groups, aliases and schemas

The server loads these for its own kinds. You need them only to change the built-in ones, because a
`CustomResourceDefinition` creates its own.

- An [`ApiGroup`](resource-reference.md#apigroup) lists the verbs a kind accepts.
- [`Aliases`](resource-reference.md#aliases) give a kind its other names. Roles may use aliases too.
- A [`ResourceSchema`](resource-reference.md#resourceschema) checks a document before it is stored.

## Compared with Kubernetes

| Kubernetes | IAC |
| --- | --- |
| `status` | Annotations that start with `iac.chthonios.org/` |
| Watch requests and informers | An event topic, and [resource scopes](resource-scope.md) |
| Controllers compare desired and actual state repeatedly | Operators and rules act once for each event |
| `ownerReferences` | `parent-resource` and `resource-relations` annotations |
| Admission webhooks | [Advice](resource-reference.md#advice): a URI, expression, rule set or route |
| Custom controllers | [Rule sets](resource-reference.md#ruleset) |
| Flat namespaces | Namespaces with parents |
| Subresources such as `scale` | Custom verbs |
| A request that no role allows is refused | A request that no role mentions is allowed |
