# Cache stash and unstash Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let a caller stash a secret in `api-cache` for a one-time generated key, and redeem that key once.

**Architecture:** `CacheService` gains `stash` and `unstash` over its own `put` and `remove`, using a reserved namespace whose credentials come from configuration. `CacheRoutes`, the `Cache` SDK and `CacheApi` expose them without accepting a namespace or passphrase.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2, Camel, Hazelcast, JUnit Jupiter, MockMvc.

**Spec:** [Cache stash design](../specs/2026-12-19-cache-stash-design.md)

## Global Constraints

- Work in a new worktree `.worktrees/cache-stash`, branch `cache-stash`, from `main`. The main checkout has unrelated uncommitted work: leave it alone. Copy this plan and its spec into the worktree; Task 1 commits them.
- Namespace property `chthonios.service.cache.namespace.reserved.stash`, default `chthonios:stash`. Passphrase property `chthonios.service.cache.namespace.reserved.stash.passphrase`, default `changeit`.
- Keys are 256 bits from `SecureRandom`, unpadded base64url (43 characters).
- Never put a key or a value in a log line or an exception message.
- Run tests with `mvn -o test -pl api-cache -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=<Class>`.
- New public and protected methods carry Javadoc, like their neighbours.

## Review Focus

1. A secret that is itself JSON (`{"a": 1}`, `null`) comes back unchanged, not parsed, reformatted or lost (Tasks 2 and 3).
2. A secret with quotes, backslashes, newlines, double spaces or non-ASCII characters comes back unchanged (Tasks 1, 2 and 3).
3. Two people redeeming the same key at once: exactly one gets the secret (Task 1).
4. A stash left unread for longer than the default idle timeout, but within its TTL, is still there (Task 1).
5. An empty body on `/stash` or `/unstash` is a 400, not a 500 or a stored blank (Task 3).

---

### Task 1: Service operations and the `remove` fix

**Files:**
- Modify: `core/src/main/java/org/chthonios/core/conf/Properties.java` (beside `CACHE_NAMESPACE_RESERVED_JWT`)
- Modify: `api-cache/src/main/java/org/chthonios/cache/conf/ReservedNamespaceConf.java`
- Modify: `api-cache/src/main/java/org/chthonios/cache/service/CacheService.java`
- Modify: `api-cache/src/test/java/org/chthonios/cache/CacheTests.java` (`removeByKey`)
- Create: `api-cache/src/test/java/org/chthonios/cache/CacheStashTests.java`

**Interfaces:**
- Produces: `CacheService.stash(String value, String ttl) throws Exception` returning the key; `CacheService.unstash(String key) throws Exception` returning the value; constants `CACHE_NAMESPACE_RESERVED_STASH` and `CACHE_NAMESPACE_RESERVED_STASH_PASSPHRASE`.

- [ ] **Step 1: Tighten the existing `remove` test.** In `CacheTests.removeByKey`, store `"one  two"` and add `.andExpect(content().string("one  two"))` to the `/remove/ns/key` call.

- [ ] **Step 2: Write `CacheStashTests`.** Use the class annotations of `CacheTests`, plus the property `chthonios.service.cache.default.idle.seconds=1`. Autowire `CacheService service`.

```java
@Test
void aKeyWorksOnce() throws Exception {
    String value = "p\"a\\s  s\nwörd";
    String key = service.stash(value, null);
    assertTrue(key.matches("[A-Za-z0-9_-]{43}"));
    assertNotEquals(key, service.stash(value, null));
    assertEquals(value, service.unstash(key));
    var used = assertThrows(ResourceNotFoundException.class, () -> service.unstash(key));
    var unknown = assertThrows(ResourceNotFoundException.class, () -> service.unstash("unknown"));
    assertEquals(unknown.getMessage(), used.getMessage());
}

@Test
void expiresByTtlAndNotByIdle() throws Exception {
    String brief = service.stash("brief", "1");
    String kept = service.stash("kept", "60");
    Thread.sleep(2500);
    assertThrows(ResourceNotFoundException.class, () -> service.unstash(brief));
    assertEquals("kept", service.unstash(kept));
}

@ParameterizedTest
@ValueSource(strings = {"0", "-1", "soon"})
void refusesATtlThatIsNotPositive(String ttl) {
    assertThrows(BadRequestException.class, () -> service.stash("value", ttl));
}

@Test
void refusesEmptyInput() {
    assertThrows(BadRequestException.class, () -> service.stash("", null));
    assertThrows(BadRequestException.class, () -> service.stash(null, null));
    assertThrows(BadRequestException.class, () -> service.unstash(""));
    assertThrows(BadRequestException.class, () -> service.unstash(null));
}
```

Add `oneWinnerUnderConcurrency`: 16 threads released together by a `CountDownLatch` call `unstash` with the same key. Assert that exactly one returns the value and 15 throw `ResourceNotFoundException`.

- [ ] **Step 3: Run `CacheTests,CacheStashTests`.** Expected: compilation fails because `stash` and `unstash` do not exist.

- [ ] **Step 4: Add the two constants and register the namespace** in `ReservedNamespaceConf.reservedNamespaces()` as for JWT. Include the stash in that method's Javadoc.

- [ ] **Step 5: Fix `remove` by key.** Extract the prefix stripping in `get` into `private static String entryValue(String decrypted)`, returning `null` for `null`, and use it in both. `get` still returns `""` for an absent key; `remove` still returns `null`.

