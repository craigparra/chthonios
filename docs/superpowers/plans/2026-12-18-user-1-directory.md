# 1 · User directory and profiles Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Serve per-realm directory search, facets, the organisation tree and principal profiles from ordered, pluggable directory sources, with LDAP and IAM sources.

**Architecture:** `user-spi` defines directory sources as typed factories with named instances, in the shape of `message-spi`. `api-user` merges each realm's ordered sources into a snapshot held in `api-cache`, computes search, facets and tree from it, and assembles profiles by a bounded, failure-isolated fan-out of profile sections. Core owns the wire models and the `Users` SDK.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, Spring LDAP, JUnit Jupiter, Spring MVC, Spring Security, Artemis, Hazelcast through `api-cache`.

**Spec:** [User gateway design](../specs/2026-12-18-user-gateway-design.md). Read both documents. This is plan 1 of 6. Later plans: 2 links, 3 preferences and resolve, 4 `api-notify`, 5 Teams, 6 Graph, Slack and Jira. Copy the security, settings and ingress patterns from [the inbox plan](2026-12-17-messaging-4-inbox.md) and `api-inbox`.

## Global Constraints

- Work in the Chthonios server checkout. Preserve unrelated changes. Use disposable homes, synthetic directories, synthetic credentials, embedded LDAP and loopback fixtures only.
- Java 25, Maven, Spring Boot. Camel only at service and bus boundaries. No Camel types in `user-spi` or the domain model.
- IAM tokens and grants checked in the service (ADR 0065). Every query is confined to the caller's realm. Partner realms never see the corporate directory.
- One shared directory for all realms through `chthonios.adapter.ldap`, as IAM has today.
- A directory source never writes to AD, Entra or any other system.
- "The first source that knows a subject supplies the card. A later source only fills principals that no earlier source knows; it never overrides an earlier source's attributes."
- Only `person` cards appear in search and the organisation tree. Service and privileged accounts have profiles but no card.
- "A failed refresh keeps serving the last snapshot and reports its age. A source with no manager attribute yields a flat tree."
- A profile section's failure never fails the profile. Each section reports `ok`, `failed` or `unknown`.
- No logging of directory attributes, addresses, credentials or raw exceptions. No matching or linking by email or username in this plan or any later one.

## Review Focus

1. A subject that one source returns twice, differing only in case, must be left out of the snapshot as ambiguous rather than picking one (Task 3).
2. A refresh that throws midway must not replace a good snapshot with a partial one, and two replicas refreshing together must leave one complete snapshot (Task 3).
3. A caller from realm `partner` must get 404, not 403, for a subject that exists only in realm `default`, so existence is not disclosed (Task 7).
4. A manager cycle (A manages B, B manages A) or a manager outside the snapshot must not loop or drop either person from the tree (Task 3).
5. A search term containing `*`, `(`, `)` or `\` must be matched literally against the snapshot and never reach LDAP (Tasks 3 and 4).

---

## File map and execution

Paths are relative to the server root. Expand braces as file lists. Under each Java root replace `src/main/java` with `src/test/java` for the matching test root (suffix `T`). `D` is `deployment-all/src/test/java/org/chthonios`. `C = core/src/main/java/org/chthonios/core`, `U = api-user/src/main/java/org/chthonios/user`, `R = api-user/src/main/resources`, `S = user-spi/src/main/java/org/chthonios/user/spi`, `L = user-directory-ldap/src/main/java/org/chthonios/user/directory/ldap`, `Q = user-directory-iam/src/main/java/org/chthonios/user/directory/iam`, `A = api-iam/src/main/java/org/chthonios/iam`. Each source module has its own POM and `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.

