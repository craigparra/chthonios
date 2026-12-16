# ResourceScope Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make an IAC operation conditional on a consistent, authorised observation of named collections, even when membership changes silently between review and commit.

**Architecture:** A Spring transaction coordinator owns each logical operation. Mandatory repository participation captures old and resulting state, maintains indexed membership and orders currency checks with the commit. Private database generations support bounded recovery independently of publication.

**Tech Stack:** Java 25, Maven, Spring JDBC, Flyway, H2 and PostgreSQL, Jackson, Camel, JUnit Jupiter.

**Spec:** [Approved server design](../specs/2026-12-16-resource-scope-design.md) including the administrative exemption and defaults. Read the [shared scenarios](../notes/2026-12-16-resource-scope.md) alongside it.

## Global Constraints

- Work in the Chthonios server checkout only. Preserve unrelated edits and index entries, especially `README.md` and `compose.yml`. Commit by path. Do not change a running deployment.
- Four native `iac.chthonios.org/v1` kinds. Omitted, empty and `default` namespaces mean global. Preserve default-open RBAC and root wildcard matching. Supply the exact API version throughout.
- One operation per scope. AND within each typed rule, OR between rules. Keep membership, sensitivity and definition identity independent. No graph ontology, commission scans, arbitrary selector scripts or notification dependencies.
- One pre-operation basis for the whole transaction. All requested and effective requirements accumulate. Protect current permissions separately. Never renew an input basis on retry. No external effects before commit.
- Exempt administration of the four scope kinds only from mandatory currency checks. Keep audit, RBAC, voluntary checks and protection of other targets.
- Numeric limits come from deployment benchmarks. Bound every write-path lookup. No successful use of a partial generation. Test publication disabled and missing notifications.
- Tasks form one integrated capability. The internal service, recovery and public adapters share transaction contracts. Keep the capability unavailable to external callers until all enforcement paths and migrations are present. Never allow disabling enforcement while active policies exist.
- Agree observable behaviour with the agent-server workstream before fixing transport or declaration syntax. Use internal Java types and synthetic resources until that checkpoint. Do not change the other repository.

## Review Focus

- A kind alias or case variation hides an explicit administrative target. Resolve the qualified kind before admission and wildcard exemption (task 11).
- A removed label or changed join key eliminates its own lookup hit. Query both images and retain a final witness until the last target leaves (tasks 5–6).
- Two concurrent graph edits each look acyclic in isolation. Serialize admission and reject the cycle (tasks 4 and 16).
- An authority change makes a previously skipped row visible between pages. Invalidate the cursor without advancing collection state (task 10).
- A delivery worker dies after sending but before recording success. Retry with the same delivery key and one committed intent (task 13).

---

## File and execution map

Paths are relative to the repository root. Brace lists name individual files. `S` holds new focused server classes and `T` their tests, unless a task specifies an existing path. Use package-local nested records for types private to one component. Shared names below are Java types. The terms in the observable contract describe behaviour only.

```sh
I=api-iac/src/main/java/org/chthonios/iac
IT=api-iac/src/test/java/org/chthonios/iac
S=$I/service/scope
T=$IT/service/scope
R=api-iac/src/main/resources/org/chthonios/iac
D=api-iac/src/main/resources/db/migration/iac
F=api-iac/src/test/resources/scope

scope_test() {
  mvn -o -pl api-iac -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$1" test
}
```

| Tasks | Ownership |
| --- | --- |
| 1–4 | Internal typed vocabulary, private schema, transaction boundary, dependency authority |
| 5–8 | Indexed selection, set maintenance, complete writer capture, recovery |
| 9–13 | Basis, visibility, policy, conditional commit and durable intent |
| 14–16 | Contract checkpoint, native adapters, service acceptance, benchmarks and rollout |

- [ ] Record `git status --short`, `git diff --cached --name-only`, `mvn -version` and a baseline `mvn -o -pl api-iac -am test`. Require Java 25. Retry without `-o` for missing dependencies. Record unrelated baseline failures separately.
- [ ] Use disposable databases and synthetic principals. Derive integration fixtures from `IT/AbstractIacServiceTest.java`, isolating the root-bound and unmanaged profiles. Use a fresh disposable PostgreSQL database supplied through `SCOPE_TEST_JDBC_URL` and `SCOPE_TEST_JDBC_USER` and `SCOPE_TEST_JDBC_PASSWORD` for the second engine. Read settings in `T/ScopeDatabase.java` without logging credentials. Run H2 alone for ordinary developer tests when the URL is absent. Explicitly require the PostgreSQL settings for acceptance. Never point at a configured service database.
- [ ] Run each named test class before and after implementation. Confirm the expected assertion or missing new type on red and a nonzero test count with zero failures, errors and skips in `api-iac/target/surefire-reports` on green. A Maven reactor success alone is insufficient.
- [ ] Each commit step uses only its listed paths. Expand paths, then run `git add -- <paths>`, `git diff --cached --check -- <paths>` and `git commit -m '<message>' -- <paths>`. Check the diff before including existing files.

