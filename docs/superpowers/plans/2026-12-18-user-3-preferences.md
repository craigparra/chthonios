# 3 · Preferences and recipient resolution Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let each principal keep notification preferences, let admins give groups a channel, and give `api-notify` one bulk call that turns users and groups into recipients with addresses and preferences.

**Architecture:** `api-user` stores one preference document per principal and one channel per group link, both guarded against reuse. A resolve service reads the snapshot, verified links and preferences, and returns everything `api-notify` needs to choose channels, without choosing them itself. Core owns the wire models and SDK calls.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JDBC, Flyway, H2, PostgreSQL, JUnit Jupiter, Spring MVC, Spring Security.

**Spec:** [User gateway design](../specs/2026-12-18-user-gateway-design.md), sections "Preferences", "Notifications" (steps 2 and 4), "Access" and "Calls made in writing this up". Builds on [plan 1](2026-12-18-user-1-directory.md) and [plan 2](2026-12-18-user-2-links.md).

## Global Constraints

- Everything in plans 1 and 2's Global Constraints still binds.
- "One record per `(realm, subject, anchor)` … readable and writable by the principal (`user:self`) and readable by `api-notify`." "The reuse guard applies: a different anchor starts from defaults."
- "For each notification type, or a wildcard per service, a preference lists channels in order of preference: a transport and, optionally, a provider instance. A principal can opt out of a type where policy allows." Policy lives in `api-notify`. `api-user` stores the choice and never judges it.
- "Recipients are named by realm subject only."
- "Group-level links (a group's Slack or Teams channel) are admin-asserted only."
- Addresses: "mail and mobile from the directory, IM from verified links, the inbox from the subject. Unverified matches are never addresses."
- "An expanded group becomes its transitive members, refused before any send if it exceeds the configured member limit. An unexpanded group becomes its own channel … A group with no channel is refused before any send."
- `api-notify` calls `api-user` "with its own client and a scope for bulk resolution (proposed `user:resolve`). Every query is confined to the caller's realm."

## Review Focus

1. A person whose username was reused must get defaults, not the earlier person's opt-outs (Task 2).
2. An expanded group one member over the limit must be refused whole, never truncated (Task 5).
3. A `user:self` or person token must never be able to call resolve and harvest addresses (Task 6).
4. A suspended link must never become an IM address (Task 5).
5. Two writes of one preference document racing must not lose an update silently (Tasks 2 and 3).

---

## File map and execution

Abbreviations as in plans 1 and 2.

1. **Preference and group-link store** Create `R/db/migration/user/{h2,postgres}/V1.0.0.003__preferences.sql`, `U/store/{PreferenceStore,GroupLinkStore,GroupLinkRecord}.java`.
2. **Preference model and service** Create `C/model/user/{UserPreferences,TypePreference,ChannelChoice}.java`, `U/preference/PreferenceService.java`.
3. **Preference API** Modify `U/api/UserApi.java`, `U/bus/UserRoutes.java`, `C/sdk/Users.java`, `docs/api-user.md`.
4. **Group links** Create `U/link/GroupLinkService.java`. Modify `U/api/UserApi.java`, `U/bus/UserRoutes.java`, `C/sdk/Users.java`.
5. **Resolve service** Create `C/model/user/{ResolveRequest,GroupSelector,ResolveReply,Recipient,Addresses,ImTarget,GroupChannel,Refusal}.java`, `U/resolve/ResolveService.java`.
6. **Resolve access and ingress** Modify `U/service/UserAccess.java`, `U/api/UserApi.java`, `U/bus/UserRoutes.java`, `C/sdk/Users.java`, `docs/api-user.md`.
7. **Composition** Modify deployment-all configuration, `docs/{api-user,iam-realms}.md`, `CHANGELOG.md`. Test `D/UserResolveCompositionTest.java`.

Proposed defaults beyond the design:

- Tables: `user_preferences(realm, subject, anchor, version, document, updated_at)` with primary key `(realm, subject)`; `user_group_links(realm, group_name, instance, target, asserted_by, asserted_at)` with primary key `(realm, group_name, instance)`. Anchors are source-qualified as in plan 2.
- Preference document: `{"types": {"<service>/<event>" | "<service>/*": {"channels": [{"transport": "im", "provider": "slack-corp"}, {"transport": "mail"}], "optOut": false}}}`. At most 64 type entries and 8 channels each. Transport and provider names match `[a-z][a-z0-9-]{0,62}`; a type matches `[a-z][a-z0-9-]{0,62}/([a-z][a-z0-9-]{0,62}|\*)`.
- `GET /user/me/preferences` returns the document and an `ETag` of its version. `PUT /user/me/preferences` requires `If-Match` (428 without it, 412 on mismatch). `DELETE` resets to defaults.
- Group links: `PUT /user/groups/{name}/links/{instance}` with `{"target": ...}`, and `DELETE`, under `user:links:admin`. The target is the provider's own channel identifier. A group's `mail` from the snapshot is its implicit `mail` channel.
- `POST /user/resolve` with `ResolveRequest`. Member limit 500 per expanded group and 2000 recipients per request.
- `user:resolve` is accepted only from client credentials, whose subject starts with `client:`, following the `api-inbox` sender convention.

