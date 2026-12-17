# 4 · Native inbox and composed delivery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Provide a standalone notification inbox with private interactions, shared acknowledgment, resumable push and a gateway provider.

**Architecture:** The service owns its relational state, authorization and event history. Spring MVC streams a consistent snapshot and tails committed changes. A gateway provider calls the service through its SDK using a dedicated client grant.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JUnit Jupiter, Spring Security, Spring MVC SSE, JDBC, Flyway, H2, PostgreSQL and Artemis.

**Spec:** [Approved messaging design](../specs/2026-12-17-messaging-design.md) at `168c168`. Read both documents. Tasks 1–5 are standalone. Task 6 consumes [gateway and SMTP](2026-12-17-messaging-2-gateway.md). Task 7 also needs [HTTP providers](2026-12-17-messaging-3-http.md).

## Global Constraints

- Work in the Chthonios server checkout. Preserve unrelated changes. Use disposable homes, synthetic credentials, embedded services and loopback fixtures only.
- Keep canonical JSON across direct, temporary and exclusive JMS replies and authenticated cluster HTTP. Carry correlation explicitly. Use Camel at service boundaries.
- No IAC dependency, arbitrary caller URIs, automatic retries or logging of addresses, recipients, attachment IDs, bodies, credentials or raw exceptions.
- Use separate realm and subject keys. An authorized sender can deliver before first sign-in. Operators must prevent reuse until old state and replay history expire.
- Personal interactions stay private. Shared acknowledgment is first-writer-wins. No attachments, Document service, browser work, CLI, task engine or gateway persistence.
- Resume strictly after `Last-Event-ID` with at-least-once delivery. End expired or unauthorized streams. Bound buffers and keep database history available across replicas.

## Review Focus

1. A principal and a named inbox with the same text in different realms must never share state (1, 3).
2. Two acknowledgers racing an expiry must yield at most one committed change and no content after expiry (2).
3. A forged peer or a different principal’s cursor cannot open another inbox (3–5).
4. A message arriving between snapshot pages must survive disconnect and replay through another replica (4, 5).
5. One unavailable destination leaves successful inbox receipts intact and cannot cause a second insert (6, 7).

---

## File map and execution

