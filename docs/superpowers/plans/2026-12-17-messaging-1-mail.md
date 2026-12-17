# 1 · Named SMTP delivery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Send a text or structured message through an independently deployable mail adapter with reusable cached attachments.

**Architecture:** Core owns the immutable mail contract, address resolution and SDK. One Spring builder installs a Camel boundary per configured adapter, then hands validated mail to a Jakarta Mail sender.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JUnit Jupiter, Jakarta Mail with Angus, Artemis and a loopback SMTP capture server.

**Spec:** [Approved messaging design](../specs/2026-12-17-messaging-design.md) at `168c168`. Read both documents. No other messaging plan is required. Follow [bus-http](../../bus-http.md) for address conventions.

## Global Constraints

- Work in the Chthonios server checkout. Preserve unrelated changes. Use disposable homes, synthetic credentials, embedded services and loopback fixtures only.
- Keep canonical JSON across direct, temporary and exclusive JMS replies and authenticated cluster HTTP. Carry correlation explicitly. Use Camel at service boundaries.
- No IAC dependency, arbitrary caller URIs, automatic retries or logging of addresses, recipients, attachment IDs, bodies, credentials or raw exceptions.
- Use `chthonios.adapter.mail.adapters` and `chthonios.adapter.mail.clients`. No declaration means no consumer. SMTP credentials and TLS settings are deployment-owned.
- Plain text by default. Reading or sending never clears the group. Resolve one `attachmentsId` per send.

## Review Focus

1. A JSON-looking text body stays literal and a CRLF sender fails before SMTP (1).
2. A cache entry vanishes between sends. Never send an empty referenced group (2).
3. The same logical HTTP and mail name cannot share a queue or a peer target by accident (3).
4. A partial recipient refusal cannot become whole-message success, and Bcc cannot appear in MIME (4).
5. An untrusted relay request cannot switch the consumer or leak peer credentials (5).

---

## File map and execution

Paths are relative to the server root. Expand braces as file lists. Under each Java root replace `src/main/java` with `src/test/java` for the matching test root (suffix `T`). `D` is `deployment-all/src/test/java/org/chthonios`. `C = core/src/main/java/org/chthonios/core`, `M = bus-mail/src/main/java/org/chthonios/mail`.

1. **Mail wire model** Create `C/model/mail/{MailRequest,MailResult,MailInput}.java` and update `C/bus/Headers.java`. Add Jakarta Mail API to `core/pom.xml` for strict address parsing.
2. **Reusable cached files** Modify `C/sdk/Attachments.java` and `C/bus/AttachmentsProcessor.java` including Javadocs.
3. **Named mail SDK and catalog** Add `bus-mail` to `bus/pom.xml`, create `bus-mail/pom.xml`, `M/Application.java`, `bus-mail/src/main/resources/application.properties`, `M/conf/{MailCatalog,MailProperties}.java`, `C/sdk/{MailAddresses,MailAdapters,MailAdapter}.java`. Update `C/sdk/{ClusterPassphrases,HttpAddresses}.java`.
4. **SMTP submission** Create `M/bus/{MailRoutes,SmtpSender,MailEnvelope}.java`, add the Jakarta Mail implementation to `bus-mail/pom.xml`.
5. **Authenticated relay and bundle** Create `M/api/MailExchangeApi.java`, `docs/bus-mail.md`. Modify `deployment-all/pom.xml`.

Values introduced by this plan beyond the approved design are proposed implementation defaults. Record `git status -sb` and `mvn -version`. Expect Java 25. Begin with `mvn -pl deployment-all -am test` and record existing failures. For each task, write the named JUnit test in the listed test file using local fixtures. Assertions below are the contract. Add required module descriptors with the first test. A missing reactor module, unrelated compilation error or empty Surefire run proves nothing.

Use the following command in the server root. Red means the named behaviour fails or the intended new symbol is absent. Green means BUILD SUCCESS with all named cases present in the owning Surefire reports, zero failures, errors or skips. For each commit set positional parameters to that task’s listed paths with `set --` after expanding the file map. Use `git add -- "$@" && git diff --cached --check -- "$@"` followed by the specified path-limited commit.