- [ ] **Step 6: Implement `stash` and `unstash`.**
  - `stash` validates the value and TTL itself (`BadRequestException`), falls back to `defaultTtl` when the TTL is empty, and calls `put` with the stash namespace and passphrase, `null` salt and iterations, and idle `"0"`.
  - `unstash` calls `remove` with the same credentials. `null` becomes `ResourceNotFoundException("Stash key is unknown, expired or already used.")`.

- [ ] **Step 7: Run `CacheTests,CacheStashTests,CacheErrorsTests`.** Expected: PASS.

- [ ] **Step 8: Commit** the spec, the plan and these files: `Stash a value in the cache for a one-time key`.

### Task 2: Bus and SDK

**Files:**
- Modify: `core/src/main/java/org/chthonios/core/bus/Headers.java` (beside `CACHE_OPERATION_SIZE`)
- Modify: `api-cache/src/main/java/org/chthonios/cache/bus/CacheRoutes.java`
- Modify: `api-cache/src/main/java/org/chthonios/cache/sdk/Cache.java`
- Modify: `api-cache/src/test/java/org/chthonios/cache/CacheStashTests.java`

**Interfaces:**
- Consumes: `CacheService.stash` and `unstash` from Task 1.
- Produces: `CACHE_OPERATION_STASH = "stash"`, `CACHE_OPERATION_UNSTASH = "unstash"`; on the SDK `RemoteExchange<String> stash(String value)`, `stash(String value, String ttl)` and `unstash(String key)`, all `throws Exception`.

- [ ] **Step 1: Write the failing test.** Autowire `Cache sdk`.

```java
@ParameterizedTest
@ValueSource(strings = {"one  two", "{\"a\": 1}", "null", "p\"a\\s\nwörd"})
void theSdkReturnsTheExactText(String value) throws Exception {
    String key = sdk.stash(value, "60").getBody();
    assertEquals(value, sdk.unstash(key).getBody());
    var used = assertThrows(RemoteException.class, () -> sdk.unstash(key));
    assertEquals(ResourceNotFoundException.class.getName(), used.getRemoteExceptionName());
}
```

- [ ] **Step 2: Run `CacheStashTests`.** Expected: compilation fails because the SDK has no `stash`.

- [ ] **Step 3: Add the constants and the two `CacheRoutes` cases.** `stash` reads the body with `unmarshallBodyToPlainString` and the TTL from `CACHE_TTL`; `unstash` reads the key from `CACHE_KEY`. Reply with `setBody(exchange, result)`, not `marshallBodyFromPlainString`, so the reply is always a JSON string. Add both operations to the Javadoc list and to the unrecognised-operation message.

- [ ] **Step 4: Add the SDK methods**, using `TypeReference<String>` for replies. The one-argument `stash` passes an empty TTL. Neither touches the local Hazelcast instance.

- [ ] **Step 5: Run `CacheStashTests,CacheTests`.** Expected: PASS.

- [ ] **Step 6: Commit:** `Expose stash and unstash on the bus and SDK`.

### Task 3: HTTP and changelog

**Files:**
- Modify: `api-cache/src/main/java/org/chthonios/cache/api/CacheApi.java`
- Modify: `api-cache/src/test/java/org/chthonios/cache/CacheStashTests.java`
- Modify: `CHANGELOG.md`

**Interfaces:**
- Consumes: `CacheService.stash` and `unstash` from Task 1.
- Produces: `POST /stash?ttl=` (value in, key out) and `POST /unstash` (key in, value out). Both consume `text/plain` and produce `text/plain` or `application/json`.

- [ ] **Step 1: Write the failing tests.** Autowire `MockMvc mvc`. Each request sends UTF-8 `text/plain`.
  - `httpReturnsTheExactText`, with the four values from Task 2: `POST /stash?ttl=60` with `Accept: text/plain` gives 200 and a 43-character key. `POST /unstash` with that key and `Accept: text/plain` gives 200 and the exact value, reading the response as UTF-8. Repeating it gives 404.
  - `httpCanReplyWithAJsonString`: the value `{"a": 1}` unstashed with `Accept: application/json` gives the body `"{\"a\": 1}"` (a JSON string).
  - `httpRefusesBadInput`: `/stash?ttl=0`, `/stash` with no body and `/unstash` with no body each give 400.
  - `httpHasNoGet`: `GET /unstash` does not give 200.

- [ ] **Step 2: Run `CacheStashTests`.** Expected: the new tests FAIL because the endpoints do not exist.

- [ ] **Step 3: Add `postStash` and `postUnstash`.** Declare the body `@RequestBody(required = false) String` so the service rejects an empty one. Read the TTL with `headerOrParameter(request, CACHE_TTL, ttl)`. Run the call in `withRequestContext` and format it with `formatResponseContent`. Do not use `unmarshallRequestContent` or `responseValue`: both reinterpret JSON-looking text. Document 200, 400 and 404 in the OpenAPI annotations, following `postPut`.

- [ ] **Step 4: Add the changelog entries** under `[Unreleased]`.
  - Added: `api-cache` can stash a value for a one-time key: `POST /stash`, `POST /unstash`, and `stash`/`unstash` on the bus and the `Cache` SDK. Set `chthonios.service.cache.namespace.reserved.stash.passphrase` in every deployment.
  - Fixed: removing a cache entry by key returns its value without the encoded key in front.

- [ ] **Step 5: Run every `api-cache` test:** `mvn -o test -pl api-cache -am`. Expected: PASS.

- [ ] **Step 6: Commit:** `Add stash and unstash endpoints to the cache API`.
