# 4 · Notifications (api-notify) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let a service notify people and groups by realm subject and notification type, with channels chosen by preferences under type policy, delivered through api-message and reported per recipient.

**Architecture:** A new `api-notify` service owns the type catalog and its admin overrides, a pure channel planner, and a dispatcher that turns the plan into api-message requests and maps outcomes back to recipients. It resolves recipients with one `Users.resolve` call and sends with `Messages.send`, each under its own client grant. It keeps no history beyond logs and the report.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JDBC, Flyway, H2, PostgreSQL, JUnit Jupiter, Spring MVC, Spring Security, Artemis.

**Spec:** [User gateway design](../specs/2026-12-18-user-gateway-design.md), section "Notifications" in full, plus "Access", "Constraints" and "Calls made in writing this up". Builds on [plan 3](2026-12-18-user-3-preferences.md)'s resolve contract and on [api-message](../../api-message.md). Copy service structure from `api-inbox` and client grants from `spi-message-provider-inbox`'s `InboxGrant`.

## Global Constraints

- Everything in plans 1–3's Global Constraints that applies to a service still binds: IAM checks per service, realm confinement, no logging of addresses, content or raw exceptions, CockroachDB-safe migrations.
- Types are `service/event`, per realm, from configuration at startup plus an admin endpoint for the realm administrator. "Producing services do not register types at runtime." Severities are `info`, `warning`, `critical`.
- Each type has default channels per severity and an optional floor per severity, for example "`critical` must reach at least one of `sms`, `im`".
- Processing steps 1–6 and the report rules are exactly as the spec's "Processing" and "Report" sections say. In short:
  - Refuse an oversize expanded group or a group with no channel before any send.
  - The user's preference applies above the floor. If it does not satisfy the floor, add the floor's channels. Opt-out is not allowed where a floor exists.
  - Unverified matches are never addresses.
  - Split api-message requests under its 100-unit limit.
  - After `failed`, try the recipient's next channel once. Never retry after `unknown`.
  - The overall result is successful only if every recipient has an accepted delivery.
- "A sev-1 notification silently swallowed by a user's opt-out" is a failure: `critical` with a floor always reaches the floor or reports `floor-unmet`.
- "Durable notification jobs, retries beyond the single fallback rule, scheduling or delivery receipts" and templates are out of scope.

## Review Focus

1. A `critical` type with a floor of `sms, im` and a user who opted out must still get an SMS or IM, or be flagged `floor-unmet` (Task 3).
2. A lost api-message reply for one chunk must leave that chunk's recipients `unknown` with no fallback, while other chunks report normally (Task 4).
3. 250 recipients on one provider must become three requests, with every outcome mapped to the right recipient (Task 4).
4. A caller naming a group of 501 must get a refusal and cause no send at all, even to the other users named in the same request (Task 5).
5. A realm admin from `partner` must not be able to change `default`'s types (Task 6).

---

## File map and execution

`N = api-notify/src/main/java/org/chthonios/notify`, `NR = api-notify/src/main/resources`, `NT` = its test root, plus `C`, `CT` and `D` as in plan 1.

1. **Module and type catalog** Register `api-notify` in `api/pom.xml`. Create `api-notify/pom.xml`, `N/{Application,conf/NotifySettings,conf/NotifyDatabase,types/TypeCatalog,types/TypePolicy,types/TypeOverrides}.java`, `NR/application.properties`, `NR/db/migration/notify/{h2,postgres}/V1.0.0.001__types.sql`.
2. **Wire models** Create `C/model/notify/{NotifyRequest,GroupTarget,NotifyContent,NotifyReport,RecipientReport,DeliveryLine,Skip,TypeDefinition}.java`.
3. **Channel planner** Create `N/plan/{ChannelPlanner,RecipientPlan,PlannedChannel}.java`.
4. **Dispatcher** Create `N/send/{Dispatcher,MessageBatches,ClientGrant,RecipientKey}.java`.
5. **Notify service** Create `N/service/NotifyService.java`.
6. **Access, ingress and admin** Create `N/{conf/NotifySecurity,service/NotifyAccess,api/NotifyApi,bus/NotifyRoutes}.java`, `C/sdk/Notifications.java`, `docs/api-notify.md`. Update `C/{bus/Headers,conf/Properties,sdk/ClusterPassphrases}.java` and the core `application-{amq,amq-exclusive-reply-to,http,in-memory}.properties`.
7. **Composition** Modify `deployment-all/pom.xml` and its profiles, `docs/{iam-realms,api-message}.md`, `CHANGELOG.md`. Test `D/NotifyCompositionTest.java`.

Proposed defaults beyond the design:

