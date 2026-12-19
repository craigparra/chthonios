# List expansion

How to list resources that other resources refer to, in one request.

## Follow an index policy

A database-backed kind can declare a same-kind relationship in its ResourceIndexPolicy. For a Team hierarchy, add this
declaration alongside the policy's existing index items for `key` and `parentKey`.

```yaml
expansions:
  - name: children
    from: key
    to: parentKey
```

To retrieve Platform and its children and grandchildren, request:

```http
GET /namespaces/teams/Team?apiVersion=expansion.test/v1&where=key%3Dplatform&expand=children&depth=2
```

The database applies `where` to the seed list. Each step looks up rows whose `to` value equals a reached row's `from`
value. An optional `when` names a boolean index on the source row. A false or null guard leaves that resource in the
result and ends its branch. A null join key also ends a branch. Depth counts steps from the seeds, defaults to one and
accepts integers from zero through three.

One API version and kind applies throughout. A namespace-scoped list keeps every hop within that namespace. A kind
list such as `/kinds/Statement?apiVersion=context.chthonios.org/v1` can follow links across namespaces. Use
consistently encoded, fully qualified keys on both sides when a reference includes a namespace or API version.
Equality uses the stored index values, so a lossy or truncated key cannot guarantee resource identity. For a Statement
with literal and reference objects, an `outgoing` relation can use `from: object`, `to: subject`, and `when:
boundedObject`.

The service checks list permission before expanding a resource. A namespace-scoped request follows its existing strict
authorization behavior. A cross-namespace kind list skips inaccessible rows and cannot follow paths through them. The
response counts each reached resource ID once, including the seeds, and applies sorting, offset and limit to the
combined set. Query memory grows with the distinct candidate IDs visited.

Combining expansion with a label or field selector returns HTTP 400. This covers every spelling (`labelSelector`,
`selector`, `l`, `fieldSelector` and `f`), even at depth zero. Use an indexed `where` filter for seed selection.