## Shared Java contracts

Use Java records unless mutable operation state is specified. Signatures use `method(parameters): ReturnType`. Assertion examples show JUnit targets with case-local fixture names. Task 1 owns the following shared value types in `S/ScopeTypes.java`. Use immutable deep copies of Jackson nodes and typed index maps. Reuse `Resource` at IAC boundaries.

```java
record TypeKey(String apiVersion, String kind) {}
record Address(TypeKey type, String namespace, String name) {}
record Image(String id, Address address, JsonNode body, Map<String,JsonNode> indexes) {}
record Change(String verb, Optional<Image> before, Optional<Image> after) {}
record Stamp(Address scope, UUID instance, UUID definition, UUID generation, UUID revision) {}
record Basis(String token, List<Stamp> entries, Instant expiresAt) {}
record Request(String operationId, String verb, Address target, Optional<String> token, boolean preview) {}
```

Use `tools.jackson.databind.JsonNode`. An operation ID remains stable through retry. Use one request for an aggregate verb with the individual targets recorded as changes. Carry authenticated context through trusted server state. Never accept a caller-supplied actor. Store UUIDs portably. Keep raw resource IDs internal.

### Task 1 — Compile typed collection rules

**Files.** Create `S/{ScopeTypes,ScopeDefinition,ScopeCompiler,ScopePredicate}.java`. Create `T/ScopeCompilerTest.java`.

**Interfaces.** Consume `ResourceRegistry.getCanonicalKind(String)` and `Namespace.sqlise(String)`. Produce `ScopeCompiler.compile(ScopeDefinition input): ScopeDefinition` and `ScopePredicate.matches(Image image): boolean`.

- [ ] **Write failing tests** in `ScopeCompilerTest` using these case names and assertion targets.

```java
// typedOperators
assertFalse(notIn.matches(missing));
assertTrue(exists.matches(zero));
assertTrue(exists.matches(emptyString));
// qualifiedRules
assertEquals(2, compiled.rules().size());
assertThrows(IllegalArgumentException.class, () -> compile(wildcardKind));
// flatRules
assertTrue(matchesBothPredicatesInSecondRule);
assertFalse(matchesOnePredicatePerRule);
```

- [ ] **Red.** Run `scope_test ScopeCompilerTest`. Confirm failure on the new cases.
- [ ] Represent select, union, intersection, exclusion and reference as sealed operation alternatives. Validate exact type, explicit namespace targets, one operation, nonempty inputs, distinct set inputs, reference ends and type-keyed sensitivity. Reject duplicate or empty sensitivity and scripts.
- [ ] Implement a parameterised truth table for all ten operators in the design. Preserve metadata key presence and typed indexed null semantics. Compare ordered values only for compatible indexed types. Reject unknown and incompatible operands.
- [ ] **Green.** Run `scope_test ScopeCompilerTest`. Verify every named case passes.
- [ ] **Commit** with `compile deterministic scope definitions`.

### Task 2 — Create durable scope state on both engines

**Files.** Create `D/{postgres,h2}/V1.0.0.002__resource_scope.sql`, `S/{ScopeStore,ScopeLimits}.java` and `T/ScopeDatabase.java`. Create `T/ScopeStoreTest.java`.

**Interfaces.** Consume `Stamp` and the qualified IAC `JdbcTemplate`. Produce `ScopeStore.current(Address key): Optional<Stamp>`, `lock(Collection<Address> keys): void`, `invalidate(UUID instance): void` and `ScopeLimits` under `chthonios.service.iac.scope`.

- [ ] **Write failing tests** in `ScopeStoreTest` using these case names and assertion targets.

```java
// generationIsolation
assertEquals(oldStamp, store.current(key).orElseThrow());
assertTrue(hiddenShadowRows.isEmpty());
// recreate
assertNotEquals(oldStamp.instance(), recreated.instance());
assertThrows(DataAccessException.class, duplicateMember);
```

- [ ] **Red.** Run `scope_test ScopeStoreTest`. Confirm failure on the new cases.
- [ ] Use Flyway after the existing .001 migration. Create private tables for scope and generation, configuration fences, compiled candidates, reverse dependencies and grants, membership with inverse index, join keys and witnesses, recovery capture and checkpoints, policy lookup buckets, basis records, access epochs, audit and intents. Key member rows by generation and resource ID. Use typed keys and unique operation/delivery IDs.
- [ ] Map storage through `ScopeStore` with sorted lock acquisition and private immutable snapshots. Enforce positive depth, input, closure, fan-out, bucket, work, capture, page and retention limits. Run migration from both empty and .001 databases with the real Flyway locations. Verify indexes and rollback on both engines.
- [ ] **Green.** Run `scope_test ScopeStoreTest`. Verify every named case passes.
- [ ] **Commit** with `add private scope storage and generation fences`.