1. **Directory SPI and startup catalog** Register `user-spi` in `pom.xml` and `api-user` in `api/pom.xml`. Create both POMs, `S/{DirectorySourceFactory,DirectorySource,SourceConfiguration,SourcePrincipal,SourceGroup,DirectoryScan,PrincipalKind,SourceUnavailableException}.java`, `U/Application.java`, `U/conf/{UserSettings,DirectoryCatalog}.java`, `R/application.properties`.
2. **Wire models** Create `C/model/user/{UserCard,DirectoryPage,DirectoryFacets,OrgNode,UserProfile,SectionResult}.java`.
3. **Merged snapshot, search and tree** Create `U/directory/{DirectoryMerger,DirectorySnapshot,DirectoryIndex,SnapshotStore,DirectoryService}.java`.
4. **LDAP source** Register `user-directory-ldap` in `pom.xml`. Create `L/{LdapDirectoryFactory,LdapDirectorySource,LdapDirectoryConfiguration}.java`.
5. **IAM directory endpoint and IAM source** Create `A/realm/user/DirectoryApi.java`, `api-iam/src/main/resources/db/migration/iam/{h2,postgres}/V1.0.0.009__user_ids.sql`; modify `A/realm/user/{UserSource,FileSource,DbSource,RealmUser}.java`. Register `user-directory-iam` in `pom.xml`. Create `Q/{IamDirectoryFactory,IamDirectorySource,IamDirectoryConfiguration}.java`.
6. **Profiles** Create `U/profile/{ProfileSection,SectionOutcome,ProfileService,DirectorySection}.java`.
7. **Access and ingress** Create `U/conf/UserSecurity.java`, `U/service/UserAccess.java`, `U/api/UserApi.java`, `U/bus/UserRoutes.java`, `C/sdk/Users.java`, `docs/api-user.md`. Update `C/{bus/Headers,conf/Properties,sdk/ClusterPassphrases}.java`, `core/src/main/resources/application-{amq,amq-exclusive-reply-to,http,in-memory}.properties`, `A/realm/ShippedGrants.java`.
8. **Composition** Modify `deployment-all/pom.xml`, `deployment-all/src/main/resources/{application,application-standalone,application-compose}.properties`, `CHANGELOG.md`, `docs/iam-realms.md`. Test `D/UserDirectoryCompositionTest.java`.

Values introduced by this plan beyond the approved design are proposed implementation defaults, listed once here:

- Audience `https://service-user-v1.dev.chthonios.org`. Queue `PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1`. Peer path `/user/exchange/user`. Headers `x-chth-user-status` and `x-chth-user-operation`.
- `chthonios.service.user.realms.<realm>.directory` is an ordered list of instance names. `chthonios.service.user.directory.<instance>.type` names the factory, and other keys under the instance are its settings. One instance keyed by its type may omit `type`, as in `api-message`.
- Snapshot TTL `PT15M`. Search page size 25 by default and 100 at most. Profile fan-out 8 concurrent sections, `PT5S` per section.
- Cache namespace `user-directory`, keyed by realm, with `chthonios.service.user.cache.{secret,salt,iterations}` as in `api-jwt`.
- Groups merge like cards: the first source that supplies a group name owns its `mail` and members.
- `db` users gain a stable `user_id` (UUID, generated on insert, backfilled) as their anchor. `file` users have anchor `file:<username>`, which cannot detect reuse. `docs/api-user.md` says so.

Record `git status -sb` and `mvn -version`. Expect Java 25. Begin with `mvn -pl deployment-all -am test` and record existing failures. For each task, write the named JUnit test in the listed test file using local fixtures. The assertions below are the contract. Add the required module descriptors with the first test. A missing reactor module, unrelated compilation error or empty Surefire run proves nothing.

Use this command in the server root. Red means the named behaviour fails or the intended symbol is absent. Green means BUILD SUCCESS with all named cases present in the owning Surefire reports and zero failures, errors or skips. For each commit, set the positional parameters to that task's listed paths with `set --` after expanding the file map. Use `git add -- "$@" && git diff --cached --check -- "$@"` followed by the specified path-limited commit.