Use plan 1's `user_test` command, red/green rules and path-limited commits. Pause for review after Task 6.

### Task 1: Preference and group-link store

**Files:** Map row 1. Tests `UT/store/PreferenceStoreTest.java`, `UT/store/GroupLinkStoreTest.java`, plus the Postgres variant of each, as plan 2 Task 1 did.

**Interfaces:**
- `PreferenceStore.read(String realm, String subject): Optional<Stored>` with `Stored(String anchor, long version, JsonNode document)`; `write(String realm, String subject, String anchor, long expectedVersion, JsonNode document): long` (returns the new version; `expectedVersion` 0 means create); `delete(String realm, String subject): boolean`. A version mismatch throws `VersionConflictException`.
- `GroupLinkRecord(String realm, String group, String instance, String target, String assertedBy, Instant assertedAt)`. `GroupLinkStore.put`, `remove`, `find(String realm, String group): List<GroupLinkRecord>`.

- [ ] **Step 1: Write `versionedWrites`.** Create, update with the right version, update with a stale version, two writers racing from the same version, and a write with a new anchor and version 0 over an existing row (allowed: it replaces the earlier person's document).

```java
assertEquals(1, store.write("default","alice",a1,0,doc1));
assertThrows(VersionConflictException.class, () -> store.write("default","alice",a1,0,doc2));
assertEquals(1, successes(race));
assertEquals(1, store.write("default","alice",a2,0,doc3));
```

- [ ] **Step 2: Write `groupLinks`**: put, replace, remove, and a realm-confined find.
- [ ] **Step 3: Verify red**, implement with one statement per schema change, and **verify green** on H2 and Postgres.
- [ ] **Step 4: Commit** with `git commit -m "Store versioned preferences and group channels" -- "$@"`.

### Task 2: Preference model and service

**Files:** Map row 2. Tests `CT/model/user/PreferenceWireTest.java`, `UT/preference/PreferenceServiceTest.java`.

**Interfaces:**
- `ChannelChoice(String transport, String provider)`. `TypePreference(List<ChannelChoice> channels, boolean optOut)`. `UserPreferences(Map<String,TypePreference> types, long version)`. Absent lists and maps deserialise as empty.
- `PreferenceService.read(String realm, String subject): UserPreferences` (version 0 and empty when there is none or the anchor differs), `write(String realm, String subject, long version, UserPreferences preferences): UserPreferences`, `reset(String realm, String subject)`, `forType(UserPreferences p, String type): Optional<TypePreference>` (an exact type wins over the service wildcard).

- [ ] **Step 1: Write `anchorResetsAndValidation`.** Store opt-outs for `alice`, reanchor her, and read defaults. Reject a 65th type, a 9th channel, a bad transport name, a type `deploy/*/x`, and a duplicate channel in one list.

```java
reanchor("alice");
assertTrue(service.read("default","alice").types().isEmpty());
assertEquals(0, service.read("default","alice").version());
assertEquals("im", service.forType(prefs, "deploy/failed").orElseThrow().channels().getFirst().transport());
assertEquals(List.of(), service.forType(prefs, "build/done").orElseThrow().channels());
assertThrows(IllegalArgumentException.class, () -> service.write("default","alice",0,tooMany));
```

- [ ] **Step 2: Verify red**, implement, and **verify green.** A principal must exist in the snapshot to have preferences. Writes use the current source-qualified anchor.
- [ ] **Step 3: Commit** with `git commit -m "Validate preferences and reset them on reuse" -- "$@"`.

### Task 3: Preference API

**Files:** Map row 3. Tests `UT/api/PreferenceApiTest.java`, `CT/sdk/UsersTest.java`.

**Interfaces:** `Users.preferences(bearer): RemoteExchange<UserPreferences>`, `Users.savePreferences(bearer, long version, UserPreferences): RemoteExchange<UserPreferences>`, `Users.resetPreferences(bearer)`.

- [ ] **Step 1: Write `selfOnlyAndConditional`.** Get, put with `If-Match`, put without it (428), put with a stale `ETag` (412), and delete. A client token gets 403. A `user:profile` token cannot read another person's preferences (there is no such route). Over the bus, the version travels in `x-chth-user-version`.
- [ ] **Step 2: Verify red**, implement on `UserApi` and `UserRoutes`, and **verify green.** Document the endpoints and the document shape.
- [ ] **Step 3: Commit** with `git commit -m "Let principals read and write their preferences" -- "$@"`.

### Task 4: Group links

**Files:** Map row 4. Test `UT/link/GroupLinkServiceTest.java`, `UT/api/GroupLinkApiTest.java`.

**Interfaces:** `GroupLinkService.assertChannel(String realm, String group, String instance, String target, String actor)`, `remove(...)`, `channels(String realm, String group): List<GroupChannel>`. The instance must exist in the realm's link catalog and offer `address`. The group must exist in the snapshot.

- [ ] **Step 1: Write `adminAssertedChannels`.** An admin asserts a channel for `all-staff` on a test link provider that offers `address`. Also cover an unknown group (404), an instance without addresses (400), a `user:self` caller (403), and the snapshot `mail` appearing as an implicit `mail` channel.
- [ ] **Step 2: Verify red**, implement, and **verify green.**
- [ ] **Step 3: Commit** with `git commit -m "Let admins give groups their own channels" -- "$@"`.

### Task 5: Resolve service

**Files:** Map row 5. Tests `CT/model/user/ResolveWireTest.java`, `UT/resolve/ResolveServiceTest.java`.

**Interfaces:**
- `GroupSelector(String name, boolean expand)`. `ResolveRequest(List<String> users, List<GroupSelector> groups, String type)`.
- `Addresses(List<String> mail, List<String> sms, List<ImTarget> im, List<String> inbox)` with `ImTarget(String provider, String target)`, a core record mirroring the SPI's `DeliveryAddress` without the transport.
- `Recipient(String subject, String via, Addresses addresses, TypePreference preference)`, where `via` is `user` or `group:<name>`, and `preference` is the type's entry or null.
- `GroupChannel(String group, String transport, String provider, String target)`. `Refusal(String name, String reason)` with reasons `unknown`, `not-a-person`, `too-many-members`, `no-channel`.
- `ResolveReply(List<Recipient> recipients, List<GroupChannel> channels, List<Refusal> refused, Instant snapshotAt, boolean stale)`.
- `ResolveService.resolve(String realm, ResolveRequest request): ResolveReply`.

- [ ] **Step 1: Write `resolveUsersAndGroups`.** Cover: a user named directly and also through an expanded group, who appears once with `via = user`; a group of 501 people with `expand`; an unexpanded group with mail and a group link; an unexpanded group with neither; a service account named directly (`not-a-person`); an unknown subject; a suspended link (no IM address); an unverified match (no address); and a recipient whose preference opts out (still returned, and the choice is `api-notify`'s).

```java
assertEquals(1, count(reply, "alice"));
assertEquals("too-many-members", refusal(reply, "huge").reason());
assertEquals(0, countVia(reply, "group:huge"));
assertEquals(List.of("mail","im"), transports(channelsOf(reply, "all-staff")));
assertEquals("no-channel", refusal(reply, "quiet").reason());
assertTrue(addresses(reply, "bob").im().isEmpty());
assertTrue(addresses(reply, "carol").im().isEmpty());
assertTrue(preference(reply, "dave").optOut());
assertEquals(List.of("user:alice"), addresses(reply, "alice").inbox());
```

- [ ] **Step 2: Verify red**, implement, and **verify green.** Mail comes from the card `email` and SMS from `mobile`. IM comes from each verified link's provider `address`, which runs in the profile section limit with its timeout. A timed-out link gives no address and is not an error. Inbox is always `user:<subject>`. Enforce the request limit of 2000 recipients by refusing the whole request with 400.
- [ ] **Step 3: Commit** with `git commit -m "Resolve users and groups into recipients" -- "$@"`.

### Task 6: Resolve access and ingress

**Files:** Map row 6. Tests `UT/service/UserAccessTest.java`, `UT/api/ResolveApiTest.java`, `CT/sdk/UsersTest.java`.

**Interfaces:** `UserAccess.Operation.RESOLVE` → `user:resolve`, client subjects only. `Users.resolve(String bearer, ResolveRequest request): RemoteExchange<ResolveReply>`.

- [ ] **Step 1: Write `resolveIsForServiceClients`.** A client with `user:resolve` resolves. A person token that somehow holds `user:resolve` gets 403. A client from realm `partner` resolving `alice` gets `unknown`. A body over the limit gets 400. A forged identity header on the bus is refused.
- [ ] **Step 2: Verify red**, implement, and **verify green.** Document resolve in `docs/api-user.md`, including that it returns addresses and so must only be granted to notification services.
- [ ] **Step 3: Commit** with `git commit -m "Expose recipient resolution to notification clients" -- "$@"`.

**Pause for review.**

### Task 7: Composition

**Files:** Map row 7. Test `D/UserResolveCompositionTest.java`.

- [ ] **Step 1: Write `resolveInTheBundle`.** In standalone, register a development client `user-notify` with `user:resolve`, save `alice`'s preferences, assert a link through a test link provider that offers `address` (the real Slack and Teams providers arrive in plans 5 and 6), assert a group channel, and resolve a user plus an expanded and an unexpanded group. Repeat with `api-user` as a separate process.
- [ ] **Step 2: Verify red**, implement the configuration and docs (scopes in `docs/iam-realms.md`, CHANGELOG entry), and **verify green.** Then run `mvn -pl deployment-all -am test`.
- [ ] **Step 3: Commit** with `git commit -m "Compose preferences and resolution into deployment-all" -- "$@"`.