### Task 3 — Own the outer transaction

**Files.** Create `S/{ScopeCoordinator,ScopeOperation,ScopeFences}.java` and `I/conf/ScopeConfiguration.java`. Create `T/ScopeCoordinatorTest.java`.

**Interfaces.** Consume `Request`, `Change` and `ScopeStore`. Produce `ScopeCoordinator.run(Request request, Callable<T> work): T`, `current(): ScopeOperation`, `ScopeOperation.record(Change change): void` and `ScopeFences.acquire(Collection<String> keys): void`.

- [ ] **Write failing tests** in `ScopeCoordinatorTest` using these case names and assertion targets.

```java
// nestedRollback
assertSame(outer, nested);
assertThrows(IOException.class, checkedFailure);
assertEquals(0, committedRows());
// retry
assertEquals(List.of(original, original), observedTokens);
assertEquals(1, committedOperationCount());
```

- [ ] **Red.** Run `scope_test ScopeCoordinatorTest`. Confirm failure on the new cases.
- [ ] Use `JdbcTransactionManager` for the IAC data source and a serializable outer transaction. Bind one context to transaction synchronisation, carry it across nested calls and discard on completion. Reject an incompatible ambient transaction. Keep initial, final and intermediate images. Mark preview rollback-only and defer side effects.
- [ ] Retry serialization/deadlock conflicts only after rollback, preserving ID, caller and token. Lock sorted configuration keys including missing-rule buckets. Use conflicting row writes or equivalent generation fences to order readers with writers. Test a blocked reader and stale negative lookup using two connections and barriers.
- [ ] **Green.** Run `scope_test ScopeCoordinatorTest`. Verify every named case passes.
- [ ] **Commit** with `coordinate IAC operations at one transaction boundary`.

### Task 4 — Admit dependencies and delegation

**Files.** Create `S/{ScopeGraph,ScopeGrant,ScopeAuthority,ScopeCatalog}.java`. Modify `I/service/{ResourceAuthenticator,ResourceLocalCache}.java`. Create `T/ScopeGraphTest.java`.

**Interfaces.** Consume `ScopeDefinition`, `ScopeOperation` and ordinary `authenticateResource(String,String,String,String,String)`. Produce `ScopeCatalog.apply(Change change): void` for configuration changes, `ScopeCatalog.define(Address key, ScopeDefinition definition): Stamp` for internal fixtures, `ScopeGraph.affected(Set<UUID> roots): List<UUID>` in dependency order and `ScopeAuthority.require(Address scope, String verb): void`.

- [ ] **Write failing tests** in `ScopeGraphTest` using these case names and assertion targets.

```java
// delegation
assertFalse(canForward(defaultGrant));
assertFalse(usable(pinnedAfterEdit));
assertTrue(usable(followingAfterEdit));
// identity
assertFalse(usable(recreatedRecipient));
assertTrue(usable(viaAlternateGrant));
assertFalse(usable(revokedGrandchild));
// concurrentCycle
assertEquals(1, successfulEdits());
assertFalse(graphHasCycle());
```

- [ ] **Red.** Run `scope_test ScopeGraphTest`. Confirm failure on the new cases.
- [ ] Index source and reverse recipient grants by identity. Permit pending inactive definitions to bootstrap named grants. Pin by default. Serialize admission, checking canonical identities, all edge types, reachable bounds and source permissions. Persist explicit cross-namespace platform approval for global direct selection. Require named grants for other crossings. Keep definition stamps stable for metadata-only edits. Assign a fresh instance on recreation. Fence downstream generations on definition changes even if membership is identical. Test dependency replacement, including introduction of a cycle through pending definitions.
- [ ] Recompute valid paths including local intermediates and each onward permission. Invalidate the affected closure when its last valid path disappears. Match existing default-open, root wildcard and inherited RBAC. Version relevant authorisation state transactionally and bypass stale caches. Test hidden dependencies and same-name recreation on either endpoint.
- [ ] **Green.** Run `scope_test ScopeGraphTest`. Verify every named case passes.
- [ ] **Commit** with `enforce scope ownership and reversible delegation`.

### Task 5 — Index direct membership candidates

**Files.** Create `S/{CandidateIndex,ScopeSensitivity,IndexTrust}.java`. Modify `I/service/repository/DatabaseResourceRepository.java` at index evaluation. Create `T/ScopeCandidateTest.java`.

**Interfaces.** Consume `Image`, `Change`, `ScopePredicate` and `ScopeLimits`. Produce `CandidateIndex.lookup(Change change): Set<UUID>`, `ScopeSensitivity.changed(Image before, Image after): boolean` and `IndexTrust.requireApproved(ResourceIndexPolicy policy): void`.

