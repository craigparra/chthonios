# Reuse schemas and kinds between writes: design

Status: proposed 2026-12-20

## Problem

With the context pack installed, writing one small resource takes about 230 ms. Without the pack it takes about 6 ms.

| Server | Schemas | Kinds | One write, median |
|--------|---------|-------|-------------------|
| Without the pack | 42 | 0 | 5.7 ms |
| With the pack | 757 | 388 | 233 ms |

Both are `standalone` on one machine. The kinds written differ (`Namespace` and `foaf` `Person`), so the first figure is
a guide to the target, not an exact one. In 10 of 11 thread samples taken during writes with the pack, the server was
loading schemas or kinds.

## Why a write loads every schema and kind

1. **A write needs three lists.** `Aliases` resolve the name of the kind. The `CustomResourceDefinition`s say whether the
   kind exists and how to handle it. The `ResourceSchema`s check the fields.
2. **It needs one entry, but the cache loads whole lists.** `ResourceLocalCache` holds each list as one `Snapshot`. One
   schema can refer to others, and a kind can be found by its alias, so the code searches the whole list. With the pack,
   the schemas and the kinds are each about 29 MB as JSON.
3. **A write cannot use the shared copy.** Every write runs in a scope operation, which is one serializable transaction.
   `Snapshot.get()` does not give an operation the shared value, for two reasons:
   - The shared copy can be out of date. Another server's change arrives as an event after it commits. Until then, this
     server would check a write against the old schema.
   - The operation's own copy can hold changes that are not committed. Sharing it would show them to other requests, even
     if the operation then rolls back.

So each request starts with nothing, loads the lists, uses a few entries and discards the rest. Reads are not affected.
They use the shared copy and take about 2 ms.

## How this differs from the last two fixes

`1b96746` (schemas and kinds) and the aliases fix that follows it removed repeats **within** a request. This design
removes repeats **between** requests.

| | Loads of each list | Helps |
|---|---|---|
| Before | Several for each resource | |
| Last two fixes | One for each request | A request with many resources, such as an install |
| This design | One for each change to the list | Every request, however small |

An install sends up to 100 resources in a request, so one load is shared between them. A request with one resource has
nothing to share it with.

The last two fixes needed no new state. A serializable transaction sees fixed data, so a list changes during it only if
the operation changes it. Between two requests anyone can change the list. The server needs a cheap way to ask the
database whether that has happened.

## Design

**Keep a revision number for each list in the database.** A change to a list raises its number in the same transaction. An
operation reads the number and uses the list that this server already holds for that number.

### Store the revisions

A migration adds three rows to `scope_fence`, for H2 and PostgreSQL: `type:schemas`, `type:kinds` and `type:aliases`.

`RepositoryParticipation.capture` already sees every change to a resource, and already tells the operation to forget a
list that it changes. It raises the list's number at the same point, once for each list in an operation.

### Use a held list

`ResourceLocalCache` gains a second holder for each of the three lists, used only by operations. It keeps one value and the
revision it was loaded at. When an operation first needs a list, it:

1. Reads the revision inside its transaction.
2. Uses the held value if the revision matches.
3. Otherwise loads the list, and keeps it in the holder with that revision.

After an operation changes a list, it stops using the holder for that list. It loads its own copy, as it does now, and
never puts that copy in the holder. The next operation sees the new revision and loads the committed list.

Compiled JSON schemas stay with the list they came from, so they are reused too.

### Why this is safe

- **A matching number means matching rows.** The number and the rows change in one transaction, and the operation reads
  both from one serializable snapshot.
- **Operations already run one at a time.** Each starts by updating the `configuration` row of `scope_fence`. On
  PostgreSQL, one that waited for another is rolled back and retried, so it sees what the other committed.
- **Nothing uncommitted is shared.** An operation fills the holder only with a list that it has not changed.
- **A rollback restores the number** with the rows.

Roles, role bindings, namespaces and cryptographs are still loaded for every read in an operation. They decide access,
they are small, and this design does not touch them.

## A server that does not raise the number

An older server on the same database changes a list without raising its number. A newer server would then keep using the
old list. `standalone` runs as one instance, so this concerns only PostgreSQL deployments during an upgrade. Editing the
table by hand has the same effect.

**Proposed:** an event that clears the shared copy also clears the holder. Older servers send these events, so the newer
server is out of date only until the event arrives. Reads already have that delay. The upgrade notes say to stop older
servers before changing schemas or kinds, and to restart every server after editing the table by hand.

A PostgreSQL trigger on `resources` would close the gap completely. It would also put the rule in two places, because H2
needs its own, and add a check to every write. It can be added later without changing the rest.

## Other approaches

| Approach | Why not |
|----------|---------|
| Let operations use the shared copy | A write could be checked against a schema that another server has already replaced |
| Compare the stored `revision` column of every schema | Some saves do not change it, as `DatabaseResourceRepository` notes |
| Load only the entries a write needs | It must follow references between schemas and search aliases in SQL. Each write still compiles its schema |
| Raise the number by a timer | It only limits how long a stale schema is used |

## Cost

- One indexed read for each list that a write uses, and one update for each list that it changes.
- A second copy of the three lists in memory, beside the one that reads use. Measure it before merging. If it is large,
  let reads use the same holder.

## What this does not improve

- **Installing or deleting kinds.** Each change to a kind makes the next request load the kinds again. `uninstall` deletes
  388 kinds in 388 requests, which takes about 21 of its 70 seconds. Deleting several in one request would fix that.
- **Writes that wait for each other.** Operations still run one at a time.

## Tests

On H2 and PostgreSQL, with the counting approach of `OperationReuseTest`:

1. Two operations in a row load each list once.
2. After an operation changes a schema, kind or alias, the next one loads that list again and no other.
3. An operation sees its own change. Another operation does not see it if the first rolls back.
4. Two `ResourceLocalCache`s share a database and no events. A change through one is seen by the next operation on the
   other.
5. A change that does not raise the number is picked up when its event arrives.
6. Roles are still loaded on every read.

Then, on an image with the pack installed: time 40 single writes, a full install and an uninstall, and compare the heap.

## Done when

- A single write with the pack installed has a median under 25 ms on the machine that gave 233 ms.
- Install and uninstall are no slower than with the aliases fix, 165 and 70 seconds.
- The full build passes, and so do the scope tests on PostgreSQL.
