# 3 · HTTP authentication, Slack and Telstra Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Acquire and reuse OAuth2 client credentials inside bus-http and deliver IM and SMS through independent gateway plugins.

**Architecture:** A Spring factory produces an authentication strategy per adapter at startup. BackendHttp invokes it within the bounded backend call. Providers use the existing HTTP SDK and interpret only their own vendor outcomes.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Camel 4.24.0, Jackson 3.1.3, JUnit Jupiter, Apache HttpClient 5 and local TLS fixtures.

**Spec:** [Approved messaging design](../specs/2026-12-17-messaging-design.md) at `168c168`. Read both documents. Tasks 1–3 stand alone on bus-http. Tasks 4–5 require the [gateway SPI](2026-12-17-messaging-2-gateway.md).

## Global Constraints

- Work in the Chthonios server checkout. Preserve unrelated changes. Use disposable homes, synthetic credentials, embedded services and loopback fixtures only.
- Keep canonical JSON across direct, temporary and exclusive JMS replies and authenticated cluster HTTP. Carry correlation explicitly. Use Camel at service boundaries.
- No IAC dependency, arbitrary caller URIs, automatic retries or logging of addresses, recipients, attachment IDs, bodies, credentials or raw exceptions.
- Retain static header and exact-path override semantics. Validate `chthonios.adapter.http.adapters` before starting routes. New OAuth endpoints must use HTTPS.
- Cache one token per configured adapter per process. Never place backend credentials on a Camel exchange. A 401 never replays a backend request.
- Use typed JSON, one SDK call per unit and the existing HTTP message contract. No separate Telstra adapter, token relay or live vendor testing.

## Review Focus

1. Mixed-case Authorization in an override conflicts even when a different path is normally used (1).
2. String expiry, short lifetimes, special characters and failure during simultaneous acquisition cannot poison another instance (2).
3. A late 401 cannot evict a replacement or resubmit the original POST (3).
4. Slack HTTP 200 can mean refusal, and a channel override cannot leak to another workspace (4).
5. Quoted multiline SMS must survive JSON encoding and ambiguous group acceptance must remain unknown (5).

---

## File map and execution

Paths are relative to the server root. Expand braces as file lists. Under each Java root replace `src/main/java` with `src/test/java` for the matching test root (suffix `T`). `D` is `deployment-all/src/test/java/org/chthonios`. `H = bus-http/src/main/java/org/chthonios/http`. For plugin kind K and name N use `K/N = message-K-N/src/main/java/org/chthonios/message/K/N`. Each new library adds `message-K-N/pom.xml`, `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` and a root `pom.xml` module as in plan 2.

1. **Authentication discovery** Change `H/conf/{HttpProperties,AdapterCatalog,AdapterDefinition}.java`. Add `H/auth/{BackendAuthentication,AuthenticationFactory,AuthorizationLease}.java`.
2. **OAuth client credentials** Create `H/auth/{ClientCredentialsFactory,ClientCredentials,TokenEndpoint}.java`.
3. **Bounded authenticated HTTP execution** Change `H/bus/BackendHttp.java`, `docs/bus-http.md`.
4. **IM transport and Slack provider** Create `transport/im/{InstantMessage,ImTransport,ImConfiguration}.java` and `provider/slack/{SlackFactory,SlackProvider,SlackConfiguration}.java` with library descriptors. Update `deployment-all/pom.xml` and `docs/api-message.md`.
5. **SMS transport and Telstra provider** Create `transport/sms/{SmsMessage,SmsTransport,SmsConfiguration}.java`, `provider/telstra/{TelstraFactory,TelstraProvider,TelstraConfiguration}.java` and descriptors. Update `deployment-all/pom.xml`, `docs/api-message.md`.

Values introduced by this plan beyond the approved design are proposed implementation defaults. Record `git status -sb` and `mvn -version`. Expect Java 25. Begin with `mvn -pl deployment-all -am test` and record existing failures. For each task, write the named JUnit test in the listed test file using local fixtures. Assertions below are the contract. Add required module descriptors with the first test. A missing reactor module, unrelated compilation error or empty Surefire run proves nothing.

Use the following command in the server root. Red means the named behaviour fails or the intended new symbol is absent. Green means BUILD SUCCESS with all named cases present in the owning Surefire reports, zero failures, errors or skips. For each commit set positional parameters to that task’s listed paths with `set --` after expanding the file map. Use `git add -- "$@" && git diff --cached --check -- "$@"` followed by the specified path-limited commit.

```sh
messaging_test() {
  mvn -pl "$1" -am -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=$2" test
}
```

### Task 1: Authentication discovery

**Files:** Map row 1. Test `HT/conf/AdapterCatalogTest.java`.

**Interfaces:** Produce `AuthenticationFactory.type(): String`, `create(Map<String,String> settings): BackendAuthentication`, `BackendAuthentication.acquire(long deadlineNanos): AuthorizationLease`, `rejected(AuthorizationLease used): void`. Lease exposes `String authorization()` and redacted diagnostics.

