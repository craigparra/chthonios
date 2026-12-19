# ResourceScope and conditional operations in Chthonios IAC

16 December 2026 · Chthonios server · Approved by Craig, including the proposed defaults

The [implementation plan](../plans/2026-12-16-resource-scope.md) covers the server changes and contract tests.

## The guarantee

A reviewer reconciles the Orders plan against Ledger. A specialist adds a counterexample and its notification disappears. No previously examined resource changed. Approval must still fail if that write committed first. If approval committed first it was valid at that point. A change confined to Billing leaves that basis usable.

For each protected operation there must be a single point in the database transaction order at which the caller has authority, all mandatory requirements hold and every supplied observation is current, immediately before the operation's own effects. Either all its database effects commit together or none do. A successful operation can invalidate its own basis. A decision basis records observed collection state. It cannot prove that anyone read the evidence or reached a sound conclusion.

The [server brief](../notes/2026-12-16-resource-scope.md) and the [agent-server decisions](../../../../chthonios-context-agents-server/docs/superpowers/notes/2026-12-16-bounded-retrieval.md#keeping-a-decision-current) set the boundary. IAC maintains collections for arbitrary resource kinds. RDF meaning, evidence adequacy, mandates, reviewer assurance, attention and workflow decisions stay with consumers. No dependency on a context pack, agent server, event delivery or active commissions. No historical browsing service or distributed transaction with an external system.

## Approaches

| Approach | Benefit | Cost |
| --- | --- | --- |
| Repository owns enforcement and membership | Covers writes close to SQL | The repository would have to reconstruct the requested verb, principal, operation boundary and external effects. |
| **Transaction coordinator with mandatory repository participation** | Orders policy checks, resource writes and derived state in one operation, including calls that touch multiple resources | Requires every writer and protected controller to participate. |
| Database routines own membership | Strong storage coverage | Duplicates typed predicate and reference semantics across Java and database implementations. |

Chose the coordinator. Use the existing Spring, JDBC and IAC controller infrastructure. A native kind lets the server protect maintenance, lifecycle and custom operations independently of dynamic controller chains. A core CRD would still need this trusted implementation. Keep the ordinary RBAC convention for global and local declarations. Splitting these into separate kinds would duplicate the vocabulary.

## Declarations and authority

Register four built-in kinds in `iac.chthonios.org/v1`, including registry, schema, API group, RBAC verb validation and discovery support. Use [the existing namespace convention](../../../api-iac/src/main/java/org/chthonios/iac/model/core/Namespace.java). Omitted namespace, empty namespace and `default` identify the global declaration. Normalize before lookup and authorisation. Use explicit qualification in cross-namespace references. Never fall back from a missing local target to a global namesake.

| Kind | Owner and effect |
| --- | --- |
| `ResourceScope` | Owns a reusable definition. The server maintains membership and revision state separately. |
| `ResourceScopeBinding` | The source owner grants another named scope or a namespace permission to compose a named source scope. |
| `ResourceScopePolicy` | Names the minimum set of scopes that must be current. |
| `ResourceScopePolicyBinding` | Applies a referenced policy to operations matching its rules. |

Use ordinary `Role` and `RoleBinding` for principal permissions, including existing wildcards, inheritance and default-open behaviour. [ResourceAuthenticator](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceAuthenticator.java) allows unmanaged operations, including the absence of a matching rule. A global wildcard root role bound only to intended administrators establishes a protected baseline. Additional grants are additive. Document and test both deployment modes. Deploy that baseline before relying on confidentiality. A scope binding grants no principal rights.

- Creating, updating or deleting a declaration uses its usual IAC permissions. Direct selection in a namespaced scope covers its exact namespace. To include another namespace use a delegated named scope, even for a parent or child namespace.
- Global ownership alone enables direct selection of global resources. Direct selection across namespaces requires an explicit declaration of that intent, a separate auditable platform permission and an explicit target namespace per rule. Apply normal RBAC semantics to this verb. Verify on creation and revision, including changes through patch or transform. Record the approving actor and coverage. As a proposed default, treat this as authorising persistent configuration, as with other IAC declarations. Revoking an author's edit privileges does not erase a committed declaration.
- Scope observation, enumeration and conditional use are separate RBAC operations. Direct conditional use also requires observation. Check observation transitively through **all** dependencies, including exclusions and unmatched branches. A grant to observe can reveal activity even without member read access. A resource read grant alone supplies no special scope authority. Because observation expressly permits disclosure of activity, the deployment owner must control direct selection, index policy administration and observation together. Independent scopes can overlap without a dependency edge. IAC cannot infer confidentiality from that overlap. Isolate private challenges in a namespace with restricted selection and grants, and test all public scopes for accidental overlap.
- Bind delegation at the source. A namespace grant covers that exact owner namespace. A named recipient grant binds the recipient identity. A grant may pin a source definition revision or explicitly follow later revisions of that same identity. Propose pinning by default. A pinned grant ceases to qualify on definition change. Recreating either named endpoint requires a new grant. To support bootstrap, permit an otherwise well-formed dependent definition to wait for a grant without being usable. Resolve references privately without exposing hidden targets.
- Onward delegation is off by default. For each crossing require a valid grant and permission to pass on every upstream contribution being delegated again. Evaluate the full chain, including local compositions between crossings. Alternative valid grants can preserve authority. Revoke a path immediately when it loses its last sufficient grant. Retain affected definitions, invalidate their use transitively and reconcile before reactivation. No silent subtraction of members.
- Policy attachment never conveys composition, observation or member access. Protect the policy, its binding and all source declarations through RBAC. A principal able to remove a mandatory binding can change enforcement. Audit these administrative changes.

### Identity and revisions

A qualified name locates a declaration. Bind actual dependencies to a durable, non-reused instance identity. A scope's authored definition revision changes with its effective specification. Keep it distinct from ordinary resource metadata stamps, the collection revision and a server-maintained generation for rebuilds and dependency changes. Use equality of opaque identifiers, independent of wall time. Never recycle old bases after restore, recreation or rollback of a deployment. Rotate the issuing context on a database fork or rewind.

A change to a dependency's definition, identity, index semantics or validity invalidates downstream bases even when the resulting membership is unchanged. Revalidate and rebuild as needed. Propagate a change of **definition or validity** independently of an ordinary change to a contributing collection. A downstream basis need not expose or compare every upstream collection revision. Doing so would defeat independent sensitivity. Do not automatically rebind a broken identity by name. For moves or renames of these four declaration kinds, propose requiring authorised deletion and creation until the generic move path checks source and destination safely. Ordinary member moves remain supported.

## Membership model

A scope has exactly one of five operations. Each yields a set of resource instance identities. Use named intermediate scopes for more complex logic. Reject cycles, including reference edges and cycles introduced by resolving pending definitions. Validate concurrent graph edits against one serial order.

| Operation | Result |
| --- | --- |
| Select | Union of flat rules. Each rule requires one exact `apiVersion` and canonical `kind`. All its predicates must hold. |
| Union | Members of any named input. |
| Intersection | Members of every named input. |
| Exclusion | Members of a named base minus the union of named exclusions. |
| Reference | Candidates matching a source rule with at least one matching member of a named target scope. Return the source resource. |

Require nonempty inputs. Propose at least two distinct inputs for union and intersection. Store an explicit base for exclusion. Deduplicate by resource identity. Test differences of the final set, including overlapping branches. A change of witness, with the same member still present, does not by itself change membership.

Use structured predicates independent of list-query `ResourceSelectors`. No output transformations, post-page filters, user scripts or unbounded expression evaluation. Membership predicates address label keys, annotation keys and qualified logical index fields. Reject unknown keys in the declaration schema, incompatible operand types and unsupported operators. Label and annotation keys in predicates are literal data keys. A missing key in a resource is valid.

| Operators | Semantics |
| --- | --- |
| `Equals`, `In` | Typed equality with one operand or any member of a nonempty typed list |
| `NotEquals`, `NotIn` | Value must be present and fail the corresponding positive test |
| `Exists`, `DoesNotExist` | Presence or absence. For logical indexes, null is absent. Zero, false and empty strings are values. |
| `GreaterThan`, `GreaterThanOrEqual`, `LessThan`, `LessThanOrEqual` | Compare present values of compatible ordered indexed types |

Use exact typed comparisons without implicit string conversion. Propose key presence for metadata, with scalar comparisons only. Keep namespace and kind normalisation consistent with IAC. A missing index declaration, failed evaluation or incompatible type is never evidence of absence.

Reference selection qualifies both ends by type and namespace. Support an indexed reference to a target's qualified name (API version, kind, namespace, name) and typed equality of a source index and a target index. Null never joins to null. Do not infer namespaces from untrusted values. For a name-based reference a move removes the old match and can add a new one. A replacement at the old address can match anew. This is distinct from the instance identity used in grants and bases. A target scope may contain other types. Only the declared target type and namespace participate.

For example, `ledger-dependencies` selects claims. `ledger-refutations` selects Statements whose predicate is `eval:refutes` and whose indexed object equals a qualifying claim identifier. `ledger-statuses` uses the corresponding subject relationship. A claim entering the first scope can admit existing refutations and status Statements in the same transaction. Two matching claims still produce one refutation member. Removing the last witness removes it. These are application declarations. IAC has no built-in meaning for these predicates.

### Sensitivity and propagation

Every entry or exit advances the collection revision. For continuing members the default is every effective mutation, including an actual write that leaves the ordinary revision unchanged. A true no-op, failed write, rollback or dry run contributes nothing. A byte-identical internal reindex is maintenance. A changed logical index used by a scope requires reevaluation.

A scope may narrow sensitivity independently for each qualified member type. Compare deterministic direct paths (including nested spec fields, labels and annotations) and logical index results. Distinguish missing paths from present values. Propose literal path segments and structural equality, with no scripts or filters. Reject duplicate type declarations and empty path/index selections. Unspecified types keep the default.

Compute the old and new sets using the whole operation's before and final states. Reevaluate predicates on both sides of removals, moves and field changes. Propagate changed values, join keys and membership through the dependency graph even if an intermediate scope's revision is unchanged. A dependent evaluates its own sensitivity on its own resulting members. For example, a score change can advance `order-readiness` even if `ledger-dependencies` tracks only triples. A contributor's revision alone never forces the composite to advance. Propose one fresh revision per affected scope per atomic commit, covering every observable change in that commit. A subsequent reversal must produce another fresh revision.

## Storage and the write path

Use private relational state in the IAC database. Supply migrations for the existing PostgreSQL and H2 schema families. Keep computed state out of the ordinary declaration body, annotations, change stream and resource log. Otherwise maintenance could select itself or bypass observation controls.

| Durable state | Required access paths and invariants |
| --- | --- |
| Scope instance, generation, definition, lifecycle and revision | Unique current identity at a qualified address. Compare or fence a current generation transactionally. |
| Compiled rules and dependencies | Lookup by qualified type, namespace, predicate key/value or range, logical index and dependency identity. Include absence, negative and type-only candidates. Maintain forward and reverse dependencies. |
| Membership | Unique scope generation and resource ID, inverse index by resource, stable traversal order. Maintain per-input contributions or equivalent witness counts. |
| Reference indexes | Lookup by qualified relation and typed value in both directions. Index eligible source candidates even when they currently have no target. |
| Requirements and authority | Index policy bindings by affected type, namespace, name and verb, including wildcard buckets. Version the applicable configuration so concurrent edits and newly applicable rules cannot be missed. |
| Recovery and delivery | Durable dirty generations, rebuild checkpoints and change records, private conditional operation records and pending external intents. |

Proposed trust boundary for indexing. Existing `ResourceOutputTransformerRoutes` can evaluate Groovy. Only admit index producers approved for deterministic, bounded, side-effect-free, retry-safe evaluation by the platform administrator. Bind approval to the actual expression and implementation version. A changed producer must qualify before automatic rebuild. Trusted installation is an operational assertion, with no attempt to prove arbitrary scripts safe. Check every producer that can run inside a protected operation, including implicit writes. Reject unsafe operations before evaluation. Never execute expressions supplied by a scope author.

The existing [resource table](../../../api-iac/src/main/resources/db/migration/iac/postgres/V1.0.0.001__schema.sql) stores labels and annotations as bytes. Maintain dedicated lookup projections where needed. Resolve logical field names through the qualified `ResourceIndexPolicy`. Copy required join and lookup keys into indexed storage when physical columns or existing indexes cannot serve the lookup. Never infer complete membership by filtering a fetched page. Bound candidate buckets for broad rules as well as individual graph edges. Do not scan all scopes, resources or commissions per write.

### Mandatory participation

[ResourceService](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceService.java) loops over batch inputs and some collection deletes, dispatches custom verbs to controllers and may publish after commit. [ResourceServiceTransactions](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceServiceTransactions.java) wraps selected methods such as move, annotate, label, link and transform. These existing boundaries alone do not cover all consequential operations.

The coordinator owns the outermost database transaction for an operation. Carry its authenticated caller, requested verb, supplied basis, dry-run flag, before images, effective mutations and deferred effects through nested calls. A protected batch, including implicit namespace creation, must commit as a unit or be refused before starting. Preserve the same boundary for multi-resource verbs, bulk deletes and child updates. A controller cannot escape through an independent transaction. Roll back checked exceptions as well as runtime failures.

Instrument [DatabaseResourceRepository](../../../api-iac/src/main/java/org/chthonios/iac/service/repository/DatabaseResourceRepository.java) at all write paths, including unchecked stores, indexed creates and updates, delete, move and conditional reindex. Capture old state before mutation and evaluate the actual persisted result after merging annotations, defaults, transformations and index computation. A standalone repository caller must enter an identified coordinator operation or be rejected. Include internal jobs and direct controller writes. No implicit authority for maintenance callers. Restrict out-of-band SQL writes operationally. Drain incompatible writers before enabling the capability during rollout.

### Ordering and concurrency

Proposed implementation uses serializable database transactions with shared serialization points on checked scope generations, plus indexed configuration fences for applicable definitions, policy, grants, index generations and RBAC. Every writer changing one of these facts participates in the same protocol. For two transactions competing on a scope, take conflicting locks or perform conditional writes on the same current row, so an approval waiting behind an earlier commit must see it or retry. Do not rely on snapshot reads alone. Use canonical ordering by stable key when acquiring multiple fences. Use a protected configuration range or epoch even when a lookup currently returns no rules. A newly created binding cannot slip past a cached negative answer.

1. Establish the operation and validate requested authority, including any supplied token. Load authoritative configuration in the transaction. Validate cached plans and grants against current durable versions. Snapshot the required pre-operation values before changing them.
2. Evaluate requested verb requirements. Stage only rollback-safe work. Collect every effective mutation, including intermediary transitions that trigger policy, both addresses of moves and direct writes nested in a custom action. Also match the net transition for each resource identity, from its first before image to its final state. A parent action moving a child from Pending through Processing to Approved must satisfy the child's Pending-to-Approved requirement. Check source and destination authority. Preserve the original state for currency checks even when writes occur during staging.
3. Match all applicable policies against the pre-operation configuration. Check the union of required scopes and every voluntarily supplied entry against the pre-operation collection state, current definition and generation. Check current permissions independently. Never allow changes to policy or grants within this operation to weaken its own prerequisites. Reject ambiguous combinations of authority edits and protected use.
4. Derive the affected graph from old and new keys and inverse memberships. Process in dependency order with deltas consolidated per resource. Maintain member rows, reference counts, revisions, invalidations, recovery records and approved external intents in the same transaction. Protect checked and changed rows and revalidate discovery if a concurrent change invalidates the plan. A failed check rolls everything back.
5. Commit once. Release publication and cache notifications only after success. On serialization conflict restart the entire operation at the outer boundary with the **original** basis and no externally visible intermediate effects. Never silently issue a fresh basis to retry an approval. A stale basis requires reconciliation.

The design requires equivalent ordering for every supported database. Verify real isolation and contention behaviour in integration tests. A database incapable of the required isolation and fencing must reject protected execution. Cross-service IAM cannot be locked by an IAC transaction. Check effective credentials and external membership at use time, use versioned authority where available and fail closed on unavailable required checks. The atomic ordering guarantee covers IAC-owned state. It cannot order an independent remote revocation with the local commit.

### Bounded work and rebuilds

Configure deployment-level limits under the IAC service properties. Benchmark before choosing numbers. Bound direct inputs, predicate complexity, graph depth, reverse fan-out, reachable closure, candidate bucket sizes, synchronous work and rebuild budgets. Validate worst-case structural reach at admission, including concurrent edits. Reject declarations exceeding structural limits. Give all writers compatible limits.

Separate the bounded dependency lookup from potentially unbounded member expansion. If maintenance exceeds its runtime work budget, commit the resource mutation with a durable invalidation of affected roots and their dependants. Use a bounded closure or a dependency fence checked on every use so no consumer can use an unvisited descendant. If a candidate bucket itself overflows, fence the whole affected partition before leaving the lookup. Reserve enough capacity to persist invalidation independently of the delta budget. Abandon partial maintenance of the affected generations. If even the fence cannot be recorded atomically, roll back. Never commit a stale usable scope.

Proposed lifecycle is `Building`, `Ready`, `Invalid` and `Failed`. Only `Ready` with all dependencies valid can issue a basis or support a commit. Preserve declarations and private diagnostics. No partial enumeration while unavailable.

- For initial creation, excessive propagation, restored authority or a compatible index change, start a fresh generation. Atomically register durable change capture before taking a consistent snapshot. Take the snapshot and its change boundary together, accounting for already-running writers. For example, serialize capture registration and snapshot handoff with participating partition writers, then release them once the snapshot is established.
- Build shadow membership, references and candidate projections from that snapshot. Capture subsequent relevant committed mutations transactionally, independent of notifications or optional resource logs. Use a gap-free committed position per affected partition or an equivalent replay protocol. A preallocated sequence number alone cannot establish commit order. Replay complete transactions idempotently, including deletes, moves and before images. Retain records until every live rebuild using them advances.
- At activation, fence participating writers briefly, drain the remaining changes and verify the definition, index, grants, upstream generations and capture coverage. Atomically install the complete generation with a fresh revision, even for identical membership. Restart on incompatible input changes or lost history. Resume safely after crashes, bound retention and surface repeated failure to authorised operators. A failed or lagging rebuild stays unavailable.
- Follow compatible index-policy edits automatically. Invalidate affected scopes when the edit commits, before existing background reindex work. Require durable evidence that all indexed rows reflect the new policy before activating, including concurrent creates and saves. Missing or incompatible indexes and failed evaluation keep the scope unavailable. Recovery never edits the authored definition or revives an old basis.

## Observable contract

Agree these behaviours with the agent-server workstream before either side fixes a wire format. Operation names below describe capabilities. HTTP paths, header names, token encoding, exact YAML keys and status codes remain open. The controlled service and live server should run the same contract scenarios.

### Acquire a basis

Request a nonempty bounded set of qualified named scopes. Authorise the entire request and read it in one consistent database snapshot. Return either a complete result or a suitably protected failure. Return an inspectable vector and one protected server-issued token for that exact vector. Every entry identifies the scope address, instance, definition revision, active generation and collection revision. Include an issuing context identifying the logical service and isolation domain. Do not expose restricted dependency internals.

Propose an opaque, high-entropy handle to an immutable server-side record shared across replicas. Bind the whole canonical vector to the issuer and token version. Validate exact agreement if a vector is echoed. Do not log handles. Bound storage with an advertised expiry and removal policy. Expired, unknown, forged, mismatched and wrong-context tokens cannot authorise a commit. The same basis may be used by another independently authorised principal and reused while current. It is neither a login credential nor a single-use approval. Never send it to an unauthorised recipient.

### Enumerate and reconcile

Start enumeration for one named entry under the acquired basis. Check the original full vector on every page in the same consistent read as the membership and resource fetch. Use stable keyset order by immutable member ID. Bind an opaque continuation to the basis, entry, traversal principal, query, access context and last scanned key. Protect it against alteration and cross-principal reuse. Pagination has no retained historical resource snapshot. Only the decision basis is transferable.

Require enumeration authority and enforce underlying resource reads. Propose requiring both `list` and `get` for each returned member. Honour both controller paths' restrictions, including redaction. Return at most the authorised `get` representation with any additional list restrictions applied. Omit denied members. If controller advice cannot run safely in the snapshot or the restrictions cannot be combined, fail traversal without attesting coverage. Never fall back to raw database rows. Return each visible resource with its exact observed identity and revision. Where revisions can remain unchanged, include an additional fingerprint of the authorised representation for exact evidence. Never expose a digest over hidden fields. Narrow sensitivity permits untracked values to change during traversal. A visible member's returned state is what was examined on that page.

Track coverage over the whole traversal. Only the terminal page can attest complete coverage. Return `incomplete` when some members were inaccessible and the caller is permitted to know this. Otherwise return `unknown` for callers lacking coverage disclosure authority regardless of whether any member was hidden. Propose a separate RBAC verb for coverage disclosure, checked transitively. Keep hidden identities, scan offsets, raw totals and per-page omission counts private. Present pagination in terms of visible results. Avoid empty continuation pages or cursor contents revealing hidden rows. Do not treat a terminal cursor as proof of complete coverage.

Check a separate access fingerprint on each page, covering the caller's effective identity, entitlements, relevant roles, bindings, namespace parents and applicable external group membership. Recheck access in the page read. Restart on relevant authority change, stale basis, invalid cursor or inability to establish continuity. A conservative restart is acceptable within the relevant security domain. Never include protected activity in public invalidation counters. Do not advance a collection revision merely because a reader gained access.

### Conditional operations

Evaluate every supplied precondition, even in the absence of a mandatory policy. A `ResourceScopePolicy` requires a nonempty set of qualified named scopes. Propose the existing log-policy convention for a binding to a local or global policy, with exact namespace targeting for local bindings and explicit target coverage for global bindings. Resolve policy and required scope identities under current authority. Losing a referenced policy, grant needed by a scope, or required scope must block matching operations. Preserve the enforcing binding until it is explicitly removed. Policy administration must remain auditable.

#### Administrative exemption

Mandatory currency policies exclude administration of `ResourceScope`, `ResourceScopeBinding`, `ResourceScopePolicy` and `ResourceScopePolicyBinding` in `iac.chthonios.org/v1`. Reject bindings that explicitly target those kinds after resolving aliases. Omit them from wildcard matches. Keep ordinary RBAC checks, audit records, scope maintenance and any voluntarily supplied preconditions in force. An authorised administrator can therefore repair or remove a binding whose required scope is unavailable.

Apply the exemption per target. Other mutations in the same batch or custom operation remain subject to their own mandatory requirements under the pre-operation configuration. Root authority grants no general bypass.

Build on the vocabulary of `ResourceRule` with a dedicated policy rule that also qualifies the API version and namespace. Match kind, name and verb with independent before and after predicates using the structured operator vocabulary and deterministic paths. Within a rule require all specified conditions. Multiple matching rules and policies accumulate requirements. Creation has no previous resource and deletion has no resulting resource. Propose explicit state-presence tests. A predicate on an absent whole state fails, even for `DoesNotExist` on a field. Evaluate against the effective resource, including server-side changes. Match requested verbs as well as underlying transitions, so a patch, transform, move or custom action cannot bypass an update rule.

For example, a policy can require `ledger-dependencies` and `order-readiness` when a Decision goes from Pending to Approved. A valid basis containing only Orders is insufficient. Require a single consistent basis covering the union. A superset is acceptable only if all supplied entries are authorised and current. Missing, stale, unavailable or insufficient coverage produces no committed effects. Check `condition` on every supplied scope, transitive observation, requested and effective operation permissions, ordinary resource concurrency constraints and current policy independently. A successful dry run performs the same feasible validation without persisting state, advancing revisions, publishing, dispatching external work or promising future success. Reject unsupported previews without running side effects.

### Restricted evidence

An authorised observer may learn about changes without seeing resource contents. A principal without observation must not discover activity from ordinary GET/list output, revisions, index annotations, logs, metrics, cache validators, pagination, readiness, error details or conditional responses. Authorise before returning diagnostics. Give unauthorised callers the same externally observable denial for hidden, absent, empty, stale and current restricted inputs. Do not reveal a hidden policy's scope list in an error. Keep private state out of native resource publication and restrict access to declarations and audit data. Test these behaviours under a protected RBAC deployment.

For the private Ledger challenge, require a routine confidential review even when there is no objection. The Secretariat can reconcile its visible scope. A separate reviewer assesses restricted evidence. Only a decision authority with the required observation and conditional permissions can directly commit against the restricted basis. The deciding application must ensure the review covered the proposal and current evidence. It may expose a uniform pending result to the Secretariat. No restricted token, reviewer explanation or variable request for review should reach the Secretariat. IAC supplies no indirect probing verb or automatic assurance semantics.

### External effects

Classify protected controllers before invocation. Allow transactionally contained operations and operations that can durably record intent inside the transaction. Reject unsupported direct effects before execution, including effects that might precede a protected nested write. A handler with unknown writes or effects must establish a safe contract before participating. Existing best-effort publication cannot serve as this record.

Persist an intent with a stable operation identifier, approved payload, protected provenance and delivery state. Dispatch only committed intents, using retry, deduplication keys and an idempotent recipient where possible. An interrupted delivery can be attempted again. The guarantee covers currency when committing intent. Later execution can fail or occur after another change. If execution itself needs fresh authority or currency, the executing system needs its own check. Never promise atomic external delivery.

## Acceptance and rollout

Run shared behavioural cases with the controlled service and live IAC. Run storage and concurrency cases against independent database connections and server instances, including publication disabled. Use barriers to force both orderings instead of timing assumptions.

| Case | Required result |
| --- | --- |
| Orders approval races a new Ledger counterexample and notification is dropped | Earlier counterexample makes the old basis stale. Earlier approval commits once. Billing alone leaves it eligible. |
| Label removal, last witness removal, namespace move, delete/recreate, new status, unchanged ordinary revision | Correct entries and exits at both addresses. No reused identities or bases. |
| Overlapping rules, intersection, exclusion and transitive references | One member per identity. An existing refutation can enter without a refutation write. Independent sensitivity in both directions. |
| Competing scope edits, cycles, broad negative predicates and configured limits | Reject invalid structures, including concurrent cycles. No unbounded write-path scans. Budget exhaustion atomically disables affected use. |
| Initial build, failed index, compatible reindex, simultaneous writes, crash and replay | No usable partial generation, no missed changes or resurrected tokens. Compare rebuilt membership with a full independent evaluation. |
| Pinned and following grants, revocation, onward delegation, alternate grants and replacement | Only still-authorised paths remain usable. No silent weakening when the last valid path is lost. |
| Multiple pages, access change, changed tracked and untracked fields | Restart on relevant change. Record actual observed versions. Never imply hidden coverage. |
| Transferred, altered, omitted, wrong-issuer, partial and stale bases | Only independently authorised, complete and current inputs can commit. Verify all applicable bindings, including one added concurrently. |
| Custom verb, patch, transform, bulk operation, implicit creation, move, direct store and internal reindex | No missed effective mutations. Pre-state checks allow self-invalidation. Inject failures after each staged effect and verify rollback. |
| Two participants with and without a private objection | No protected activity in the unauthorised participant's observable contract. The reviewer sees the correct state. Exercise root-bound and default-open RBAC separately. |
| Wildcard binding with an unavailable required scope | A protected business write fails. An unauthorised repair fails under protected RBAC. An authorised repair succeeds and is audited. Combining the repair with the blocked write rolls back both. Reject explicit targeting of each exempt kind, including aliases. |
| Dry run, transaction retry, crash after intent commit and repeated dispatch | No preview or failed-attempt effects. Committed intent survives restart. No duplicate committed intent from transaction retry. |

Before enabling protected use, migrate private state, register kinds and verbs, configure authority, verify writer participation on every replica and finish indexing. Keep newly introduced scopes unavailable until verified. Reject incompatible downgrade while active enforcement could be bypassed. Monitor protected counts of stale attempts, invalid generations, rebuild lag, budget overflow, lock retries and delivery backlog.

### Approved defaults and remaining choices

The coordinator approach, four kinds, authority model, set semantics, revision-checked traversal and conditional execution are design decisions. The detailed storage layout, fencing strategy, cursor and token mechanisms, coverage verb, bootstrap behaviour, declaration move restriction and policy attachment defaults above are approved server defaults. Leave physical table names, implementation classes, query plans, retention durations, numeric limits and tuning to the builder subject to the invariants and benchmarks. Agree the shared observable contract before committing to a transport representation. Implementation follows review of the plan and selection of an execution approach.