- [ ] **Write failing tests** in `ScopeCandidateTest` using these case names and assertion targets.

```java
// removedLabel
assertTrue(index.lookup(removeLabel).contains(ledger));
assertFalse(index.lookup(billingChange).contains(ledger));
// narrowed
assertFalse(triples.changed(before, scoreOnly));
assertTrue(defaults.changed(before, sameRevisionEdit));
// unsafeIndex
assertThrows(IllegalArgumentException.class, evaluateUnapproved);
assertEquals(0, scriptCalls());
```

- [ ] **Red.** Run `scope_test ScopeCandidateTest`. Confirm failure on the new cases.
- [ ] Project labels, annotations, qualified logical index fields and presence into indexed candidate buckets. Include negative, missing, range and type-only rules. Union old keys, new keys and inverse memberships. Bound bucket retrieval before materialisation. Use full rule evaluation for candidates.
- [ ] Compare direct path segments and index results with structural equality. Preserve absent versus present values and default every effective mutation. Verify platform approval of producer expression plus implementation version before evaluation in protected work. Keep failed indexes distinct from absent fields. Use platform-managed producer approvals under `chthonios.service.iac.scope`. A producer version change invalidates dependent generations.
- [ ] **Green.** Run `scope_test ScopeCandidateTest`. Verify every named case passes.
- [ ] **Commit** with `index old and new scope predicates and compare sensitive paths`.

### Task 6 — Maintain composed and referenced sets

**Files.** Create `S/{ScopeMaintenance,ReferenceIndex,SetContributions,WorkBudget}.java`. Create `T/ScopeMaintenanceTest.java`.

**Interfaces.** Consume `ScopeGraph.affected`, `CandidateIndex.lookup` and `ScopeSensitivity.changed`. Produce `ScopeMaintenance.apply(ScopeOperation operation): void` and `ReferenceIndex.sources(Address target, Image image): Set<String>` for affected source IDs.

- [ ] **Write failing tests** in `ScopeMaintenanceTest` using these case names and assertion targets.

```java
// lastWitness
assertEquals(Set.of(refutation), afterFirstRemoval);
assertTrue(afterLastRemoval.isEmpty());
// independentSensitivity
assertEquals(oldTriple, tripleRevision());
assertNotEquals(oldScore, compositeRevision());
// existingRefutation
assertTrue(members(refutations).contains(untouchedId));
assertEquals(1, overlapCount());
```

- [ ] **Red.** Run `scope_test ScopeMaintenanceTest`. Confirm failure on the new cases.
- [ ] Index sources even when unmatched. Match fully qualified addresses and typed, non-null index equality. Propagate reverse key and target membership deltas through all affected nodes. Evaluate union, intersection and base-minus-exclusions from per-input contributions. Test target moves, overlapping branches and reference chains. For reference lookups pass the full target image so the index can read both its address and all relevant join fields.
- [ ] Consolidate by identity across the full transaction. Change a revision once per affected scope for a net entry, exit or sensitive continuing mutation. Propagate even across unchanged intermediate revisions. Reserve bounded invalidation work before expansion. On overflow invalidate roots and all affected dependants or fence the whole partition. Roll back if fencing fails.
- [ ] **Green.** Run `scope_test ScopeMaintenanceTest`. Verify every named case passes.
- [ ] **Commit** with `maintain composed scope membership within bounded work`.

### Task 7 — Capture every effective write

**Files.** Modify `I/service/{ResourceService,ResourceServiceTransactions}.java`, `I/service/repository/DatabaseResourceRepository.java` and `I/service/controller/{StoreAndForwardController,AsyncStoreAndForwardController}.java`. Modify `S/ScopeCoordinator.java`. Create `S/RepositoryParticipation.java`. Create `T/ScopeWriterTest.java`.

**Interfaces.** Consume `ScopeCoordinator.run`, `ScopeCatalog.apply`, `ScopeOperation.record` and `ScopeMaintenance.apply`. Produce `RepositoryParticipation.capture(Change change): void` for every actual storage delta.

- [ ] **Write failing tests** in `ScopeWriterTest` using these case names and assertion targets.

```java
// allPaths
assertEquals(expectedImages, captured);
assertEquals(expectedMembership, committedMembers());
// batchFailure
assertFalse(namespaceExists());
assertEquals(before, state());
assertEquals(0, publications());
```