- Callers use the user-gateway audience, as the spec's access table places `user:notify` there. Admin overrides need the new scope `user:notify:admin`.
- Queue `PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1`, path `POST /notify`, peer path `/notify/exchange/notify`, headers `x-chth-notify-status` and `x-chth-notify-operation`.
- Types are configured as `chthonios.service.notify.realms.<realm>.types.<service>/<event>.defaults.<severity>` (an ordered list of `transport` or `transport:provider`) and `...floors.<severity>` (a set of transports). Admin overrides replace a whole type for a realm and are stored in `notify_type_overrides(realm, type, definition, updated_by, updated_at)`.
- Admin endpoints: `GET /notify/types`, `PUT /notify/types/{service}/{event}`, `DELETE /notify/types/{service}/{event}` (back to configuration).
- Clients: `chthonios.service.notify.clients.user.{id,secret}` (with `user:resolve`) and `chthonios.service.notify.clients.message.{id,secret}` (with `message:send`). Grants are fetched per request, as `InboxGrant` does.
- Group channel choice for an unexpanded group: the first of the group's channels whose transport appears in the type's defaults for that severity, otherwise the first channel the group has.
- Limits: 2000 recipients per notification (the same as resolve), and api-message chunks of at most 100 units.

Use plan 1's test command, red/green rules and path-limited commits. Pause for review after Task 3 (policy) and Task 6 (access).

### Task 1: Module and type catalog

**Files:** Map row 1. Test `NT/types/TypeCatalogTest.java` (with Postgres for the override store).

**Interfaces:**
- `TypeDefinition(Map<String,List<String>> defaults, Map<String,Set<String>> floors)` in core. Severity keys are limited to the three severities.
- `TypeCatalog.find(String realm, String type): Optional<TypePolicy>`, `list(String realm): Map<String,TypeDefinition>`, `override(String realm, String type, TypeDefinition d, String actor)`, `clear(String realm, String type)`.
- `TypePolicy.defaults(String severity): List<ChannelChoice>`, `floor(String severity): Set<String>`.

- [ ] **Step 1: Write `configuredAndOverridden`.** Configure `deploy/failed` with floors on `critical`. Then override it, clear the override, try an unknown severity, and try a floor naming a transport that isn't in the catalog's known set (`mail`, `sms`, `im`, `inbox`).

```java
assertEquals(Set.of("sms","im"), catalog.find("default","deploy/failed").orElseThrow().floor("critical"));
assertTrue(catalog.find("partner","deploy/failed").isEmpty());
assertThrows(IllegalArgumentException.class, () -> catalog.override("default","deploy/failed", withSeverity("sev1"), "admin"));
```

- [ ] **Step 2: Verify red**, implement, and **verify green.**
- [ ] **Step 3: Commit** with `git commit -m "Add api-notify with a configured, overridable type catalog" -- "$@"`.

### Task 2: Wire models

**Files:** Map row 2. Test `CT/model/notify/NotifyWireTest.java`.

**Interfaces:**
- `GroupTarget(String name, boolean expand)`. `NotifyContent(String text, Map<String,JsonNode> extensions)`, where `extensions` are passed to api-message as typed transport fields, as api-message accepts them. `NotifyRequest(String type, String severity, NotifyContent content, List<String> users, List<GroupTarget> groups)`.
- `DeliveryLine(String transport, String provider, String status, String reference, String error, boolean fallback)`. `Skip(String transport, String reason)` with reasons `no-address`, `opted-out` and `no-verified-link`.
- `RecipientReport(String subject, String group, List<DeliveryLine> deliveries, List<Skip> skipped, boolean floorUnmet)`. Exactly one of `subject` and `group` is set.
- `NotifyReport(boolean successful, List<RecipientReport> recipients, List<Refusal> refused)`, reusing plan 3's `Refusal`. `successful` is computed in the constructor, as `DeliveryReport` does.

- [ ] **Step 1: Write `roundTripAndSuccessRule`.** Cover a round trip, `successful` false when any recipient lacks an accepted line, and `successful` false when the list is empty.
- [ ] **Step 2: Verify red**, implement, **verify green** and commit with `git commit -m "Define notification wire models" -- "$@"`.

### Task 3: Channel planner

**Files:** Map row 3. Test `NT/plan/ChannelPlannerTest.java`.

**Interfaces:**
- `PlannedChannel(String transport, String provider, String target)`.
- `RecipientPlan(String subject, String group, List<PlannedChannel> channels, List<Skip> skipped, boolean floorUnmet)`. `channels` is ordered: the first is primary and the next is the only fallback.
- `ChannelPlanner.plan(TypePolicy policy, String severity, ResolveReply resolved): List<RecipientPlan>`. It is pure, with no I/O.

