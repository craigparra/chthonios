# 2 · Message gateway and SMTP provider Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver a single text or structured request through a Spring-composed gateway with strict preflight and ordered per-unit outcomes.

**Architecture:** Core owns the wire format. Java plugins declare typed fields and prepare immutable deliveries, while the gateway owns selection, dispatch and reporting. SMTP proves the full path.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JUnit Jupiter, Spring MVC, Spring Security and Artemis.

**Spec:** [Approved messaging design](../specs/2026-12-17-messaging-design.md) at `168c168`. Read both documents. Use [named SMTP](2026-12-17-messaging-1-mail.md) for the initial provider.

## Global Constraints

- Work in the Chthonios server checkout. Preserve unrelated changes. Use disposable homes, synthetic credentials, embedded services and loopback fixtures only.
- Keep canonical JSON across direct, temporary and exclusive JMS replies and authenticated cluster HTTP. Carry correlation explicitly. Use Camel at service boundaries.
- No IAC dependency, arbitrary caller URIs, automatic retries or logging of addresses, recipients, attachment IDs, bodies, credentials or raw exceptions.
- Provider fields override transport fields, which override common fields. Headers win at the same level. Omission inherits, supplied values replace.
- Default caps are 100 units per request and eight concurrent calls per gateway replica. Preflight has no external effects. Each unit runs once.
- Immediate execution only. No fallback, durable job, runtime plugin reload or Camel Exchange in SPI methods.

## Review Focus

1. Duplicate JSON keys or conflicting aliases must fail before selection (1, 3).
2. A plugin outside the application scan must load without activating new targets (2, 6).
3. Hyphenated names cannot redirect an override to another instance (3).
4. A bad last unit must prevent earlier valid sends, a lost reply must leave siblings eligible (4).
5. Bus identity headers cannot forge access or disclose Bcc in a response (5, 6).

---

## File map and execution