- [ ] **Red.** Run `scope_test ScopeWriterTest`. Confirm failure on the new cases.
- [ ] Wrap service entry points before implicit namespace creation or collection iteration. Route move, link, label, annotate, transform, patch, custom verbs, bulk operations and direct stores through one outer boundary. Respect existing retry ownership. Check both move addresses. Reject moves of scope declarations. Assert the two endpoints of link are independently captured.
- [ ] At SQL writes capture final merged and indexed images, including unchecked updates, moves before child updates, deletes and reindex compare-and-set success. Omit no-ops. Require a coordinator or an identified internal operation. Flush once per outer transaction. Test dry run, rollback, disabled publication, nested failures, unchanged stamps and no cache leakage. Ensure every write path participates in fence discovery even when no candidate currently exists.
- [ ] **Green.** Run `scope_test ScopeWriterTest`. Verify every named case passes.
- [ ] **Commit** with `capture every resource write in scope maintenance`.

### Task 8 — Rebuild without missing concurrent writes

**Files.** Create `S/{ScopeRebuild,ChangeCapture,GenerationActivation}.java`. Modify `I/bus/ResourceIndexRoutes.java` and `I/service/controller/ResourceIndexPolicyController.java` and `S/{ScopeCatalog,RepositoryParticipation}.java`. Create `T/ScopeRebuildTest.java`.

**Interfaces.** Consume `ScopeStore.invalidate`, `ScopeMaintenance.apply` and transaction fences. Produce `ScopeRebuild.start(UUID instance): UUID` returning a generation, `catchUp(UUID generation): void` and `GenerationActivation.activate(UUID generation): boolean`.

- [ ] **Write failing tests** in `ScopeRebuildTest` using these case names and assertion targets.

```java
// race
assertEquals(independentFullEvaluation(), activeMembers());
assertNotEquals(previousGeneration, activeGeneration());
// failedReindex
assertFalse(ready());
assertEquals(authoredDefinition, definition());
assertFalse(oldBasisUsable());
// overflow
assertTrue(writeCommitted());
assertFalse(descendantReady());
assertTrue(recoveryQueued());
```

- [ ] **Red.** Run `scope_test ScopeRebuildTest`. Confirm failure on the new cases.
- [ ] Persist Building, Ready, Invalid and Failed. Invalidate compatible index edits and their dependants at commit. Register capture and establish snapshot with partition fences held across handoff. Sequence captured transactions by locked partition counters, including already-running writers, moves and deletes. Simulate out-of-order starts, capture loss and process restart.
- [ ] Build shadow state on a consistent snapshot. Replay complete committed deltas idempotently. Recheck grants, index completeness, upstream generations and final watermark under writer fences before atomic activation. Retire old capture only beyond all checkpoints. Schedule durable retries with bounded retention. Test index removal, restored grants, cutover and crash recovery.
- [ ] **Green.** Run `scope_test ScopeRebuildTest`. Verify every named case passes.
- [ ] **Commit** with `rebuild and switch scope generations with durable catch-up`.

### Task 9 — Issue and validate transferable bases

**Files.** Create `S/{BasisService,BasisRecords,InvalidBasis}.java`. Create `T/ScopeBasisTest.java`.

**Interfaces.** Consume `ScopeStore.current`, `ScopeAuthority.require`, `Stamp` and `Basis`. Produce `BasisService.acquire(Set<Address> scopes): Basis` and `verify(String token, Set<Address> required): List<Stamp>`.

- [ ] **Write failing tests** in `ScopeBasisTest` using these case names and assertion targets.

```java
// transfer
assertEquals(vector, verifyAs(secondAuthorised));
assertThrows(UnauthorisedAccessException.class, verifyAsUnauthorised);
// stale
assertThrows(InvalidBasis.class, verifyEachInvalidInput);
```

- [ ] **Red.** Run `scope_test ScopeBasisTest`. Confirm failure on the new cases.
- [ ] Observe a bounded nonempty set together in one consistent snapshot. Check transitive observation and readiness before returning any entries. Persist an immutable canonical vector scoped to logical issuer, isolation domain, expiry and token version. Use a random handle with at least 256 bits of entropy and store only its digest for lookup.
- [ ] Validate the entire record including voluntarily supplied entries, independently check current observation and condition authority, and require a superset of the mandatory addresses. Check echoed vector equality when present. Test replica handoff, rotation after restore, expiry cleanup, hidden diagnostics and a consumer authorised to observe but unable to enumerate. Run stale cases separately for replacement, revocation, expiry, forgery, unknown issuer, missing required entry, altered vector and stale extra.
- [ ] **Green.** Run `scope_test ScopeBasisTest`. Verify every named case passes.
- [ ] **Commit** with `issue protected transferable scope observations`.

### Task 10 — Page visible members safely

**Files.** Create `S/{ScopePages,ScopePage,ScopeCursor,MemberView,AccessFingerprint,RestartTraversal}.java`. Modify `S/BasisService.java`. Create `T/ScopePageTest.java`.

**Interfaces.** Consume `Basis` and controller `listResource(Resource)` and `getResource(String,String)`. Produce `BasisService.observe(String token): List<Stamp>` without conditional-use authority and `ScopePages.read(String token, Address scope, Optional<String> cursor, int limit): ScopePage`.