- [ ] **Step 1: Write `preferencesAboveTheFloor`.** Table-test these rows, each with its expected channels, skips and flag:
  - no preference → the type defaults;
  - preference `im, mail` with no floor → `im, mail`;
  - preference `mail` with floor `sms, im` → `mail, sms` (floor added once, in the floor's order);
  - opt-out with no floor → skipped `opted-out`;
  - opt-out with a floor → the floor channels, with the opt-out ignored;
  - floor `sms` and no mobile → `floorUnmet`;
  - preference `im:slack-corp` without a verified link → `no-verified-link`;
  - a group channel recipient.

```java
assertEquals(List.of("mail","sms"), transports(row("mail-pref-sms-floor")));
assertTrue(row("optout-floor").skipped().isEmpty());
assertTrue(row("no-mobile-sms-floor").floorUnmet());
assertEquals("no-verified-link", only(row("slack-no-link").skipped()).reason());
```

- [ ] **Step 2: Verify red**, implement, and **verify green.** A channel whose address is missing becomes a skip, never a planned channel. The floor is satisfied when any planned channel's transport is in the floor set.
- [ ] **Step 3: Commit** with `git commit -m "Plan channels from preferences under type floors" -- "$@"`.

**Pause for review.**

### Task 4: Dispatcher

**Files:** Map row 4. Test `NT/send/DispatcherTest.java` with a fake `Messages`.

**Interfaces:**
- `MessageBatches.build(List<RecipientPlan> plans, NotifyContent content, int round): List<Batch>`, where `Batch(String transport, String provider, List<Slot> slots, MessageRequest request)` and a slot maps a unit to a recipient. One batch covers one transport and provider instance, with at most 100 units.
- `RecipientKey(String subject, String group)`, matching `RecipientPlan`'s identity.
- `Dispatcher.send(List<RecipientPlan> plans, NotifyContent content, String correlationId): Map<RecipientKey, List<DeliveryLine>>`.
- `ClientGrant.bearer(String realm, String client, String secret, String audience, String scope): String`, generalised from `InboxGrant`.

- [ ] **Step 1: Write `chunkMapAndFallback`.** Use 250 `im` recipients on one provider and 3 `mail` recipients. Make the second `im` chunk's reply lost (an exception). Make one mail recipient `failed` with an `sms` fallback planned, and another `unknown` with a fallback planned.

```java
assertEquals(List.of(100,100,50), imChunkSizes());
assertEquals("unknown", line(report, "im-150").status());
assertFalse(hasFallback(report, "im-150"));
assertEquals(List.of("failed","accepted"), statuses(report, "mail-1"));
assertTrue(lines(report, "mail-1").get(1).fallback());
assertEquals(List.of("unknown"), statuses(report, "mail-2"));
```

- [ ] **Step 2: Verify red**, implement, and **verify green.** Send the batches of one round concurrently, at most 4 at a time. Address units by explicit transport and provider selection, so api-message never falls back to defaults. Map outcomes by unit number. The fallback round sends only to recipients whose primary came back `failed`.
- [ ] **Step 3: Commit** with `git commit -m "Dispatch planned channels through api-message" -- "$@"`.

### Task 5: Notify service

**Files:** Map row 5. Test `NT/service/NotifyServiceTest.java`.

**Interfaces:** `NotifyService.notify(String realm, NotifyRequest request, String correlationId): NotifyReport`.

- [ ] **Step 1: Write `refuseBeforeAnySend`.** An unknown type gives 400 with no resolve and no send. A group refusal from resolve gives a report with `refused` and zero sends, even for valid users in the same request. A stale snapshot still notifies. A resolve outage gives 503 with no send.

```java
assertEquals(0, messages.calls());
assertEquals("too-many-members", only(report.refused()).reason());
assertFalse(report.successful());
```

- [ ] **Step 2: Verify red**, implement, and **verify green.**
- [ ] **Step 3: Commit** with `git commit -m "Validate, resolve, plan and send notifications" -- "$@"`.

### Task 6: Access, ingress and admin

**Files:** Map row 6. Tests `NT/service/NotifyAccessTest.java`, `NT/api/NotifyApiTest.java`, `CT/sdk/NotificationsTest.java`.

**Interfaces:** `Notifications.notify(String bearer, NotifyRequest request): RemoteExchange<NotifyReport>`, `types(bearer)`, `overrideType(...)`, `clearType(...)`.

- [ ] **Step 1: Write `notifyAccess`.** Notify with and without `user:notify`. A `partner` admin overriding a type touches only `partner`. Forged identity headers on the bus are refused. A lost reply leaves the SDK caller with an `unknown`-style error rather than a guessed report.
- [ ] **Step 2: Verify red**, implement by copying plan 1 Task 7's security and ingress pattern, and **verify green.** Write `docs/api-notify.md`: types, policy, the processing order, the report, and "a lost reply can mean the notification was sent".
- [ ] **Step 3: Commit** with `git commit -m "Expose notifications over HTTP and the bus" -- "$@"`.

**Pause for review.**

### Task 7: Composition

**Files:** Map row 7. Test `D/NotifyCompositionTest.java`.

- [ ] **Step 1: Write `notifyThroughTheGateway`.** In standalone with api-user, api-message (inbox and SMTP to a loopback GreenMail) and IAM: notify `alice` and an expanded group with `deploy/failed` `critical`. Assert an inbox message for each person, an email to `alice`, and a report with one accepted line per recipient. Repeat with `api-notify` as a separate process.
- [ ] **Step 2: Verify red**, then implement the clients (`notify-user`, `notify-message`) and settings in each profile (development values in standalone and compose, placeholders in deployment), docs and CHANGELOG. **Verify green**, then run `mvn -pl deployment-all -am test`.
- [ ] **Step 3: Commit** with `git commit -m "Compose api-notify into deployment-all" -- "$@"`.