```sh
messaging_test() {
  mvn -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

### Task 1: Mail wire model

**Files:** Map row 1. Test `CT/model/mail/MailInputTest.java`.

**Interfaces:** Consume the core Jackson mapper. Produce `MailInput.resolve(JsonNode body, Map<String,String> headers, String defaultFrom): MailRequest` and `MailResult(String status, String reference, String error)`.

- [ ] Write `literalAndOverrides`. Decode a quoted JSON-looking string, then override a structured sender with a header. Supply a CRLF reply address and an unknown field separately.

```java
assertEquals("{\"n\":1}", literal.content());
assertEquals("ops@example.org", resolved.from());
assertThrows(IllegalArgumentException.class, this::injectedReply);
assertThrows(IllegalArgumentException.class, this::unknownField);
```

- [ ] Verify red with `messaging_test core MailInputTest`. Expect missing MailInput.

- [ ] Define `MailRequest(List<String> to, List<String> cc, List<String> bcc, String from, String replyTo, String subject, String content, boolean html, String attachmentsId)`. Snapshot lists and redact diagnostics. Use lowercase `accepted`, `failed`, `unknown` on the wire.

- [ ] Bind `x-chth-message-mail-<field>` over common headers and body, using kebab-case aliases. Accept `x-chth-attachments-id` as the mail alias. Reject conflicting aliases, null fields and unsafe header values. Permit absent sender until adapter defaults resolve. Validate envelope addresses with Jakarta Mail strict parsing and share `MailInput.resolve` with the gateway. Never require SMTP implementation classes in core. Reject empty recipients and header control characters, including CR and LF, before preparation completes.

- [ ] Verify green with `messaging_test core MailInputTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Define canonical mail input and outcomes" -- "$@"`.

### Task 2: Reusable cached files

**Files:** Map row 2. Test `CT/bus/AttachmentsProcessorTest.java`.

**Interfaces:** Keep `Attachments.get(String id): RemoteExchange<Map<String,byte[]>>` and `AttachmentsProcessor.process(Exchange): void`. Output a Camel `AttachmentMessage`.

- [ ] Write `twoReadersAndExpiry`. Stub two files, then one, then a missing group. Exercise null body, corrupt Base64, explicit removal and missing reference separately.

```java
assertEquals(2, first.getAttachments().size());
assertEquals(1, second.getAttachments().size());
verify(cache, never()).clear(anyString());
assertThrows(IllegalArgumentException.class, this::expiredGroup);
assertFalse(logs.contains(secretId));
```

- [ ] Verify red with `messaging_test core AttachmentsProcessorTest`. Expect destructive clear or silent miss.

- [ ] Preserve cache failures, normalize missing bodies to empty, remove automatic clear and redact identifiers in add/get/remove/clear diagnostics. Require a nonempty valid map only when an ID was supplied.

- [ ] Validate safe filenames and all bytes before attaching via `MimeUtils`. Cap groups at 32 files and 10 MiB decoded total, checking encoded lengths before allocation. Pin both limits and their first rejected values. Leave TTL, idle expiry and explicit removal intact.

- [ ] Verify green with `messaging_test core AttachmentsProcessorTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Read attachment groups without consuming them" -- "$@"`.

### Task 3: Named mail SDK and catalog

**Files:** Map row 3. Test `MT/conf/MailCatalogTest.java`, `CT/sdk/MailAdaptersTest.java`.

**Interfaces:** Consume task 1 and `AbstractClient.requestRaw`. Produce `MailAddresses.resolve(String name): Endpoint`, `MailCatalog.ordered(): List<MailProperties>`, `MailAdapters.get(String name): MailAdapter` and `send(String name, String|MailRequest body, Map<String,String> headers): RemoteExchange<MailResult>`. The same two overloads on `MailAdapter` omit name. Endpoint is a MailAddresses nested record with `String name, String service, String uri`.

- [ ] Write `remoteNameAndIsolation`. Resolve corporate without a local server, with both JMS reply modes, direct and HTTP. Configure HTTP and mail with the same name, then deliberately duplicate an override.

```java
assertNotEquals(http.single(), mail.uri());
assertTrue(mail.uri().contains("MAIL.CORPORATE"));
assertThrows(IllegalArgumentException.class, this::duplicateConsumer);
assertEquals(0, empty.ordered().size());
```

- [ ] Verify red with `messaging_test bus-mail MailCatalogTest,MailAdaptersTest`. Expect missing MailAdapters.

- [ ] Use `bus` parent and the scan and executable packaging of `bus-http`. Bind host, port, starttls, username, password, from, service-name, route-id and consumer-uri. Validate all names, IDs and endpoints at startup. Keep server declarations independent from client service-name and sdk-uri.