- [ ] **Write failing tests** in `ScopePageTest` using these case names and assertion targets.

```java
// permissionChange
assertThrows(RestartTraversal.class, nextPageAfterGrant);
assertEquals(previous, collectionRevision());
// coverage
assertEquals(INCOMPLETE, disclosed.coverage());
assertEquals(UNKNOWN, undisclosed.coverage());
assertEquals(hiddenEmptyShape, hiddenPopulatedShape);
// scoreOnly
assertEquals(newScore, secondPageScore());
assertEquals(originalBasis, basis());
```

- [ ] **Red.** Run `scope_test ScopePageTest`. Confirm failure on the new cases.
- [ ] Recheck the full vector and access fingerprint inside each consistent page read. Bind opaque cursors to traversal principal, entry, basis, query and last scanned internal ID. Include current credentials, effective groups and relevant role, binding and namespace versions. Reject cursor transfer, replay under another query, unsafe advice and unavailable continuity.
- [ ] Require enumerate, list and get. Combine redactions without returning hidden fingerprints. Report visible identity, exact revision and authorised content digest. Use visible lookahead and private scan state. Only attest complete at the end with transitive coverage permission. Test stale dependencies, revoked access, mixed advice, hidden tails and unrelated Billing changes. Verify that an authorised observer's access to a second independent scope cannot be mistaken for observation authority on a restricted dependency.
- [ ] **Green.** Run `scope_test ScopePageTest`. Verify every named case passes.
- [ ] **Commit** with `enumerate revision-checked views without leaking hidden members`.

### Task 11 — Compile mandatory operation policies

**Files.** Create `S/{ScopePolicy,PolicyRule,PolicyIndex,ScopeRequirements,UnavailablePolicy}.java`. Modify `S/ScopeCatalog.java`. Create `T/ScopePolicyTest.java`.

**Interfaces.** Consume `Request`, `Change` and `ScopeOperation`. Produce `ScopeRequirements.required(ScopeOperation operation): Set<Address>` and `PolicyIndex.match(Request request, Change change): Set<UUID>` using the pre-operation configuration.

- [ ] **Write failing tests** in `ScopePolicyTest` using these case names and assertion targets.

```java
// alias
assertThrows(IllegalArgumentException.class, explicitAdminAlias);
assertTrue(wildcardAdminRequirements.isEmpty());
// transition
assertEquals(Set.of(ledger, orders), requirementsAcrossPatchAndParentVerb);
assertTrue(matchesNetPendingToApproved);
// move
assertEquals(unionOfSourceAndDestination, required);
assertThrows(UnavailablePolicy.class, unresolvedBinding);
```

- [ ] **Red.** Run `scope_test ScopePolicyTest`. Confirm failure on the new cases.
- [ ] Compile local/global policy bindings with verb, qualified target, optional name and independent before/after tests. Treat absent whole states explicitly. Maintain indexed exact and wildcard buckets plus negative lookup fences. Keep missing references enforcing. Match requested, intermediate and net transitions, including nested writes, create/delete and both move endpoints.
- [ ] Reject explicit administrative targets after qualified alias resolution. Exclude all four kinds from wildcard currency rules. Require RBAC and audit for repairs. Test a same-named foreign kind, binding deletion by an unauthorised actor and voluntary preconditions on an exempt kind.
- [ ] **Green.** Run `scope_test ScopePolicyTest`. Verify every named case passes.
- [ ] **Commit** with `resolve cumulative currency requirements including transitions`.

### Task 12 — Enforce currency at the commit boundary

**Files.** Modify `S/{ScopeCoordinator,ScopeOperation,ScopeFences}.java` and `I/service/ResourceService.java`. Create `S/ConditionalCommit.java`. Create `T/ConditionalCommitTest.java`.

**Interfaces.** Consume `ScopeRequirements.required` and `BasisService.verify`. Produce `ConditionalCommit.check(ScopeOperation operation): void` against original stamps before maintenance.

- [ ] **Write failing tests** in `ConditionalCommitTest` using these case names and assertion targets.

```java
// selfInvalidation
assertTrue(firstCommit());
assertFalse(reuseOldBasis());
assertEquals(1, decisions());
// omission
assertEquals(originalState, afterRejectedCommit);
// repair
assertFalse(mixedRepairAndBusinessWrite());
assertTrue(standaloneAuthorisedRepair());
assertTrue(audited());
```

