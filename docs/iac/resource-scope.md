# Resource scopes

A `ResourceScope` names a set of resources, chosen by kind, namespace and labels. The service keeps the set up to date
in the same transaction as each write.

Use a scope when a decision depends on a whole set. You observe the scope and get a **basis**, a handle for the set as
it is now. You list the members, decide, and send the basis with your write. If the set has changed, the write is
refused.

| Kind | Does |
| --- | --- |
| `ResourceScope` | Defines the set |
| `ResourceScopeBinding` | Lets another namespace or scope use it |
| `ResourceScopePolicy` | Lists the scopes that a write must have observed |
| `ResourceScopePolicyBinding` | Says which writes the policy applies to |

**An administrator must turn scopes on first.** See [Activate scopes](resource-scope-operations.md#first-activation).
[Resource scope reference](resource-scope-contract.md) has every field, reply and rule.

The examples use a kind called `Claim`. Values in angle brackets stand for opaque values.

- [1. Define the set](#1-define-the-set)
- [2. Observe it](#2-observe-it)
- [3. List the members](#3-list-the-members)
- [4. Write with the basis](#4-write-with-the-basis)
- [Make the basis compulsory](#make-the-basis-compulsory)

## 1. Define the set

This scope holds every `Claim` in the namespace `one` with the label `team: ledger`.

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
```

Apply it with `POST /resources`. [Native declarations](resource-scope-contract.md#native-declarations) shows all four
kinds.

## 2. Observe it

```http
POST /kinds/ResourceScope/-/observe?apiVersion=iac.chthonios.org/v1
Content-Type: application/json

{"scopes":[{"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScope","namespace":"one","name":"ledger"}]}
```

The reply holds the basis in `token`, and the time it expires.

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

## 3. List the members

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

To get the next page, send the same request with the `cursor` from the last reply. The last page has no cursor. If the
reply is `409` with `RestartTraversal`, throw away what you have read and observe the scope again.

## 4. Write with the basis

Send the basis and an operation ID that you have not used before.

```http
POST /resources?dryRun=false
Content-Type: application/json
x-chth-iac-basis: <basis>
x-chth-iac-operation-id: orders-42

{"apiVersion":"test.org/v1","kind":"Claim","metadata":{"namespace":"one","name":"decision"},"spec":{"proposal":"orders-42","state":"Approved"}}
```

| Reply | Do this |
| --- | --- |
| `200` with `operationId` | Nothing. The write is committed. |
| `409` with `InvalidBasis` | Observe and list again, decide again, and use a new operation ID |
| No reply | Send exactly the same request again, with the same operation ID. It commits once. |

## Make the basis compulsory

A caller can leave the basis out unless a policy requires it. Create a `ResourceScopePolicy` that lists the scopes,
and a `ResourceScopePolicyBinding` that names the writes it covers. A write that matches is then refused without a
current basis for every listed scope.