```sh
user_test() {
  mvn -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

Pause for a fresh review after Task 5, which changes IAM, and after Task 7, which sets access.

### Task 1: Directory SPI and startup catalog

**Files:** Map row 1. Test `UT/conf/DirectoryCatalogTest.java`.

**Interfaces:**
- `PrincipalKind { PERSON, SERVICE, PRIVILEGED }`.
- `SourcePrincipal(String subject, String anchor, PrincipalKind kind, String displayName, String email, String title, String department, String division, String company, String location, String phone, String mobile, String manager)`, where `manager` is a subject or null.
- `SourceGroup(String name, String mail, Set<String> members)`, where members are transitive subjects.
- `DirectoryScan(List<SourcePrincipal> principals, List<SourceGroup> groups)`.
- `DirectorySource.name(): String`, `DirectorySource.scan(String realm): DirectoryScan throws SourceUnavailableException`.
- `DirectorySourceFactory.type(): String`, `DirectorySourceFactory.create(SourceConfiguration config): DirectorySource`.
- `SourceConfiguration(String name, Map<String,String> settings)`.
- `DirectoryCatalog.sources(String realm): List<DirectorySource>`, `DirectoryCatalog.realms(): List<String>`.

- [ ] **Step 1: Write `composeRealmSources`.** Register a fake factory of type `fake` and configure instances `corp` and `guests` of it. Realm `default` lists `corp, guests`, and realm `partner` lists `guests`. Also cover an unknown instance, a duplicate factory type, a realm with an empty list and an instance with no type.

```java
assertEquals(List.of("corp","guests"), names(catalog.sources("default")));
assertEquals(List.of("guests"), names(catalog.sources("partner")));
assertThrows(IllegalArgumentException.class, this::unknownInstance);
assertThrows(IllegalArgumentException.class, this::duplicateType);
assertTrue(catalog.sources("empty").isEmpty());
assertThrows(IllegalArgumentException.class, () -> catalog.sources("nowhere"));
```

- [ ] **Step 2: Verify red** with `user_test api-user DirectoryCatalogTest`. Expect a missing catalog.

- [ ] **Step 3: Implement.** `user-spi` uses the root parent and depends only on Jackson, like `message-spi`. `api-user` uses the `api` parent. Copy record payloads defensively. Discover factories as ordered beans, as `MessageCatalog` does. Validate everything at startup, create each instance once and share it across realms. Make no remote calls.

- [ ] **Step 4: Verify green** with `user_test api-user DirectoryCatalogTest`.

- [ ] **Step 5: Commit** with `git commit -m "Compose named directory sources per realm" -- "$@"`.

### Task 2: Wire models

**Files:** Map row 2. Test `CT/model/user/UserWireTest.java`.

**Interfaces:**
- `UserCard(String subject, String displayName, String email, String title, String department, String division, String company, String location, String phone, String mobile, String manager)`.
- `DirectoryPage(List<UserCard> cards, int total, Instant snapshotAt, boolean stale)`.
- `DirectoryFacets(List<String> departments, List<String> divisions, List<String> companies, List<String> locations, Instant snapshotAt, boolean stale)`.
- `OrgNode(UserCard card, List<OrgNode> reports)`.
- `SectionResult(String name, String status, String error)`, with status `ok`, `failed` or `unknown`.
- `UserProfile(String subject, String kind, UserCard card, List<String> groups, List<SectionResult> sections, Instant snapshotAt, boolean stale)`, where `card` is null for service and privileged accounts.

- [ ] **Step 1: Write `roundTripWithoutAnchors`.** Serialise and parse each record. Null fields are omitted. No record carries an anchor or a source name.

```java
assertEquals(profile, read(write(profile), UserProfile.class));
assertFalse(write(card).contains("anchor"));
assertFalse(write(serviceProfile).contains("\"card\""));
```

- [ ] **Step 2: Verify red** with `user_test core UserWireTest`.
- [ ] **Step 3: Implement** the records with `@JsonInclude(NON_NULL)` and immutable list copies.
- [ ] **Step 4: Verify green** with `user_test core UserWireTest`.
- [ ] **Step 5: Commit** with `git commit -m "Define user directory wire models" -- "$@"`.

### Task 3: Merged snapshot, search and tree

**Files:** Map row 3. Tests `UT/directory/DirectoryMergerTest.java`, `UT/directory/DirectoryIndexTest.java`, `UT/directory/SnapshotStoreTest.java`.

**Interfaces:**
- Consumes the Task 1 SPI and catalog, and the Task 2 models.
- `DirectoryMerger.merge(List<DirectoryScan> ordered): DirectorySnapshot`.
- `DirectorySnapshot(Map<String,SourcePrincipal> principals, Map<String,SourceGroup> groups, Instant takenAt)`, with `groupsOf(String subject): List<String>`.
- `DirectoryIndex(DirectorySnapshot)`, with `search(String text, Map<String,String> facets, int page, int size): DirectoryPage`, `facets(): DirectoryFacets`, `tree(String root): OrgNode` and `card(String subject): Optional<UserCard>`.
- `SnapshotStore.current(String realm): Optional<DirectorySnapshot>`, plus `refresh(String realm)`.
- `DirectoryService`, used by Tasks 6 and 7, delegates to the index for the realm's current snapshot and sets `stale` when the snapshot is older than the TTL.

- [ ] **Step 1: Write `firstKnowerWins`.** Two scans both know `alice`, with different titles, and only the second knows `guest1`. One scan also returns `Bob` and `bob`.

```java
assertEquals("Engineer", snap.principals().get("alice").title());
assertTrue(snap.principals().containsKey("guest1"));
assertFalse(snap.principals().containsKey("bob"));
assertFalse(snap.principals().containsKey("Bob"));
```

- [ ] **Step 2: Write `searchFacetsAndTree`.** Use five people, one service account, a manager cycle between `c` and `d`, a manager outside the snapshot, and a query of `a*(b)`.

```java
assertEquals(List.of("alice"), subjects(index.search("ali", Map.of(), 0, 25)));
assertEquals(0, index.search("a*(b)", Map.of(), 0, 25).total());
assertFalse(subjects(index.search("svc", Map.of(), 0, 25)).contains("svc-build"));
assertEquals(List.of("Engineering","Finance"), index.facets().departments());
assertEquals(5, countNodes(index.tree(null)));
assertEquals(2, index.search("", Map.of(), 0, 2).cards().size());
assertEquals(5, index.search("", Map.of(), 0, 500).total());
```

- [ ] **Step 3: Write `refreshKeepsLastGood`.** Use a fake cache and clock. Refresh succeeds, the next refresh throws `SourceUnavailableException` and the clock moves past the TTL. Then two refreshes race.

```java
assertSame(first, store.current("default").orElseThrow());
assertTrue(service.facets("default").stale());
assertEquals(first.takenAt(), service.facets("default").snapshotAt());
assertEquals(1, cache.puts("default"));
```

- [ ] **Step 4: Verify red** with `user_test api-user 'DirectoryMergerTest,DirectoryIndexTest,SnapshotStoreTest'`.

- [ ] **Step 5: Implement.** A subject that one scan returns more than once, compared case-insensitively, is dropped and counted in a metric without its name. Text search is case-insensitive substring matching over `displayName`, `email`, `title` and `subject`, never a pattern. Facet filters match exactly. Clamp `size` to 1..100. The tree's roots are people with no manager in the snapshot. Each person appears exactly once, and on a cycle the first visit in subject order wins. Refresh builds a whole snapshot before any write, takes a per-realm lock so one refresh runs at a time on each replica, and writes only after all of the realm's sources succeed. If any source fails, the last snapshot stays. Schedule refresh at TTL and refresh lazily on first read.

- [ ] **Step 6: Verify green** with the same command.

- [ ] **Step 7: Commit** with `git commit -m "Merge directory sources into cached per-realm snapshots" -- "$@"`.

### Task 4: LDAP source

**Files:** Map row 4. Test `LT/LdapDirectorySourceTest.java` with `user-directory-ldap/src/test/resources/directory.ldif`.

**Interfaces:**
- Produces `LdapDirectoryFactory`, with `type()` = `ldap`.
- Settings `user-bases` (comma separated), `service-base`, `privileged-base`, `group-base`, `user-field` (default `sAMAccountName`), `anchor-field` (default `objectGUID`) and `active-directory` (default from `chthonios.adapter.ldap.active-directory`).

- [ ] **Step 1: Write `scanDirectory`.** Use the embedded LDAP fixture that `LdapSourceTest` uses, with people, a disabled person, a service account under `service-base`, a privileged account under `privileged-base`, nested groups with a cycle, a group with `mail`, managers as DNs and more than 500 entries to force paging.

```java
assertEquals(PrincipalKind.SERVICE, kind(scan, "svc-build"));
assertEquals(PrincipalKind.PRIVILEGED, kind(scan, "adm-alice"));
assertFalse(subjects(scan).contains("disabled1"));
assertEquals("alice", principal(scan, "bob").manager());
assertTrue(group(scan, "all-staff").members().contains("bob"));
assertEquals("staff@example.test", group(scan, "all-staff").mail());
assertEquals(503, scan.principals().size());
assertThrows(SourceUnavailableException.class, this::scanWithServerStopped);
```

- [ ] **Step 2: Verify red** with `user_test user-directory-ldap LdapDirectorySourceTest`.

- [ ] **Step 3: Implement.** Build an `LdapContextSource` from `chthonios.adapter.ldap` under a bean qualifier owned by this module, as `LdapSourceConf` does for IAM. Use paged searches of 500 and the same disabled-account and person-category filters as `LdapSource`. Resolve manager DNs to subjects from the same scan, and leave the manager null when the DN is unknown. Compute transitive membership in memory from `member`, tolerating cycles. Encode a binary `objectGUID` as its canonical string. Treat any partial result, referral or bind refusal as `SourceUnavailableException`.

- [ ] **Step 4: Verify green** with the same command.

- [ ] **Step 5: Commit** with `git commit -m "Add the LDAP directory source" -- "$@"`.

### Task 5: IAM directory endpoint and IAM source

**Files:** Map row 5. Tests `api-iam/src/test/java/org/chthonios/iam/realm/user/DirectoryApiTest.java` and `QT/IamDirectorySourceTest.java`.

**Interfaces:**
- `UserSource.list(): List<RealmUser>`, which `FileSource` and `DbSource` implement. `LdapSource` throws `UnsupportedOperationException`, because the `ldap` directory source covers it.
- `RealmUser` gains a trailing `String id`. Add a compatibility constructor without it.
- `GET {IAM_API_PATH}/realms/{realm}/directory` requires IAM's audience and scope `iam:directory`. It returns `[{subject, id, displayName, email, serviceAccount}]` for the realm's `file` and `db` users only.
- `IamDirectoryFactory`, with `type()` = `iam`, calls this endpoint through `Iam.call` with the client settings `client-id` and `client-secret`. Its anchor is `id`, its kind is `SERVICE` when `serviceAccount` is true and `PERSON` otherwise, and it returns no groups.

- [ ] **Step 1: Write `listsFileAndDbUsersOnly`.** Use a realm with `file`, `db` and `ldap` sources. Call without the scope, with the scope from another realm, and with the scope. Run the migration on a database that already has users.

```java
assertEquals(403, withoutScope.status());
assertEquals(Set.of("fileuser","dbuser"), subjects(withScope));
assertNotNull(id(withScope, "dbuser"));
assertEquals("file:fileuser", id(withScope, "fileuser"));
assertEquals(existingIdBefore, existingIdAfterRestart);
```

- [ ] **Step 2: Write `iamSourceScan`** against a stubbed `Iam` reply. Also check that a refused or failed reply raises `SourceUnavailableException`, never an empty scan.

- [ ] **Step 3: Verify red** with `user_test api-iam DirectoryApiTest` and `user_test user-directory-iam IamDirectorySourceTest`.

- [ ] **Step 4: Implement.** The migration adds a nullable `user_id`, backfills it with a random UUID, then makes it not null and unique per realm. In H2 and PostgreSQL alike, inserts generate it. Follow `GroupsApi` for caller checks and refusal shapes.

- [ ] **Step 5: Verify green** with both commands. Also run `mvn -pl api-iam test` in full to confirm that no IAM regressions came from the `RealmUser` change.

- [ ] **Step 6: Commit** with `git commit -m "List realm file and db users for the user directory" -- "$@"`.

**Pause for review.**

### Task 6: Profiles

**Files:** Map row 6. Test `UT/profile/ProfileServiceTest.java`.

**Interfaces:**
- `ProfileSection.name(): String`, `ProfileSection.applies(SourcePrincipal p): boolean`, `ProfileSection.load(String realm, SourcePrincipal p): JsonNode`. Plan 2 adds one section per link provider instance.
- `SectionOutcome(String name, String status, JsonNode body, String error)`.
- `ProfileService.profile(String realm, String subject): Optional<UserProfile>`.
- `DirectorySection` is the shipped section `directory`. It reports `ok` when the snapshot is fresh and `unknown` when it is stale.

- [ ] **Step 1: Write `isolatesSlowAndFailingSections`.** Use ten fake sections: one sleeps past the timeout, one throws, one returns null, one is interrupted and the rest succeed. Also fetch a service account's profile and an unknown subject.

```java
assertEquals("unknown", status(profile, "slow"));
assertEquals("failed", status(profile, "throws"));
assertEquals("failed", status(profile, "nulls"));
assertEquals(7, count(profile, "ok"));
assertTrue(elapsed < Duration.ofSeconds(6));
assertNull(service.profile("default","svc-build").orElseThrow().card());
assertEquals("service", service.profile("default","svc-build").orElseThrow().kind());
assertTrue(service.profile("default","nobody").isEmpty());
assertEquals(8, maxObservedConcurrency);
```

- [ ] **Step 2: Verify red** with `user_test api-user ProfileServiceTest`.

- [ ] **Step 3: Implement.** Use a bounded virtual-thread executor with a semaphore of 8 and a `PT5S` deadline per section. Report a timeout as `unknown` and an exception or null as `failed`, with a fixed error code and no exception text. Keep sections in name order. Groups come from the snapshot.

- [ ] **Step 4: Verify green** with the same command.

- [ ] **Step 5: Commit** with `git commit -m "Assemble profiles from isolated sections" -- "$@"`.

### Task 7: Access and ingress

**Files:** Map row 7. Tests `UT/service/UserAccessTest.java`, `UT/api/UserApiTest.java`, `CT/sdk/UsersTest.java`.

**Interfaces:**
- `UserAccess.require(AuthenticationDetails caller, Operation op, String subject): String`, which returns the realm. `Operation { SELF, DIRECTORY, PROFILE }` maps to `user:self`, `user:directory` and `user:profile`.
- HTTP: `GET /user/directory?q=&department=&division=&company=&location=&page=&size=`, `GET /user/directory/facets`, `GET /user/directory/tree?root=`, `GET /user/directory/cards/{subject}`, `GET /user/profiles/{subject}` and `GET /user/me`.
- `Users.search`, `Users.facets`, `Users.tree`, `Users.card`, `Users.profile` and `Users.me` each return a `RemoteExchange` of the Task 2 model and take an optional caller bearer.
- `ShippedGrants` adds `user:self` for the user audience to `system:authenticated`.

- [ ] **Step 1: Write `confinesToCallerRealm`.** Check each operation with and without its scope, with a mixed audience, an expired token, a `partner` caller asking about a `default` subject, and a `/user/me` call from a client credential.

```java
assertThrows(UnauthorisedAccessException.class, () -> access.require(noScope, DIRECTORY, null));
assertEquals("partner", access.require(partner, PROFILE, "alice"));
assertEquals(404, api("partner-token", "/user/profiles/alice").status());
assertEquals(403, api("client-token", "/user/me").status());
assertEquals(200, api("self-only", "/user/me").status());
assertEquals(403, api("self-only", "/user/profiles/bob").status());
```

- [ ] **Step 2: Write `sdkAcrossProfiles`** in `UsersTest`, following `MessagesTest`. Cover direct, JMS and HTTP exchange paths, correlation, and the `x-chth-user-status` mapping for 200, 403, 404 and 503.

- [ ] **Step 3: Verify red** with `user_test api-user 'UserAccessTest,UserApiTest'` and `user_test core UsersTest`.

- [ ] **Step 4: Implement** by copying `InboxSecurity`, `InboxSettings` realm and audience checks, the body filter and `InboxRoutes`. Return 404 for a subject unknown in the caller's realm, and treat a different realm as unknown. Return 503 only when no snapshot has ever loaded. Write `docs/api-user.md` covering endpoints, scopes, settings, staleness, and the `file` anchor limit.

- [ ] **Step 5: Verify green** with both commands.

- [ ] **Step 6: Commit** with `git commit -m "Expose the user directory over HTTP and the bus" -- "$@"`.

**Pause for review.**

### Task 8: Composition

**Files:** Map row 8. Test `D/UserDirectoryCompositionTest.java`.

- [ ] **Step 1: Write `standaloneDirectoryAndProfile`.** Start `deployment-all` with the standalone profile, embedded LDAP and a `db` user. Realm `default` lists `ldap, iam`. Fetch a token with `user:directory` and `user:profile`, then search, fetch the tree and fetch a profile for an LDAP person and a `db` user. Repeat with `api-user` and `api-iam` in separate processes over JMS.

```java
assertTrue(subjects(search).containsAll(List.of("alice","dbuser")));
assertEquals("ok", status(profile, "directory"));
assertEquals(search, separateProcessSearch);
```

- [ ] **Step 2: Verify red** with `user_test deployment-all UserDirectoryCompositionTest`.
- [ ] **Step 3: Implement.** Add the modules to `deployment-all`. Add settings to each profile with synthetic cache secrets in standalone and protected placeholders elsewhere. Document `iam:directory` and the user scopes in `docs/iam-realms.md`, and add an Unreleased CHANGELOG entry. Keep `http` profile notes out.
- [ ] **Step 4: Verify green** with the same command, then `mvn -pl deployment-all -am test`. Compare the result against the recorded baseline.
- [ ] **Step 5: Commit** with `git commit -m "Compose the user directory into deployment-all" -- "$@"`.