- [ ] **Red.** Run `scope_test ConditionalCommitTest`. Confirm failure on the new cases.
- [ ] Freeze original policy and authority state before staging. Collect effective writes and union requirements. Revalidate live authority, relevant fences and the original vector after staging, before applying any scope or policy delta. Reject ambiguous grant edits. Preserve ordinary resource optimistic locking. Fail closed on unsupported isolation. Validate preview via rollback with no external calls. Exercise omission, expired voluntary inputs, stale extras and concurrent binding creation separately.
- [ ] Force both serial orders using separate connections. A competing member writer and decision must conflict on the checked generation even when writing different resources. Repeat with a newly applicable policy, revoked authority, dropped notification and retry. Verify independent Billing activity, no partial writes and no automatic refresh.
- [ ] **Green.** Run `scope_test ConditionalCommitTest`. Verify every named case passes.
- [ ] **Commit** with `order all conditional mutations against pre-operation currency`.

### Task 13 — Commit external intent before delivery

**Files.** Create `S/{EffectContract,ScopeIntent,IntentStore,IntentDispatcher}.java`. Modify `I/service/{ResourceControllerFactory,ResourceService}.java`, `I/service/controller/CustomResourceAdviceController.java` and `S/ScopeCoordinator.java`. Create `T/ScopeIntentTest.java`.

**Interfaces.** Consume `Request` and `ScopeOperation`. Produce `EffectContract.classify(Address target, String verb): EffectContract.Mode`, `IntentStore.stage(ScopeIntent intent): void` and `IntentDispatcher.dispatchNext(): boolean`.

- [ ] **Write failing tests** in `ScopeIntentTest` using these case names and assertion targets.

```java
// unsupported
assertEquals(0, externalCallsBeforeRejection());
assertEquals(0, dryRunIntents());
// crashAfterSend
assertEquals(1, committedIntents());
assertEquals(firstDeliveryKey, retriedDeliveryKey);
assertEquals(1, recipientEffects());
```

- [ ] **Red.** Run `scope_test ScopeIntentTest`. Confirm failure on the new cases.
- [ ] Classify transaction-safe, durable-intent and unsupported handlers before entering potentially protected code. Cover nested writes and custom advice. Block unknown effects where protection may apply. Existing asynchronous publication remains separate. Persist approved payload, provenance, status and a stable per-effect key within the operation.
- [ ] Dispatch committed rows through a lease with bounded retries and a stable recipient key. Use a fake idempotent receiver. Exercise rollback, duplicate transaction attempts, worker death after send and later changes to the scope. Document delivery uncertainty for a recipient without deduplication.
- [ ] **Green.** Run `scope_test ScopeIntentTest`. Verify every named case passes.
- [ ] **Commit** with `defer protected external effects through durable intent`.

### Task 14 — Agree and pin the observable contract

**Files.** Create `docs/iac/resource-scope-contract.md`, `F/contract/scenarios.yaml` and `T/ScopeContract.java`. Create `T/ScopeContractTest.java`.

**Interfaces.** Consume `BasisService`, `ScopePages` and `ScopeCoordinator`. Produce `ScopeContract.run(String scenario): void` against an internal service fixture, with the same assertions reusable through the public adapter.

- [ ] **Write failing tests** in `ScopeContractTest` using these case names and assertion targets.

```java
// ledgerRace
assertEquals(STALE, droppedCounterexample);
assertEquals(COMMITTED, billingOnly);
// privacy
assertEquals(withoutObjection.publicTranscript(), withObjection.publicTranscript());
assertNotEquals(firstReviewerView, secondReviewerView);
```

- [ ] **Red.** Run `scope_test ScopeContractTest`. Confirm failure on the new cases.
- [ ] Encode shared outcomes for obtain, continue and conditional use, including creation of an untouched refutation witness, logical index changes, identity replacement, permissions, routine confidential review, recovery, dry run and retry. Define transcript comparison over response shape, counts, errors, identifiers and observable continuation behaviour. Keep agent-server data synthetic.
- [ ] Record cross-workstream agreement on the observable cases before choosing YAML keys, DTOs, verbs exposed on the wire, API paths, token transport and error mapping. Record the agreed examples here. If alignment is outstanding, leave transport uncommitted and continue internal tests and benchmarks. Record the source of agreement in the contract document. Leave the other checkout unchanged.
- [ ] **Green.** Run `scope_test ScopeContractTest`. Verify every named case passes.
- [ ] **Commit** with `pin the shared resource scope behaviour contract`.

### Task 15 — Register the four built-ins and public adapters

**Files.** Create `I/model/core/{ResourceScope,ResourceScopeBinding,ResourceScopePolicy,ResourceScopePolicyBinding}.java` and their corresponding `I/model/core/{ResourceScope,ResourceScopeBinding,ResourceScopePolicy,ResourceScopePolicyBinding}Spec.java` files, `I/service/controller/ScopeController.java` and `I/api/ScopeApi.java`. Modify `I/service/{ResourceRegistry,ResourceControllerFactory,ResourceAuthenticator}.java`, `R/api-group/iac.yaml`, `I/api/{AbstractResourceApi,ResourceApi}.java`, `I/sdk/Resources.java` and `I/bus/ResourceRoutes.java`. Create `R/{aliases,resource-schema}/{resource-scope,resource-scope-binding,resource-scope-policy,resource-scope-policy-binding}.yaml`. Create `T/ScopeApiTest.java`.

