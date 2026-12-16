# ResourceScope service contract

## Agreement and boundary

The [shared scenarios](../superpowers/notes/2026-12-16-resource-scope.md#shared-behaviour-to-design-against)
and [approved server design](../superpowers/specs/2026-12-16-resource-scope-design.md#observable-contract)
are paired with the adjacent agent-server checkout's approved
`docs/superpowers/specs/2026-12-16-bounded-retrieval-design.md`, **Current approval**,
lines 114–125 (16 December 2026). Both require a consistent authorised basis,
restart on incompatible pages, a single conditional commit, authorised exact
retry and independent visible and protected histories. That agreement assigns
selection, transactional maintenance and wire representation to Chthonios.
The syntax below is the server decision following that checkpoint.

[Executable cases](../../api-iac/src/test/resources/scope/contract/scenarios.yaml)
use synthetic records. Consumers own proposal, criterion, time, attention,
mandate and assurance checks. Carry their exact inputs in the protected
operation. A receipt proves a transaction committed. It cannot prove that
someone examined the evidence. Commit external intent in the same transaction
and deliver separately. Delivery can fail or occur after a later change.

## Obtain and continue

Paths are relative to the configured IAC base. Use authenticated requests
and JSON responses. Apply [service token checks](../decisions/0065-check-tokens-in-each-service.md)
and ordinary IAC read/write permissions before RBAC. Reserve the global
wildcard role for administrators before relying on confidentiality. Unmatched
operations are open on an unmanaged installation.

```http
POST /kinds/ResourceScope/-/observe?apiVersion=iac.chthonios.org/v1
Content-Type: application/json

{"scopes":[{"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScope","namespace":"one","name":"ledger"}]}
```

A nonempty bounded set returns HTTP 200 with the entire canonical vector in
one snapshot. Values in angle brackets stand for opaque values in these
examples. Compare identifiers for equality only. All times use UTC ISO 8601.

```json
{
  "context": {"issuer":"service","domain":"tenant","version":1},
  "token":"<basis>",
  "expiresAt":"2026-12-16T10:15:00Z",
  "entries":[{
    "scope":{"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScope","namespace":"one","name":"ledger"},
    "instance":"<identity>","definition":"<definition-revision>",
    "generation":"<active-generation>","revision":"<collection-revision>"
  }]
}
```

Require `observe` on every scope and all dependencies, including exclusions.
Only fully ready generations qualify. A changed definition, replacement,
invalidation or rebuild breaks continuity even with identical members.
A basis can transfer to another independently authorised principal.
Expire handles at the advertised instant. The service prunes expired state
in bounded batches. Rotate issuer or domain on a rewind or fork.

```http
POST /namespaces/one/ResourceScope/ledger/-/enumerate?apiVersion=iac.chthonios.org/v1
Content-Type: application/json
x-chth-iac-basis: <basis>

{"limit":1}
```

```json
{
  "members":[{
    "address":{"apiVersion":"test.org/v1","kind":"Claim","namespace":"one","name":"orders"},
    "revision":"7","digest":"<sha256>",
    "body":{"apiVersion":"test.org/v1","kind":"Claim","metadata":{"namespace":"one","name":"orders","labels":{"team":"ledger"},"annotations":{"iac.chthonios.org/revision":7}},"spec":{"text":"Orders"}}
  }],
  "coverage":"unknown","cursor":"<continuation>"
}
```

Continue with the same basis, entry, principal and limit and the body
`{"limit":1,"cursor":"<continuation>"}`. Omit the cursor on the terminal
response. Recheck the entire vector and current access on each page. On
`RestartTraversal`, discard the traversal and reconcile again. Permission
changes can invalidate a cursor without advancing any collection revision.
Record each returned revision and digest of the authorised representation.
Untracked fields may change during traversal.

Require `enumerate` and intersect each member's `get` and `list` views.
Return only visible members, without raw IDs, total counts, scan offsets
or empty continuation pages. Only a terminal page with transitive `coverage`
authority can report `complete` or `incomplete`. Otherwise return `unknown`.

## Conditional use

Send the original handle and one unique operation ID on a supported mutation.
Supply the exact API version on every resource and on every named route.

```http
POST /resources?dryRun=false
Content-Type: application/json
x-chth-iac-basis: <basis>
x-chth-iac-operation-id: orders-42

{"apiVersion":"test.org/v1","kind":"Claim","metadata":{"namespace":"one","name":"decision"},"spec":{"proposal":"orders-42","state":"Approved"}}
```

The policy example below additionally requires `refutations`. Include its
qualified address alongside `ledger` in the same observe request and use
that single handle for both traversals and the write.

Use existing IAC bodies and options for resource upsert (single or batch),
named delete, named action, annotations, labels, transform and move. Only
transactionally contained or durable-intent actions qualify. Reject unsupported
conditional routes, actions, combinations and previews before effects.
Never ignore a supplied condition. Treat any affirmative preview flag
(`dryRun`, legacy `drRun` or `x-chth-iac-dry-run`) as a preview.

For SDK and Camel carry the same fields as one operation. Address
`ResourceScope` with `x-chth-iac-api-version`, `x-chth-iac-kind` and
`x-chth-iac-verb` set to `observe` or `enumerate`, adding
`x-chth-iac-namespace` and `x-chth-iac-name` for enumeration. Preserve
existing mutation verbs and their inputs. Use `Resources.observe(headers, body)`,
`Resources.enumerate(headers, namespace, name, body)` and
`Resources.conditional(headers, body)` in the Java SDK. For example, put
`insert-or-update` in the verb header and supply a `CreateResourcesRequest`
to `conditional` to receive an operation receipt. The existing
`insertOrUpdate` has a list result type and rejects private options.
Treat both new headers as private
operation options. Authenticate the caller from trusted service state.
Consume headers once at ingress before ordinary forwarding.
Keep handles and cursors out of URLs, logged inputs, event metadata, metrics,
diagnostics and persisted resources. Exclude sensitive request and response
bodies from logging and caching. Reject repeated or combined header values,
ambiguous selectors and extra fields on scope requests. Never accept an echoed
vector or a caller-supplied principal in place of the handle and credentials.

Check `condition` and observation for every entry, even voluntary ones.
Check all requested and effective permissions and the union of applicable
requirements against **one pre-operation state**, including moves, implicit
writes and intermediate transitions. A missing mandatory basis blocks ordinary
writes too. Only administration of the four native declarations is exempt
from mandatory currency. Preserve RBAC, audit, voluntary conditions and
requirements on other targets in that operation.

| Result | HTTP and JSON |
| --- | --- |
| Commit or authorised exact replay | 200 `{"operationId":"orders-42","issuedAt":"2026-12-16T10:03:00Z"}` |
| Supported preview (`dryRun=true`) | 200 `{"dryRun":true}`, no receipt, mutation, revision change or dispatch |
| Malformed or ambiguous request | 400 `{"error":"InvalidRequest"}` |
| Invalid credentials or independent target denial | Ordinary 401 or 403 without scope details |
| Missing, hidden, stale, incomplete, unavailable or unauthorised scope check, conflicting operation ID | 409 `{"error":"InvalidBasis"}` |
| Failed traversal, including a denied or changed view | 409 `{"error":"RestartTraversal"}` |

A serialization retry retains the original basis. For a lost reply repeat
the exact operation ID, authenticated identity, issuer, domain, route, target,
verb, options, input bytes and token. Recheck current access to every original
target and scope before returning the same receipt, even after self-invalidation.
A changed input cannot reuse a committed ID. Reconcile stale observations
before issuing a new judgement with a fresh ID. An earlier preview reserves
nothing.

## Native declarations

Apply with `POST /resources` and `Content-Type: application/yaml`. The examples
assume a registered synthetic Claim kind and approved typed logical index
`subject`. Use explicit addresses in references. Omitted, empty and `default`
namespaces denote global ownership. A local lookup never falls back to global.
Reject unknown keys and moves of declarations. Keep computed state private.

```yaml
apiVersion: iac.chthonios.org/v1
kind: ResourceScope
metadata: {namespace: one, name: ledger}
spec:
  select:
    rules:
      - apiVersion: test.org/v1
        kind: Claim
        namespaces: [one]
        predicates:
          - {source: Label, key: team, scalar: String, operator: Equals, operands: [ledger]}
  sensitivity:
    - apiVersion: test.org/v1
      kind: Claim
      paths: [[spec, text], [metadata, annotations, review.status]]
      indexes: [subject]
---
apiVersion: iac.chthonios.org/v1
kind: ResourceScope
metadata: {namespace: one, name: refutations}
spec:
  reference:
    source:
      apiVersion: test.org/v1
      kind: Claim
      namespaces: [one]
      predicates:
        - {source: Label, key: relation, scalar: String, operator: Equals, operands: [refutes]}
    sourceIndex: subject
    targetScope: {apiVersion: iac.chthonios.org/v1, kind: ResourceScope, namespace: one, name: ledger}
    targetType: {apiVersion: test.org/v1, kind: Claim}
    targetNamespace: one
---
apiVersion: iac.chthonios.org/v1
kind: ResourceScopeBinding
metadata: {namespace: one, name: share-ledger}
spec:
  source: {apiVersion: iac.chthonios.org/v1, kind: ResourceScope, namespace: one, name: ledger}
  namespace: two
  follows: false
  onward: false
---
apiVersion: iac.chthonios.org/v1
kind: ResourceScopePolicy
metadata: {namespace: one, name: gate}
spec:
  required:
    - {apiVersion: iac.chthonios.org/v1, kind: ResourceScope, namespace: one, name: ledger}
    - {apiVersion: iac.chthonios.org/v1, kind: ResourceScope, namespace: one, name: refutations}
---
apiVersion: iac.chthonios.org/v1
kind: ResourceScopePolicyBinding
metadata: {namespace: one, name: decisions}
spec:
  policy: {apiVersion: iac.chthonios.org/v1, kind: ResourceScopePolicy, namespace: one, name: gate}
  rules:
    - verb: '*'
      target: {apiVersion: test.org/v1, kind: Claim}
      namespace: one
      name: decision
      after:
        presence: Present
        fields:
          - {path: [spec, state], scalar: String, operator: Equals, operands: [Approved]}
```

* Addresses use IAC lookup keys. API versions are exact. Kind, namespace and
  name matching ignores case, including qualified name references. Omitted,
  empty and `default` namespaces identify the same root. Member bodies retain
  metadata spelling for evidence and sensitivity. String values in indexed
  equality joins and predicates remain case sensitive.
* Choose exactly one operation. `select.rules` combines rules with OR and
  predicates within each rule with AND. Use explicit `namespaces`. Only global
  owners with `spec.selectAcrossNamespaces: true` and the matching
  `selectAcrossNamespaces` permission can select outside their namespace.
  A `reference` joins to the qualified target name or, with `targetIndex`,
  to a same-typed logical field. Nulls never join. `union.inputs` and
  `intersection.inputs` take at least two distinct scope addresses.
  `exclusion` takes a `base` address and nonempty `exclusions` list. Reject cycles.
* Predicates use `Label`, `Annotation` or `Index` and scalar `String`, `Boolean`,
  `Number` or `Null` (no null index type). Use `Equals`, `NotEquals`, `In`,
  `NotIn`, `Exists`, `DoesNotExist`, or for ordered fields `GreaterThan`,
  `GreaterThanOrEqual`, `LessThan`, `LessThanOrEqual`. Omit operands for presence.
  Lists of predicates, sensitivity, paths, indexes and fields default to empty.
  Each explicit sensitivity needs at least one path or index. Paths are literal
  segments. Default to every effective mutation. Always count entries and exits.
* A source-owned binding names either a recipient `namespace` or a `recipient`
  scope address. Pin the source definition unless `follows` is true. Require
  explicit `onward` for redelegation. Both default false. No principal rights
  follow. Reapplying an unchanged spec preserves pins. Replacement of a named
  endpoint needs a fresh grant.
* A binding names a local or global policy. Local rules stay local. Global rules
  specify a namespace or `*`. Name defaults to `*`. Use an exact API version
  with any explicit kind. Reject explicit administrative targets even through
  aliases. Optional `before` and `after` tests use `Any` (default), `Present`
  or `Absent` and conjunctive field predicates. Fields require an existing
  state. Missing referenced identities block use until authorised repair.

## Running the cases

Run `ScopeContractTest` with a fresh disposable schema per scenario.
`ScopeContract(engine, services -> adapter)` accepts a client implementing
obtain, page and use against the same service instance. Translate public
errors into the corresponding typed failures and assert exact response
shapes in the adapter tests. The shared checks verify service outcomes and
independently inspect persistence. In the fixture, `STALE` represents the
uniform failed conditional check, including missing requirements. It does
not identify which input failed.

## Paired histories

Give the Secretariat a separate visible scope. Keep protected membership,
basis and review inside the decision authority. Require routine confidential
review even when there is no objection. In both histories the public caller
gets the same permitted result while review is pending. The private reviewer
must see the difference. The application owns this pending response and any
prompts or interruptions. IAC exposes no private activity probe.

Compare ordered response shapes, visible counts, identities, revisions,
digests, bodies, coverage, errors and continuation presence and behaviour.
Reuse the same public observation and cursor across the hidden write. Compare
fresh vector entries exactly. Allow only independently random handles and
issue-relative expiry to vary on fresh issuance. Never erase identifiers or
failure distinctions to force equivalence.