- [ ] Write `bindAuthenticationOnce`. Install two adapters with a fake factory. Exercise identical client names, missing type, duplicate factories, a mixed-case Authorization override and existing static examples.

```java
assertNotSame(first.authentication(), second.authentication());
assertEquals(0, tokenCalls.get());
assertThrows(IllegalArgumentException.class, this::authorizationConflict);
assertFalse(bindError.contains(secret));
```

- [ ] Verify red with `messaging_test bus-http AdapterCatalogTest`. Expect missing authentication accessor.

- [ ] Bind optional `authentication` string settings with required type. Discover factories via ordered Spring beans. Keep the existing two-argument catalog constructor for tests without dynamic authentication. Reject unknown types, duplicate keys, conflicting static and override Authorization headers before routes start.

- [ ] Store the strategy on its AdapterDefinition only. Use a no-op strategy for absent settings. Preserve static header resolution, including overrides that clear headers. Redact all binding failures. Reject a non-HTTPS protected origin in AdapterDefinition when the OAuth strategy is active.

- [ ] Verify green with `messaging_test bus-http AdapterCatalogTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Bind backend authentication strategies per HTTP adapter" -- "$@"`.

### Task 2: OAuth client credentials

**Files:** Map row 2. Test `HT/auth/{ClientCredentialsTest,TokenFixture}.java`.

**Interfaces:** Implement `AuthenticationFactory` type `oauth2-client-credentials`. `TokenEndpoint.fetch(long deadlineNanos): IssuedToken` with nested `IssuedToken(String value,long seconds)`. `ClientCredentials` implements the task 1 strategy with an injectable `LongSupplier` clock.

- [ ] Write `shareAcquisitionAndRespectExpiry`. Use a TLS fixture, fake monotonic ticker and synchronized waiters. Issue 3600 and "10" second lifetimes. Include reserved characters in both auth methods, redirects, malformed tokens, hostile endpoint URLs and a concurrent failed request. Run two adapters sharing a client ID with different scopes.

```java
assertEquals(1, postsForEightWaiters.get());
assertEquals(1, failedWavePosts.get());
assertEquals("a+b&c", decodedClientSecret);
assertEquals(3540, longLifetimeSeconds);
assertEquals(9, shortLifetimeSeconds);
assertEquals(0, redirectedRequests.get());
assertEquals(2, postsForTwoAdaptersWithSameId.get());
assertEquals(0, invalidTokensCached);
```

- [ ] Verify red with `messaging_test bus-http ClientCredentialsTest`. Expect missing ClientCredentialsFactory.

- [ ] Bind token-url, client-id, client-secret, scope and client-authentication. Accept `client-secret-post` or `client-secret-basic`. Validate absolute HTTPS endpoint, nonempty credentials and known fields. Use a separate bounded form POST with the client_credentials grant, UTF-8 form escaping and no cookies, redirects, credential forwarding or retries.

- [ ] Validate Bearer, nonblank access_token and positive integer or digit-string expires_in. Bound response to 64 KiB. Reject overflow and malformed replies. Use issuance time measured from request start and renew at expiry minus min(10%,60s). Enforce a strictly positive remaining lifetime on receipt. Reject an already expired response.

- [ ] Share an in-flight future per adapter including failed completion. Each waiter respects its own deadline. Publish a new immutable lease only while valid. Remove only the identical rejected lease. No caches keyed solely by client ID.

- [ ] Verify green with `messaging_test bus-http ClientCredentialsTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Acquire and renew local OAuth bearer leases" -- "$@"`.

### Task 3: Bounded authenticated HTTP execution

**Files:** Map row 3. Test `HT/bus/BackendAuthenticationTest.java`.

**Interfaces:** Preserve `BackendHttp.execute(AdapterDefinition adapter,HttpRequestContext context): HttpResponseContext` and `HttpAdapters.request(String name,HttpRequestContext context): RemoteExchange<HttpResponseContext>` for single and batch paths.

- [ ] Write `evictWithoutReplay`. Hold an old POST until after renewal. Return 401, then issue a new call. Race a timed-out token request with a batch. Capture route headers, logged messages and the token service separately.

```java
assertEquals(1, originalPostCount.get());
assertEquals(401, late.status());
assertEquals(2, acquisitionsAfterNextCall.get());
assertEquals(0, backendCallsAfterGrantFailure.get());
assertFalse(exchangeDump.contains(bearer));
assertEquals(0, tokenCallsForInvalidInput.get());
assertTrue(elapsed.compareTo(responseBudget.plus(testTolerance)) <= 0);
```

- [ ] Verify red with `messaging_test bus-http BackendAuthenticationTest,BackendHttpTest,AdapterExecutionTest,HttpAdapterRoutesTest`. Expect no Authorization on protected request.