Paths are relative to the server root. Expand braces as file lists. Under each Java root replace `src/main/java` with `src/test/java` for the matching test root (suffix `T`). `D` is `deployment-all/src/test/java/org/chthonios`. `C = core/src/main/java/org/chthonios/core`, `G = api-message/src/main/java/org/chthonios/message`, `S = message-spi/src/main/java/org/chthonios/message/spi`. For plugin kind K and name N use `K/N = message-K-N/src/main/java/org/chthonios/message/K/N`. Each plugin includes its module POM and `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.

1. **Canonical send SDK** Create `C/model/message/{MessageInput,MessageRequest,DeliveryReport,DeliveryResult}.java`, `C/sdk/Messages.java`. Update `C/{bus/Headers,conf/Properties,sdk/ClusterPassphrases}.java`. Modify `core/src/main/resources/application-{amq,amq-exclusive-reply-to,http,in-memory}.properties` for SDK paths.
2. **Plugin SPI and startup registry** Register `message-spi` in `pom.xml` and `api-message` in `api/pom.xml`. Create both module POMs, `G/Application.java`, `api-message/src/main/resources/application.properties`, `G/conf/{MessageCatalog,MessageSettings}.java` and `S/{MessageTransport,MessageProviderFactory,MessageProvider,ProviderConfiguration,MessageContext,ProviderContext,Delivery,DeliveryTarget,DeliveryOutcome,Field}.java`.
3. **Selection and metadata** Create `G/resolve/{HeaderIndex,MessageResolver,ResolvedBranch}.java`.
4. **Pure planning and bounded dispatch** Create `G/service/{DeliveryPlanner,DeliveryPlan,DeliveryExecutor,MessageService}.java`.
5. **Authenticated ingress** Create `G/{api/MessageApi,bus/MessageRoutes,conf/MessageSecurity}.java`, `docs/api-message.md`.
6. **Mail transport and SMTP plugin** Register `message-transport-mail` and `message-provider-smtp` under `pom.xml`. Create `transport/mail/{MailTransport,MailConfiguration}.java`, `provider/smtp/{SmtpFactory,SmtpProvider,SmtpConfiguration}.java` and both library descriptors. Modify `deployment-all/pom.xml`.

Values introduced by this plan beyond the approved design are proposed implementation defaults. Record `git status -sb` and `mvn -version`. Expect Java 25. Begin with `mvn -pl deployment-all -am test` and record existing failures. For each task, write the named JUnit test in the listed test file using local fixtures. Assertions below are the contract. Add required module descriptors with the first test. A missing reactor module, unrelated compilation error or empty Surefire run proves nothing.

Use the following command in the server root. Red means the named behaviour fails or the intended new symbol is absent. Green means BUILD SUCCESS with all named cases present in the owning Surefire reports, zero failures, errors or skips. For each commit set positional parameters to that task’s listed paths with `set --` after expanding the file map. Use `git add -- "$@" && git diff --cached --check -- "$@"` followed by the specified path-limited commit.

```sh
messaging_test() {
  mvn -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

### Task 1: Canonical send SDK

**Files:** Map row 1. Test `CT/sdk/MessagesTest.java`.

**Interfaces:** Produce `MessageInput.decode(byte[] body, String contentType): MessageRequest`, `MessageRequest(Map<String,JsonNode> fields)`, `DeliveryResult(int unit,String transport,String provider,String target,String status,String reference,String error)`, `DeliveryReport(boolean successful,List<DeliveryResult> deliveries)`. `Messages.send(String|MessageRequest body, Map<String,String> headers): RemoteExchange<DeliveryReport>`.

- [ ] Write `singleEncoding`. Capture raw direct requests. Compare a literal JSON-looking string with an object, a nested duplicate key, null and an array.

```java
assertTrue(read(textWire).isString());
assertTrue(read(objectWire).get("transports").isObject());
assertThrows(IllegalArgumentException.class, this::duplicateNestedKey);
assertEquals(1, single.deliveries().size());
```

- [ ] Verify red with `messaging_test core MessagesTest`. Expect missing Messages.

- [ ] Use an isolated strict Jackson reader, reject duplicate keys and trailing tokens. Accept UTF-8 text/plain only at public HTTP ingress. Normalize strings into content for resolution. Serialize structured maps at the root without a fields wrapper and snapshot nested nodes.

- [ ] Follow `Iam.call` for request/reply status via `x-chth-message-status`, correlation and sanitized validation errors. Define `send` and `PRIVILEGED.QUEUE.SERVICE.MESSAGE.REQ.V1` with profile-specific direct, JMS and trusted `/message/exchange/message` targets. Include caller bearer only on the authenticated service hop.

- [ ] Verify green with `messaging_test core MessagesTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Define the send wire contract and Messages SDK" -- "$@"`.

### Task 2: Plugin SPI and startup registry

**Files:** Map row 2. Test `GT/conf/MessageCatalogTest.java`.

**Interfaces:** `MessageTransport<T>` exposes `String name()`, `Class<T> attributes()`, `List<Field> fields()`, `T resolve(MessageContext input)`. `MessageProviderFactory<T>` exposes `String type()`, `String transport()`, `Class<T> attributes()`, `List<Field> fields()`, `MessageProvider<T> create(ProviderConfiguration config)`. `MessageProvider<T>.prepare(T message, ProviderContext context): List<Delivery>`. `Delivery.target(): DeliveryTarget`, `Delivery.execute(): DeliveryOutcome`. Define `MessageCatalog.branch(String transport,String instance): Binding<?>` with nested `Binding<T>(MessageTransport<T> transport, MessageProvider<T> provider, List<Field> extensions)` and `defaults(): List<String>` for transports.

- [ ] Write `composeSelectedInstances`. Register a test transport and two instances of one type. Try missing transport, duplicate registration, class mismatch, dangling defaults and empty configuration.

```java
assertEquals(List.of("primary","secondary"), catalog.instances("mail"));
assertEquals(List.of("primary"), catalog.defaults("mail"));
assertTrue(empty.transports().isEmpty());
assertThrows(IllegalArgumentException.class, this::wrongTransportClass);
```

- [ ] Verify red with `messaging_test api-message MessageCatalogTest`. Expect absent registry.

- [ ] Keep SPI free of Camel and Spring with Jackson data only. Use `Field(String name,String alias,Class<?> type)`, `ProviderConfiguration(String name,Map<String,String> settings)`, both contexts with `Map<String,JsonNode> fields, String correlationId`, `DeliveryTarget(String label)` and `DeliveryOutcome(String status,String reference,String error)`. Snapshot inputs and redact diagnostics.

- [ ] Use root parent for libraries, `api` for the gateway. Bind `chthonios.service.message` exactly as in the design, including `defaults` maps at common, transport and instance levels. Discover ordered beans as in RealmsConfiguration. Support one explicitly configured instance keyed by type with omitted type. Verify unique type per transport and assignability. Use the managed Jackson dependency for SPI, and declare Spring Boot autoconfigure and starter-test (test scope) explicitly on plugin libraries. Do not inherit the executable bus build in library modules.

- [ ] Build an immutable registry with `transports(): List<String>`, `instances(String): List<String>`, `defaults(String): List<String>`, typed pair lookup and no remote calls. Reject invalid configurations before enabling routes.

- [ ] Verify green with `messaging_test api-message MessageCatalogTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Compose typed message plugins into a startup catalog" -- "$@"`.

### Task 3: Selection and metadata

**Files:** Map row 3. Test `GT/resolve/MessageResolverTest.java`.

**Interfaces:** Consume `MessageCatalog`, `Field` and `MessageRequest`. Produce `MessageResolver.resolve(MessageRequest request,Map<String,String> headers,String correlationId): List<ResolvedBranch>` where `ResolvedBranch<T>(String transport,String instance,Binding<T> binding,MessageContext message,ProviderContext provider)` retains the paired types. Capture the wildcard inside a generic planning helper.

- [ ] Write `resolveSelectedBranches`. Table-test every prefix of the precedence chain. Select two IM providers in reverse lexical order, remove a mail branch, clear inherited cc, pass unknown and empty selectors and test collisions between a-b and a plus b. Include a field supported only by an unselected provider, a null body entry, a repeated selector, and a mail field excluded from IM.

```java
assertEquals(List.of("engineering","corporate"), names(headerOrder));
assertEquals("provider-header", winner.content());
assertTrue(cleared.cc().isEmpty());
assertThrows(IllegalArgumentException.class, this::ambiguousHeader);
assertThrows(IllegalArgumentException.class, this::conflictingAttachmentAliases);
assertFalse(imFields.containsKey("bcc"));
assertEquals(0, invalidInputsAccepted);
```

- [ ] Verify red with `messaging_test api-message MessageResolverTest`. Expect missing MessageResolver.

- [ ] Build a case-insensitive table from the full common, transport and instance aliases including selectors. Reserve the attachment alias. Fail collisions at startup. Reject repeated headers before conversion to a map. Only map keys and selector headers select. Preserve matching attributes on replacement. Sort map keys lexically and retain list order.

- [ ] Apply the seven levels in the spec. Merge per field including collection replacement. Validate selector duplicates, nulls, field types, unsupported fields and explicit empty maps. Ignore deselected known branch metadata. Bind wider attributes only where applicable. Return path-specific errors without values.

- [ ] Verify green with `messaging_test api-message MessageResolverTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Resolve scoped message selectors and typed overrides" -- "$@"`.

### Task 4: Pure planning and bounded dispatch

**Files:** Map row 4. Test `GT/service/MessageServiceTest.java`.

**Interfaces:** `DeliveryPlanner.plan(List<ResolvedBranch> branches): DeliveryPlan`, `DeliveryExecutor.execute(DeliveryPlan plan): DeliveryReport`, `MessageService.send(MessageRequest request,Map<String,String> headers,String correlationId): DeliveryReport`.

- [ ] Write `planEverythingBeforeCalling`. Use fake plugins with latches to finish out of order across concurrent requests. Reject the last provider, zero units and 101 units. Accept 100. Simulate saturation, worker failure and timeout.

```java
assertEquals(0, sendsAfterInvalidPlan.get());
assertEquals(8, peakAcrossRequests.get());
assertEquals(List.of("unknown","failed","accepted"), statuses(report));
assertFalse(report.successful());
assertEquals(3, invocations.get());
```

- [ ] Verify red with `messaging_test api-message MessageServiceTest`. Expect missing MessageService.

- [ ] Invoke transport resolve then provider prepare for each selected pair. Collect validation failures and label one-based units before running any. Require at least one unit per branch. Freeze the entire plan in deterministic order.

- [ ] Reserve bounded request admission before dispatch. Share eight worker permits per replica, bound pending plans and refuse overload before starting. Enforce finite per-unit waits without releasing capacity for an effect still running. Preserve correlation without thread-local inheritance. Store outcomes by ordinal. Never replay, roll back or expose an exception string. Default to 16 admitted plans, 30 seconds per unit and a configurable gateway reply wait that covers queued work plus all dispatch waves at the configured limits. Make bounds configurable and document queueing and total timeout limits across all profiles.

- [ ] Map definite pre-submission failure to `failed`, ambiguous exceptions to `unknown`, accepted only on provider confirmation. Return a safe error code, optional safe target and reference. Drain workers on shutdown.

- [ ] Verify green with `messaging_test api-message MessageServiceTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Preflight and execute immutable delivery plans once" -- "$@"`.

### Task 5: Authenticated ingress

**Files:** Map row 5. Test `GT/api/MessageApiTest.java`.

**Interfaces:** Consume `MessageService.send`. Expose `POST /message/send`, `send` bus operation and peer-only `POST /message/exchange/message`. HTTP and `x-chth-message-status` carry the same application status.

- [ ] Write `samePolicyAtAllBoundaries`. Compare public REST, SDK bus and peer entry with valid and forged identities, wrong scopes, repeated selector headers, bad plans, saturation and mixed results.

```java
assertEquals(List.of(401,403,400,503,200), statuses);
assertEquals(0, forgedAttempts.get());
assertEquals(restReport, busReport);
assertFalse(response.contains(bcc));
```

- [ ] Verify red with `messaging_test api-message MessageApiTest`. Expect missing MessageApi.

- [ ] Wrap trusted realms and TokenChecker inside MessageSecurity. Scope ServiceChains to this API and validate the bearer on the bus too. Require message audience and `message:send`. Authenticate peers separately. Remove forged identities. Use checked subject and correlation in protected audit events only. Disable Camel redelivery and reject replay by the application. Document that broker redelivery or a caller retry can still duplicate side effects.

- [ ] Bind both content types through task 1. Reject duplicate headers and errors before dispatch. Map auth, validation, admission and completed attempts as in the assertions. Allowlist replies. Document examples, plugin installation, budgets, ACLs, IAM credentials and duplicate risk.

- [ ] Verify green with `messaging_test api-message MessageApiTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Authenticate message ingress and preserve send outcomes" -- "$@"`.

### Task 6: Mail transport and SMTP plugin

**Files:** Map row 6. Test `provider/smtpT/SmtpProviderTest.java` and `D/MessageDeploymentTest.java`.

**Interfaces:** Implement `MessageTransport<MailRequest>` and `MessageProviderFactory<MailRequest>` named `mail` and `smtp`. Consume `MailAdapters.send(String,MailRequest,Map<String,String>)` from plan 1.

- [ ] Write `singleEnvelopeForEachSelectedInstance`. Boot an external-package plugin via imports with component scanning disabled for it. Configure primary and secondary, switch from defaults to explicit fan-out. Use SMTP captures, invalid final address and one offline adapter.

```java
assertEquals(1, defaultCaptures.size());
assertEquals(2, fanoutCaptures.size());
verifyNoInteractions(sdkDuringPreparation);
assertEquals(0, invalidPlanCaptures.size());
assertFalse(wire.contains(hiddenRecipient));
```

- [ ] Verify red with `messaging_test deployment-all SmtpProviderTest,MessageDeploymentTest`. Expect missing SMTP factory.

- [ ] Use a root-parent library per plugin and Spring Boot auto-configuration imports. Mail depends on SPI and core. SMTP brings mail transitively. Keep factories local to the plugin. Bind to, cc, bcc, from, replyTo, subject, content, html and attachmentsId. Validate before submission and defer adapter defaults. Implement the adapter-specific mapping with plan 1 MailInput.resolve. Use plugin packages outside the gateway component scan to prove discovery by imports.

- [ ] Prepare one envelope per selected instance. Its execute method alone invokes the configured adapter. Propagate safe outcomes. Include gateway and provider in the bundle with no enabled target by default. Verify no provider dependency in api-message and exercise a scoped IAM token on each ingress. Verify a broker redelivery cannot be mistaken for a second provider selected by the plan.

- [ ] Verify green with `messaging_test deployment-all SmtpProviderTest,MessageDeploymentTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Deliver planned messages through pluggable SMTP instances" -- "$@"`.

## Completion

- [ ] Run `mvn -pl deployment-all -am package`. Expect working default startup and SMTP fan-out, including both JMS modes, standalone and HTTP. Verify independent `api-message` packaging with no vendor classes.
- [ ] Run `mvn -pl api-message -am test` and verify the SPI contracts using fake plugins only. Continue to [HTTP providers](2026-12-17-messaging-3-http.md) and [inbox](2026-12-17-messaging-4-inbox.md).