**Interfaces.** Consume task 14's agreed contract, `ScopeCatalog.apply`, `BasisService.acquire`, `ScopePages.read` and `ScopeCoordinator.run`. Produce `ScopeController.validate(Resource declaration): void` plus the agreed adapter mappings.

- [ ] **Write failing tests** in `ScopeApiTest` using these case names and assertion targets.

```java
// registry
assertEquals(4, registeredScopeKinds());
assertEquals(global, omittedNamespace);
assertEquals(global, defaultNamespace);
// entryPoints
assertSameOutcome(http, sdk, camel);
assertFalse(declarationContainsPrivateState);
assertTrue(rejectedUnknownKeys);
```

- [ ] **Red.** Run `scope_test ScopeApiTest`. Confirm failure on the new cases.
- [ ] Use the existing primer and controller decorator chain. Register exact API group, canonical aliases, schema, CRUD and applicable permission verbs including observation, enumeration, coverage, condition and direct cross-namespace authority. Keep declaration bodies free of computed state. Check existing IAM read/write prerequisites as well as RBAC. Reject unsupported moves.
- [ ] Map the agreed contract through HTTP, SDK and Camel. Carry one trusted operation context from ingress. Reject ambiguous repeated basis inputs. Scrub handle, cursor and restricted diagnostics from errors, events, logs and metrics. Compare service and adapter outcomes under root-only and unmanaged fixtures. Prevent administrative rules matching through aliases.
- [ ] **Green.** Run `scope_test ScopeApiTest`. Verify every named case passes.
- [ ] **Commit** with `expose typed scope and conditional IAC operations`.

### Task 16 — Verify both engines and prepare rollout

**Files.** Create `T/{ScopeRaceTest,ScopeBenchmarkTest,ScopeRolloutTest}.java`, `I/conf/ScopeReadiness.java` and `docs/iac/resource-scope.md`. Update `S/ScopeLimits.java`. Create `T/ScopeAcceptanceTest.java`.

**Interfaces.** Consume `ScopeContract.run`, the task 2 database fixture, `ScopeRebuild` and registered adapters. Produce `ScopeReadiness.requireCompatibleWriters(): void` and documented deployment settings.

- [ ] **Write failing tests** in `ScopeAcceptanceTest` using these case names and assertion targets.

```java
// activationRace
assertEquals(fullRecompute(), activeMembers());
assertEquals(0, staleApprovals());
// rollout
assertFalse(readyWithLegacyWriter());
assertThrows(IllegalStateException.class, disableWithActivePolicies);
// budget
assertTrue(scannedCandidates <= configuredBound);
assertFalse(globalScan);
assertTrue(unrelatedScopeUsable);
```

- [ ] **Red.** Run `scope_test ScopeAcceptanceTest`. Confirm failure on the new cases.
- [ ] Run independent server contexts against one disposable database per engine. Use barriers around policy admission, graph edits, generation cutover and commit. Replay every acceptance row from the design through the contract harness. Compare random write sequences with full recomputation. Verify a peer with stale caches and publication disabled.
- [ ] Measure candidate counts, locks, latency, catch-up and retention under increasing resources, scopes, broad rules and fan-out. Include 50,000 existing refutations for one entering claim. Choose and document positive defaults from results. Require acknowledged compatible writers and finished migrations before serving protected use. Document baseline RBAC, recovery, issuer rotation, draining old writers, downgrade refusal, private telemetry, limited remote IAM ordering and external delivery guarantees. Audit overlapping direct selections and public observation grants. Track private rebuild lag, retries, overflow and intent backlog.
- [ ] **Green.** Run `scope_test ScopeAcceptanceTest,ScopeRaceTest,ScopeBenchmarkTest,ScopeRolloutTest`. Verify every named case passes.
- [ ] **Commit** with `validate scope races and document safe activation`.

## Completion checks

- [ ] Run `mvn -o -pl api-iac -am test` with the H2 fixture and the disposable PostgreSQL test settings present. Require all new tests, including PostgreSQL cases, to execute. Confirm both engines use the intended migration family. Compare with baseline.
- [ ] Run `mvn -o -pl api-iac -am verify`. Require successful reactor completion and review the Surefire and coverage reports. Retry online only for missing dependencies. Report any unrelated baseline failures explicitly.
- [ ] Trace one rejected stale operation and one successful self-invalidating operation from ingress to commit. Verify no evidence, hidden counts or reusable handles in ordinary events, audit views or error responses. Confirm no dependency on publication.
- [ ] Check `git diff --check` and `git status --short` against the initial state. Record benchmark data, exact database versions, contract agreement and remaining operational constraints in the implementation handoff. No deployment or agent-server changes form part of this plan.