Paths are relative to the server root. Expand braces as file lists. Under each Java root replace `src/main/java` with `src/test/java` for the matching test root (suffix `T`). `D` is `deployment-all/src/test/java/org/chthonios`. `C = core/src/main/java/org/chthonios/core`, `I = api-inbox/src/main/java/org/chthonios/inbox`, `R = api-inbox/src/main/resources`, `B = deployment-all/src/main/resources`. For K = transport or provider, `K/inbox = message-K-inbox/src/main/java/org/chthonios/message/K/inbox`. Each plugin includes `message-K-inbox/pom.xml` and `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.

1. **Transactional inbox store** Register `api-inbox` in `api/pom.xml`. Create `api-inbox/pom.xml`, `I/{Application,conf/InboxDatabase,store/InboxKey,store/InboxStore}.java`, `R/application.properties`, `R/db/migration/inbox/{h2,postgres}/V1.0.0.001__schema.sql` and `C/model/inbox/{Notification,InboxMessage,InboxReceipt,InboxEvent}.java`.
2. **Interactions and retention** Create `I/{service/InboxService,store/Interactions,store/InboxRetention}.java`, `C/model/inbox/{InboxView,InboxPage,Acknowledgment}.java`.
3. **Authorization and direct API** Create `I/{conf/InboxSecurity,conf/InboxSettings,service/InboxAccess,api/InboxApi,bus/InboxRoutes}.java`, `C/sdk/Inbox.java`. Update `C/{bus/Headers,conf/Properties,sdk/ClusterPassphrases}.java`. Modify `core/src/main/resources/application-{amq,amq-exclusive-reply-to,http,in-memory}.properties` for SDK paths.
4. **Durable snapshot and replay** Create `I/stream/{InboxCursor,InboxFeed,SnapshotReader}.java` and update `I/store/InboxStore.java`.
5. **Streaming HTTP boundary** Create `I/{api/InboxStreamApi,stream/InboxSubscription}.java` and `docs/api-inbox.md`.
6. **Inbox transport and native provider** Add both plugin modules to `pom.xml`. Create `transport/inbox/{InboxTransport,InboxContent,InboxConfiguration}.java`, `provider/inbox/{NativeFactory,NativeProvider,InboxGrant,NativeConfiguration}.java` and module descriptors. Update `docs/api-message.md`.
7. **Full composition and operating examples** Modify `deployment-all/pom.xml`, `B/{application,application-standalone,application-compose}.properties`, `docs/{api-message,api-inbox}.md`.

Values introduced by this plan beyond the approved design are proposed implementation defaults. Record `git status -sb` and `mvn -version`. Expect Java 25. Begin with `mvn -pl deployment-all -am test` and record existing failures. For each task, write the named JUnit test in the listed test file using local fixtures. Assertions below are the contract. Add required module descriptors with the first test. A missing reactor module, unrelated compilation error or empty Surefire run proves nothing.

Use the following command in the server root. Red means the named behaviour fails or the intended new symbol is absent. Green means BUILD SUCCESS with all named cases present in the owning Surefire reports, zero failures, errors or skips. For each commit set positional parameters to that task’s listed paths with `set --` after expanding the file map. Use `git add -- "$@" && git diff --cached --check -- "$@"` followed by the specified path-limited commit.

```sh
messaging_test() {
  mvn -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

### Task 1: Transactional inbox store

**Files:** Map row 1. Test `IT/store/InboxStoreTest.java` and `IT/store/InboxPostgresTest.java`.

**Interfaces:** `InboxKey(String realm,Kind kind,String name)` with PERSONAL and NAMED, `Notification(String content,String subject,JsonNode data)`, `InboxReceipt(UUID id)`, `InboxStore.insert(InboxKey key,Notification value,String source,Instant expires): InboxReceipt`. `InboxEvent(long sequence,String type,UUID messageId,String viewer,Instant at)`.

- [ ] Write `createOnDeliveryAndRollback`. Run migrations twice against disposable H2 and a temporary PostgreSQL database. Deliver to alice before sign-in, a named alice and a second realm. Roll back between message and event insertion. Race first delivery on two connections.

```java
assertEquals(3, distinctInboxKeys.size());
assertEquals(0, orphanEvents);
assertEquals(0, orphanMessages);
assertEquals(List.of(1L,2L), committedSequences);
```

- [ ] Verify red with `messaging_test api-inbox InboxStoreTest,InboxPostgresTest`. Expect missing inbox schema or store.

- [ ] Use the api parent and IAM datasource pattern with inbox-qualified beans and Flyway history. Set `spring.datasource.inbox` for its own file under chthonios.home or dedicated PostgreSQL. Use a disposable PostgreSQL test fixture, never a deployment database. Use an integration-test-owned PostgreSQL instance initialized by the test fixture. Check both database dialects against identical invariants.

- [ ] Create inbox rows keyed by realm/kind/name with sequence and replay floor. Key message, interaction, acknowledgment and event rows by inbox plus ID or sequence. Index expiry and descending message sequence. Include viewer on private events and durable transition metadata for replay.

- [ ] Resolve personal keys without account lookup. Serialize increments with an inbox row lock, handle concurrent creation and commit immutable message, verified source, timestamps, new sequence and receipt event atomically. Store content once. Reference it on replay only while visible.

- [ ] Verify green with `messaging_test api-inbox InboxStoreTest,InboxPostgresTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Store immutable inbox notifications and transactional events" -- "$@"`.

### Task 2: Interactions and retention

**Files:** Map row 2. Test `IT/service/InboxServiceTest.java`.

**Interfaces:** Consume `InboxStore`. Expose `list(InboxKey key,String viewer,Long before,int limit): InboxPage`, `get(InboxKey key,String viewer,UUID id): Optional<InboxView>`, `act(InboxKey key,String viewer,UUID id,Action action): InboxView` and `InboxRetention.sweep(Instant now,int limit): int`. Expose `InboxService.deliver(InboxKey key, Notification message, String source): InboxReceipt` resolving expiry from retention policy. Define nested `Action` values DELIVER, READ, SEEN, DISMISS, RESTORE and ACKNOWLEDGE for service and access checks.

- [ ] Write `privateDismissalAndSharedAck`. Use a fixed clock, two readers, simultaneous acknowledgments and a retry. Test dismissed detail access, restore, page boundaries, expiry before cleanup and a cleanup race.

```java
assertFalse(aliceList.contains(id));
assertTrue(bobList.contains(id));
assertEquals(winner, repeatedAck);
assertEquals(1, acknowledgmentEvents);
assertEquals(0, implicitSeenEvents);
assertTrue(afterExpiry.isEmpty());
```

- [ ] Verify red with `messaging_test api-inbox InboxServiceTest`. Expect missing InboxService.

- [ ] Return newest-first keyset pages. Combine immutable message, viewer timestamps and shared actor/time in InboxView. Enforce expiry and inbox key on every query. Fetching and subscribing do not mutate state.

- [ ] Implement seen, dismiss, restore and acknowledge under the same row lock as insert. Persist only effective transitions. Share the first authorized acknowledgment and record private viewer IDs on personal changes. Store expiry tombstones separately from deleted content.

- [ ] Sweep in bounded batches. Delete expired content and interaction records, remove obsolete replay data and advance the floor atomically when pruning creates gaps. Use configurable message and replay retention, with a named-inbox override. Test idempotent multi-replica sweeps. Default to seven days for messages and one day for replay. Persist replay-only expiry tombstones without message text or a cascading reference to the removed row.

- [ ] Verify green with `messaging_test api-inbox InboxServiceTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Separate personal inbox interactions from shared acknowledgment" -- "$@"`.

### Task 3: Authorization and direct API

**Files:** Map row 3. Test `IT/api/InboxApiTest.java`, `CT/sdk/InboxTest.java`.

**Interfaces:** `Inbox.deliver(String target,Notification message,Map<String,String> headers): RemoteExchange<InboxReceipt>` and `Inbox.call(String operation,JsonNode request,Map<String,String> headers): RemoteExchange<JsonNode>`. `InboxAccess.require(AuthenticationDetails caller,String target,Action action): InboxKey`.

- [ ] Write `authorizeTargetsAndReads`. Submit through REST and SDK. Attempt forged headers, wrong service audience, cross-realm targets, an unauthorized acknowledgment and a foreign message ID. Remove then restore named configuration.

```java
assertEquals(List.of(401,403,403,403,404), denials);
assertEquals(0, unauthorizedWrites);
assertEquals(receipt.id(), fetched.message().id());
assertEquals("client:inbox-sender", fetched.message().source());
```

- [ ] Verify red with `messaging_test api-inbox InboxApiTest,InboxTest`. Expect absent Inbox SDK.

- [ ] Wrap ServiceChains, realm trust and TokenChecker under the inbox path without introducing global TokenChecker beans. Require the inbox audience. Bind `chthonios.service.inbox` with named inboxes per realm, owner/reader/acknowledger and sender grants, personal target permission and retention. Read realm and source only from verified credentials.

- [ ] Require `inbox:deliver` plus target grant, `inbox:read` plus ownership or reader grant for reads and personal changes, and read access plus `inbox:ack` and ownership or acknowledger grant for acknowledgment. Deny unknown named targets. Removing configuration hides history.

- [ ] Expose `/inbox/deliver`, `/inbox/me` and `/inbox/inboxes/{name}` with GET messages, GET messages/{id} and POST actions exactly as specified. Mirror through `PRIVILEGED.QUEUE.SERVICE.INBOX.REQ.V1` and authenticated `/inbox/exchange/inbox`. Apply the same checks to direct, temporary and exclusive JMS and trusted cluster HTTP. Return only correlation, service status and safe payload. Use `x-chth-inbox-operation` for deliver, list, get, seen, dismiss, restore and acknowledge. Use `x-chth-inbox-status` for application status.

- [ ] Verify green with `messaging_test api-inbox InboxApiTest,InboxTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Secure native inbox commands and read operations" -- "$@"`.

### Task 4: Durable snapshot and replay

**Files:** Map row 4. Test `IT/stream/InboxFeedTest.java`.

**Interfaces:** `InboxCursor.encode(InboxKey key,String viewer,long sequence): String`, `decode(String cursor,InboxKey key,String viewer): long`, `InboxFeed.snapshot(InboxKey key,String viewer,Consumer<InboxView> sink): String` returns the high-water cursor. `replay(InboxKey key,String viewer,String after,int limit): Page` returns visible changes and a next cursor. Put `ResetRequired`, `InvalidCursor` and `Page` inside InboxFeed. Use `InboxFeed.current(InboxKey key,String viewer): String` for a live-only cursor.

- [ ] Write `resumeAfterSnapshotBoundary`. Pause between pages of two rows in a five-message snapshot. Commit a sixth through a second service. Resume there after completion. Inject a private event and prune a history prefix.

```java
assertEquals(5, snapshotIds.size());
assertEquals(List.of(sixth), replayedReceipts);
assertFalse(otherViewerSawDismissal);
assertThrows(ResetRequired.class, this::behindFloor);
assertThrows(InvalidCursor.class, this::wrongPrincipal);
```

- [ ] Verify red with `messaging_test api-inbox InboxFeedTest`. Expect absent InboxFeed.

- [ ] Use opaque authenticated cursors with a deployment-managed key shared across replicas. Bind version, viewer, inbox, realm and sequence. Keep the event identifier stable across reconnects. Reject tampering, cross-use and future positions. Keep secrets out of URLs. Use a random opaque UUID per stored event and a standard HMAC-SHA256 binding that UUID to the realm, principal and inbox. Look up sequence by UUID after verification. Keep a genesis marker for zero and retain the latest boundary marker through pruning. A valid token for a removed marker requires reset.

- [ ] Read watermark and all snapshot pages under one repeatable read. Only emit completion after checking the replay floor. Tail committed events strictly after the watermark in sequence order using shared polling. Never drop the last page or hold the snapshot transaction while tailing.

- [ ] Filter by viewer and current access. Skip private events for others while advancing position. Hide dismissed content, restore current state, drop expired bytes and expose removal tombstones. Test ack after disconnect, stale cursors, cleanup during snapshot and the live-only starting boundary. Expose receipt, acknowledgment, seen, dismissal, restoration and expiry as `message.received`, `message.acknowledged`, `message.seen`, `message.dismissed`, `message.restored` and `message.expired`.

- [ ] Verify green with `messaging_test api-inbox InboxFeedTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Replay authorized inbox changes across replicas" -- "$@"`.

### Task 5: Streaming HTTP boundary

**Files:** Map row 5. Test `IT/api/InboxStreamApiTest.java`.

**Interfaces:** Use `InboxAccess.require` and `InboxFeed`. `InboxStreamApi.stream(String name, boolean snapshot, String lastEventId): SseEmitter` handles `GET /stream` under both user-facing roots.

- [ ] Write `reconnectAcrossReplicas`. Use two HTTP listeners on one store with the same cursor key. Test initial, live-only, interrupted and resumed subscriptions. Stop reading, expire a token and revoke a grant.

```java
assertEquals(410, stale.statusCode());
assertEquals(1, snapshotCompletionCount);
assertEquals(0, snapshotsWhenResuming);
assertEquals(0, readersAfterDisconnect.get());
assertTrue(closedOnExpiry);
```

- [ ] Verify red with `messaging_test api-inbox InboxStreamApiTest`. Expect missing SSE routes.

- [ ] Authorize before committing text/event-stream. Give Last-Event-ID precedence over snapshot=true. Return 410 on pruned history. Only snapshot completion bears an initial cursor. A partial snapshot restarts in full. Set event IDs on live changes and reset on a gap after headers commit. Use `snapshot.item`, `snapshot.complete` and `reset` for the corresponding control events.

- [ ] Use bounded queues, finite write timeout and heartbeat. Stop work and release JDBC resources on detach, overflow, revoked access or credential expiry. Revalidate scope and access during polling. Document streaming with a bearer header, deduplication, retention, canonical subject spelling, and the prohibition on reassigning usernames while history survives. Default to 100 rows per page, 256 buffered events, 15-second heartbeats and a 30-second write budget. Verify actual socket disconnect and that SSE IDs do not identify another viewer.

- [ ] Verify green with `messaging_test api-inbox InboxStreamApiTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Stream bounded inbox snapshots and resumable events" -- "$@"`.

### Task 6: Inbox transport and native provider

**Files:** Map row 6. Test `provider/inboxT/NativeProviderTest.java`.

**Interfaces:** Implement `MessageTransport<InboxContent>` named `inbox` with `InboxContent(List<String> to,Notification message)`. `MessageProviderFactory<InboxContent>` type `chthonios` binds realm and client. `InboxGrant.bearer(String realm,String client): String` uses `Iam.call`.

- [ ] Write `machineGrantAtExecutionOnly`. Prepare personal and named targets. Verify zero IAM and inbox calls, then issue one successful insert and one lost reply. Try attachments, realm overrides and author forgery.

```java
assertEquals(0, preflightCalls.get());
assertEquals(List.of("accepted","unknown"), statuses);
assertEquals(2, attempts.get());
assertFalse(outgoing.containsValue(senderToken));
```

- [ ] Verify red with `messaging_test message-provider-inbox NativeProviderTest`. Expect missing native provider.

- [ ] Install auto-configuration imports and transitive transport dependency. Accept content, optional subject and data. Reject attachment attributes when only inbox is selected. Prepare a unit per canonical target with no gateway state.

- [ ] Acquire a deployment-owned client_credentials token on execution via IAM for inbox resource and inbox:deliver. Pass only that bearer and correlation to task 3. Use the committed receipt as reference. Record the gateway caller in audit correlation only. No replay on timeout.

- [ ] Verify green with `messaging_test message-provider-inbox NativeProviderTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Deliver notifications with a scoped native inbox provider" -- "$@"`.

### Task 7: Full composition and operating examples

**Files:** Map row 7. Test `D/{MessagingTopologyTest,MessagingProcessesTest}.java`.

**Interfaces:** Consume plans 1–3, tasks 3–6 and `Messages.send(String,Map<String,String>)`. Preserve existing IAM and IAC endpoints and all adapter contracts.

- [ ] Write `fourTransportsNoHiddenCoupling`. Obtain real local IAM account and machine grants with resource and scope. Send one string to SMTP, two Slack instances, Telstra and inbox, mixing success, explicit refusal and lost reply. Reconnect to the inbox. Repeat with a bad final branch.

```java
assertEquals(5, report.deliveries().size());
assertEquals(1, inboxReceipts.size());
assertEquals(1, observedInboxEvents);
assertEquals(0, invalidRequestSideEffects);
assertTrue(defaultCatalogIsEmpty);
```

- [ ] Verify red with `messaging_test deployment-all MessagingTopologyTest,MessagingProcessesTest`. Expect incomplete deployment composition.

- [ ] Include api-inbox and the native provider in deployment-all. Supply isolated datasource defaults and explicit fixture grants, never production credentials. Check startup with no configured targets and distinct security chains. Show separate-process and bundle configurations and examples of adding a plugin.

- [ ] Use disposable ports and a temporary home for independent services, embedded broker and loopback SMTP/HTTP fixtures. Run the same send and resume through standalone, both JMS reply styles and authenticated cluster HTTP. Launch child JVMs from the test runtime classpath for the separate services. Restrict component scans and auto-configuration to each process. Use separately packaged artifacts for the final smoke run. Clean up only fixture-owned resources. With `messaging.packaged=true` launch built service executables for the adapters and inbox, and assemble the gateway classpath from the plain gateway and provider libraries.

- [ ] Verify green with `messaging_test deployment-all MessagingTopologyTest,MessagingProcessesTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Verify independent and bundled messaging deployments" -- "$@"`.

## Completion

- [ ] Run `mvn -pl api-inbox -am package`. Expect an independently startable inbox and passing H2 and PostgreSQL contracts.
- [ ] Run `mvn package` and repeat `mvn -pl deployment-all -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=MessagingProcessesTest -Dmessaging.packaged=true test` against those artifacts. Expect all modules green and all four profiles exercised. Check the reports for skipped cases.
- [ ] Run `git diff --check` and `git status -sb`. Compare staged and unstaged files with the starting state, and record tests, package locations and any unavailable verification.