- [ ] Compute one absolute monotonic deadline before beginning the bounded call. After BackendRequest validation, acquire inside Call.exchange and attach Authorization only to the Apache request. Abort work that exceeds the original deadline, including late token completion. Map definite acquisition failure to sanitized `AUTHENTICATION` before any backend effect.

- [ ] Notify the strategy of 401 using the exact lease before body parsing. Preserve HTTP semantics and failure bounds. Verify malformed requests never trigger token acquisition. Document configuration with separate base-url and base-path, deployment rotation, local cache and unchanged static examples.

- [ ] Verify green with `messaging_test bus-http BackendAuthenticationTest,BackendHttpTest,AdapterExecutionTest,HttpAdapterRoutesTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Authenticate bounded backend requests without replay" -- "$@"`.

### Task 4: IM transport and Slack provider

**Files:** Map row 4. Test `provider/slackT/SlackProviderTest.java` and `D/SlackDeliveryTest.java`.

**Interfaces:** Implement `MessageTransport<InstantMessage>` named `im` and `MessageProviderFactory<InstantMessage>` named `slack`. `InstantMessage(List<String> to,String content)`. Use plan 2 SPI and task 3 SDK.

- [ ] Write `perChannelWorkspaceIsolation`. Prepare two channels in one workspace and one in another. Send through local HTTP adapters with different authorization. Simulate ok:true, ok:false and a malformed 200. Include a separate fixture for escaped Unicode and a provider-specific block override.

```java
assertEquals(3, plan.size());
assertEquals(List.of("accepted","failed","unknown"), statuses);
assertFalse(corporateBody.has("thread_ts"));
assertEquals(0, callsDuringPreparation.get());
```

- [ ] Verify red with `messaging_test deployment-all SlackProviderTest,SlackDeliveryTest`. Expect absent im and slack plugins.

- [ ] Register independent modules via imports. Validate channel arrays and text, then bind provider `blocks` as an array and `threadTs` as a string. Freeze one unit per channel. Map to channel, text, blocks, thread_ts via `HttpRequestContext.withJson(JsonNode)` and POST `/chat.postMessage` under configured `/api`.

- [ ] Interpret HTTP and Slack ok jointly, preserving safe ts on success. Return failed on explicit refusal and unknown on lost or malformed success. Verify the bridge still exposes raw HTTP 200 to direct callers. Document the two-workspace example and plugin classpath.

- [ ] Verify green with `messaging_test deployment-all SlackProviderTest,SlackDeliveryTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Send Slack messages per channel through named HTTP adapters" -- "$@"`.

### Task 5: SMS transport and Telstra provider

**Files:** Map row 5. Test `provider/telstraT/TelstraProviderTest.java`, `D/TelstraDeliveryTest.java`, `message-provider-telstra/src/test/resources/telstra/{accepted,rejected,partial}.json`.

**Interfaces:** Implement `MessageTransport<SmsMessage>` named `sms` and `MessageProviderFactory<SmsMessage>` named `telstra`. `SmsMessage(List<String> to,String from,String content)`. Consume task 3 through the core SDK.

- [ ] Write `typedSmsWithCachedBearer`. Derive sanitized outbound fixtures from the Telstra reference linked in the design. Capture two consecutive native group sends. Include quotes, tags, escaped newline, sender override and a partially accepted group.

```java
assertEquals(1, tokenPosts.get());
assertEquals(2, messagePosts.get());
assertEquals(original, body.get("messageContent").asString());
assertEquals("unknown", partial.status());
assertFalse(outboundHeaders.containsKey("client_secret"));
```

- [ ] Verify red with `messaging_test deployment-all TelstraProviderTest,TelstraDeliveryTest`. Expect absent SMS transport.

- [ ] Validate recipients and text independently of Telstra. Bind provider tags and sender default, allow sender override and construct typed to, from, messageContent and tags. Prepare one unit per supported group with deployment-owned version headers. Enforce documented outbound limits before any unit runs.

- [ ] POST `/messages` via the configured adapter under `/messaging/v3`. Interpret acceptance from fixtures and return only safe references. Test explicit refusals, ambiguous success, grant failure and no replay. Document both dependencies and the full config, including TLS and protected secret references.

- [ ] Verify green with `messaging_test deployment-all TelstraProviderTest,TelstraDeliveryTest`. Confirm the named assertions ran.

- [ ] Commit with `git commit -m "Deliver Telstra SMS through generic OAuth HTTP adapters" -- "$@"`.

## Completion

- [ ] Run `mvn -pl bus-http,deployment-all -am package`. Verify all existing HTTP suites, both new providers and independent executable startup. Confirm no vendor models or new credential settings in core HTTP wire types.
- [ ] Rerun the mixed gateway case from plan 2 against the local Slack and SMS fixtures. Verify one invalid selection gives zero backend and token calls. Continue to [inbox and composition](2026-12-17-messaging-4-inbox.md).