- [ ] Derive `PRIVILEGED.QUEUE.ADAPTER.MAIL.<NAME>.REQ.V1` and exclusive `REP.V1.<suffix>` as in `HttpAddresses`. Check active consumers and reply destinations across HTTP and mail including overrides. Register exact trusted `/mail/exchange/mail` targets in `ClusterPassphrases`. Serialize once, allowlist correlation and status on return, use finite waits. Use `x-chth-mail-adapter` as the relay selector, and read `x-chth-mail-status` on responses.

- [ ] Verify green with `messaging_test bus-mail MailCatalogTest,MailAdaptersTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Resolve named SMTP adapters across Chthonios transports" -- "$@"`.

### Task 4: SMTP submission

**Files:** Map row 4. Test `MT/bus/{SmtpSenderTest,SmtpCapture}.java`.

**Interfaces:** Consume tasks 1–3. Produce `SmtpSender.send(MailProperties adapter, MailRequest request, AttachmentMessage files): MailResult` and `MailRoutes.configure(): void`.

- [ ] Write `captureEnvelopeAndParts`. Capture real DATA and RCPT commands for two adapters sharing one cached file. Exercise HTML and plain text, STARTTLS refusal, partial RCPT rejection and disconnect after DATA.

```java
assertTrue(rcpt.contains("hidden@example.org"));
assertNull(mime.getHeader("Bcc"));
assertArrayEquals(source, secondAttachment);
assertEquals("unknown", lostReply.status());
assertNotEquals("accepted", partial.status());
assertEquals(0, tlsRefused.dataCount());
```

- [ ] Verify red with `messaging_test bus-mail SmtpSenderTest`. Expect missing SmtpSender.

- [ ] Install one route per catalog entry. Resolve headers and configured sender, require a final sender and recipient, then resolve attachments. Construct a fresh UTF-8 MIME message per call. Send one envelope with distinct To, Cc and Bcc, omit Bcc on the wire.

- [ ] Require TLS negotiation when configured, verify hostnames, cap connect/read/write waits and disable redelivery. Map known refusal to failed and uncertainty to unknown. Scrub credentials, Bcc and raw failures from replies, logs and exchange properties.

- [ ] Verify green with `messaging_test bus-mail SmtpSenderTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Submit a single MIME envelope through each SMTP adapter" -- "$@"`.

### Task 5: Authenticated relay and bundle

**Files:** Map row 5. Test `D/MailDeploymentTest.java`, `MT/api/MailExchangeApiTest.java`.

**Interfaces:** Consume `MailCatalog.ordered()` and `MailAdapters.send`. Produce peer-only `POST /mail/exchange/mail` accepting the task 1 JSON contract.

- [ ] Write `trustedMailRelay`. Use HttpAdaptersDeploymentTest as the topology fixture. Start the default bundle, a separate adapter and two named adapters. Attempt invalid passphrase, repeated selector and arbitrary URI.

```java
assertEquals(0, untrustedSubmissions.get());
assertEquals(1, trustedSubmissions.get());
assertFalse(replyHeaders.containsKey("x-chth-attachments-id"));
assertEquals(correlation, returnedCorrelation);
```

- [ ] Verify red with `messaging_test deployment-all MailDeploymentTest,MailExchangeApiTest`. Expect absent mail relay.

- [ ] Verify the cluster key and a single local name before buffering the body. Reject unknown targets. Restrict message and reply headers, enforce a finite body limit and disable payload logging. Wire the bundle with no default SMTP credentials. Use `x-chth-mail-adapter` as the single logical selector and `x-chth-mail-status` for application status.

- [ ] Exercise direct, both embedded Artemis profiles and cluster HTTP, including exclusive suffix isolation. Document the two example deployments, both SDK styles, cache lifetime, TLS, trust boundaries and failure semantics.

- [ ] Verify green with `messaging_test deployment-all MailDeploymentTest,MailExchangeApiTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Expose and verify protected mail delivery in both topologies" -- "$@"`.

## Completion

- [ ] Run `mvn -pl deployment-all -am package`. Expect green tests, the plain library, `bus-mail/target/bus-mail-*-exec.jar` and a startable default bundle.
- [ ] Verify the captured MIME contains both attachment copies across calls and no Bcc header. Continue to [gateway and SMTP](2026-12-17-messaging-2-gateway.md).
