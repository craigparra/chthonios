# JWT Service (Stage 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make every JWT algorithm real, support `none` on request, stop leaking private keys, and replace the `/signed/*` and `/issuer/*` endpoints with `POST /issue`, `/verify` and `/keys`.

**Architecture:** `KeyService` derives a key of the correct type for each algorithm and exports PEM. `TokenService` signs and verifies with an explicitly named algorithm. `TokenIssuerService` checks the issuer's passphrase, and both `JwtApi` (HTTP) and `JwtRoutes` (bus) call it. IAM keeps using this service with HS256 until stage 2, so IAM first gets a guard against caller-chosen algorithms.

**Tech Stack:** Java 25, Spring Boot 4.2.0, JJWT 0.13.0, Jackson 3 (`tools.jackson`), BouncyCastle `PemWriter`, Camel, JUnit 5, MockMvc.

**Spec:** `docs/superpowers/specs/2026-12-13-iam-realms-oauth-design.md`, sections "What is wrong in today's code", "The JWT service" and "Stages"

## Global Constraints

- Supported names, matched exactly: `none`, `HS256`, `HS384`, `HS512`, `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512`, `ES256`, `ES384`, `ES512`. An unknown name is a 400 (`BadRequestException`). A blank name still means `HS256`.
- Keys stay deterministic: the same passphrase and algorithm always give the same key (`SHA1PRNG`, seeded with the passphrase before first use). HS256 and HS384 keys must not change.
- `none` is never accepted as a credential by IAM or any service.
- No compatibility layer for the old paths or bus operation names.
- Passphrases are never read from the query string. `x-chth-jwt-*` headers still work and still win over the body.
- Do not edit `README.md`: it has uncommitted changes that belong to the user. Stage only the files each task names.
- Work on a branch, not `main`. End commit messages with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Public classes and methods carry Javadoc, as in the surrounding code.

Run one module's tests with:

```bash
mvn -o test -pl api-jwt -am -Dtest=KeyServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

Change `-pl` and `-Dtest` as needed. A pass ends with `BUILD SUCCESS`. Expected stack traces appear in the log of passing runs.

## Review Focus

- A caller asks IAM for `none` or `RS256`: a 400, never an unsigned token or one the policy check then rejects. (Task 1)
- A token signed with a weaker algorithm than the one asked for, using the same key: refused. (Task 2)
- A malformed or truncated token is sent to verify: a 400, not a 500. (Task 2)
- An unsigned token that has expired: refused like a signed one. (Task 3)
- An old client still sends the passphrase in the query string: it is ignored, so a reserved issuer gives a 401. (Task 5)

---

### Task 1: IAM refuses caller-chosen algorithms

Today a caller can pass any algorithm to `/auth/token`. Every RS, PS and ES name happens to produce HS256, so it works by accident. Once the names are real, those tokens would fail the policy check, and `none` would produce an unsigned one. This task lands first.

**Files:**
- Modify: `api-iam/src/main/java/org/chthonios/iam/service/IamService.java` (`issueJWTToken`, about line 440)
- Test: `api-iam/src/test/java/org/chthonios/iam/IamJwtTests.java`

**Interfaces:**
- Produces: `issueJWTToken` always signs with `reservedIssuerAlgorithm`.

- [ ] **Step 1: Write the failing tests**

```java
@ParameterizedTest
@ValueSource(strings = {"none", "RS256", "RSA256"})
public void refusesAnAlgorithmOtherThanTheConfiguredOne(String algorithm) throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                    .param("username", "bob")
                    .param("password", "bobspassword")
                    .header(JWT_ALGORITHM, algorithm)
                    .accept("text/plain"))
            .andExpect(status().isBadRequest())
            .andExpect(header().doesNotExist(IAM_TOKEN))
            .andExpect(content().string("Tokens are signed with HS256. Remove the algorithm or ask for HS256."));
}

@Test
public void acceptsTheConfiguredAlgorithmByName() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                    .param("username", "bob")
                    .param("password", "bobspassword")
                    .header(JWT_ALGORITHM, "HS256")
                    .accept("text/plain"))
            .andExpect(status().isOk());
}
```

- [ ] **Step 2: Run them and see the first fail**

Run: `mvn -o test -pl api-iam -am -Dtest=IamJwtTests -Dsurefire.failIfNoSpecifiedTests=false`
Expected: `refusesAnAlgorithmOtherThanTheConfiguredOne` FAILS with status 200. The other passes.

- [ ] **Step 3: Add the guard**

At the start of `issueJWTToken`, if `jwtAlgorithm` is not empty and not equal to `reservedIssuerAlgorithm`, throw `BadRequestException` with the message in the test, using the configured name. Pass `reservedIssuerAlgorithm` to the JWT SDK in all cases.

- [ ] **Step 4: Run all IAM tests**

Run: `mvn -o test -pl api-iam -am -Dtest='Iam*,PolicyErrTests' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add api-iam/src/main/java/org/chthonios/iam/service/IamService.java api-iam/src/test/java/org/chthonios/iam/IamJwtTests.java
git commit -m "Refuse caller-chosen signing algorithms in IAM"
```

---

### Task 2: Every algorithm uses its own key

**Files:**
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/KeyService.java` (mostly replaced)
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/TokenService.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/TokenIssuerService.java`
- Create: `api-jwt/src/test/java/org/chthonios/jwt/service/KeyServiceTest.java`
- Create: `api-jwt/src/test/java/org/chthonios/jwt/service/TokenServiceTest.java`
- Modify: `api-jwt/src/test/java/org/chthonios/jwt/JwtTests.java`

**Interfaces:**
- Produces, in `KeyService`:
  - `SecureDigestAlgorithm<?, ?> getAlgorithm(String name) throws BadRequestException`
  - `Key getSigningKey(String secret, String algorithm) throws Exception`
  - `Key getVerifyingKey(String secret, String algorithm) throws Exception`
- Produces, in `TokenService`:
  - `String encode(JwtBuilder jwtBuilder, String secret, String algorithm) throws Exception`
  - `Map<String,Object> verifyClaims(String token, String secret, String algorithm) throws Exception`, returning `header`, `payload` and `digest` as now
- `KeyService.getVerifyingKeyAsPem(String secret, String algorithm)` keeps its signature until Task 4.

- [ ] **Step 1: Write the failing tests**

`KeyServiceTest` is a plain unit test using `new KeyService()`:

```java
@ParameterizedTest
@CsvSource({
        "HS256,HmacSHA256", "HS384,HmacSHA384", "HS512,HmacSHA512",
        "RS256,RSA", "RS384,RSA", "RS512,RSA",
        "PS256,RSASSA-PSS", "PS384,RSASSA-PSS", "PS512,RSASSA-PSS",
        "ES256,EC", "ES384,EC", "ES512,EC"})
void derivesTheRightKindOfKeyEveryTime(String algorithm, String keyType) throws Exception {
    var key = keys.getSigningKey("secret", algorithm);
    assertEquals(keyType, key.getAlgorithm());
    assertArrayEquals(key.getEncoded(), keys.getSigningKey("secret", algorithm).getEncoded());
    assertEquals(algorithm.startsWith("HS"), key instanceof SecretKey);
    assertEquals(!algorithm.startsWith("HS"), keys.getVerifyingKey("secret", algorithm) instanceof PublicKey);
}

@ParameterizedTest
@ValueSource(strings = {"RSA256", "rs256", "password", "EdDSA", ""})
void refusesAnUnknownAlgorithm(String algorithm) {
    var error = assertThrows(BadRequestException.class, () -> keys.getSigningKey("secret", algorithm));
    assertTrue(error.getMessage().startsWith("Unknown algorithm '" + algorithm + "'. Use one of: "));
}
```

`TokenServiceTest` is in the same package, so it sets `tokens.keyService = new KeyService()` directly:

```java
@ParameterizedTest
@ValueSource(strings = {"HS256", "HS384", "HS512", "RS256", "RS384", "RS512",
        "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"})
void signsAndVerifiesWithTheNamedAlgorithm(String algorithm) throws Exception {
    var token = tokens.encode(Jwts.builder().subject("reader"), "secret", algorithm);
    var verified = tokens.verifyClaims(token, "secret", algorithm);
    assertEquals(algorithm, ((Map<?, ?>) verified.get("header")).get("alg"));
    assertEquals("reader", ((Map<?, ?>) verified.get("payload")).get("sub"));
}

@Test
void refusesAWeakerAlgorithmOnTheSameKey() throws Exception {
    var key = (SecretKey) new KeyService().getSigningKey("secret", "HS512");
    var token = Jwts.builder().subject("reader").signWith(key, Jwts.SIG.HS256).compact();
    var error = assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", "HS512"));
    assertEquals("The token uses HS256, not HS512.", error.getMessage());
}

@ParameterizedTest
@ValueSource(strings = {"", "nonsense", "a.b.c", "eyJhbGciOiJIUzI1NiJ9", "eyJhbGciOiJIUzI1NiJ9.e30"})
void refusesAMalformedToken(String token) {
    var error = assertThrows(BadRequestException.class, () -> tokens.verifyClaims(token, "secret", "HS256"));
    assertEquals("The token is not a valid JWT.", error.getMessage());
}

@Test
void refusesATokenThatCarriesContentInsteadOfClaims() throws Exception {
    var token = tokens.encode(Jwts.builder().content("hello", "text/plain"), "secret", "HS256");
    var error = assertThrows(BadRequestException.class, () -> tokens.verifyClaims(token, "secret", "HS256"));
    assertEquals("The token has no claims.", error.getMessage());
}
```

In `JwtTests`, change every `"RSA256"` to `"RS256"`. **Leave the expected tokens and digests as they are.** `RSA256` reached the real RS256 key by accident, so matching them proves the key has not changed.

- [ ] **Step 2: Run them and see them fail**

Run: `mvn -o test -pl api-jwt -am -Dtest='KeyServiceTest,TokenServiceTest,JwtTests' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation fails on `encode` and `verifyClaims`.

- [ ] **Step 3: Rewrite the key derivation in `KeyService`**

- `getAlgorithm` checks the name against the 12 signing names in a fixed, ordered list, then returns `Jwts.SIG.get().forKey(name)`. Do not rely on JJWT's own registry to refuse names: it also knows `EdDSA`.
- For a `MacAlgorithm`, both key methods return `.key().random(random).build()`. For `io.jsonwebtoken.security.SignatureAlgorithm` (use the full name, as `io.jsonwebtoken` has an enum with the same one), take the private or public half of `.keyPair().random(random).build()`.
- `random` is a new `SecureRandom.getInstance("SHA1PRNG")` with `setSeed(secret.getBytes(StandardCharsets.UTF_8))`. Say in a comment why it must be `SHA1PRNG`: other algorithms mix the seed with real randomness, so the key would change on every call.
- Delete the encryption algorithms, `password`, and every overload that defaults an algorithm. Keep `getVerifyingKeyAsPem` working for now.

- [ ] **Step 4: Change `TokenService` and its caller**

- `encode` signs with `signWith(key, algorithm)`, never `signWith(key)`, which guesses from the key. The generics need one unchecked cast to `SecureDigestAlgorithm<Key, ?>`.
- `verifyClaims` first decodes the header segment and compares `alg` with the algorithm asked for, then parses with the verifying key and the existing clock skew. Error mapping: an unreadable header, `MalformedJwtException` or JJWT's `DecodingException` becomes "The token is not a valid JWT."; `UnsupportedJwtException` after the header check becomes "The token has no claims.". Signature, expiry and not-before exceptions pass through unchanged, because `AbstractApi` already maps them.
- Delete the other `getSignedToken`, `verifySignedTokenClaims` and `verifySignedTokenContent` overloads, and the unused `TokenIssuerService.getIssuedContent`. Point `TokenIssuerService` at `encode` and `verifyClaims`.

- [ ] **Step 5: Run all the JWT tests**

Run: `mvn -o test -pl api-jwt -am -Dtest='KeyServiceTest,TokenServiceTest,JwtTests' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS, including the unchanged expected tokens in `JwtTests`.

- [ ] **Step 6: Commit**

```bash
git add api-jwt/src
git commit -m "Derive a real key for every JWT algorithm"
```

---

### Task 3: Support `none` when asked for by name

**Files:**
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/KeyService.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/TokenService.java`
- Test: `api-jwt/src/test/java/org/chthonios/jwt/service/TokenServiceTest.java`
- Test: `api-jwt/src/test/java/org/chthonios/jwt/service/KeyServiceTest.java`

**Interfaces:**
- Consumes: `encode` and `verifyClaims` from Task 2.
- Produces: `public static final String KeyService.NONE = "none"`. `encode` and `verifyClaims` accept it. `getSigningKey` and `getVerifyingKey` throw `BadRequestException("The none algorithm has no key.")` for it.

- [ ] **Step 1: Write the failing tests**

```java
@Test
void issuesAndVerifiesAnUnsignedTokenOnRequest() throws Exception {
    var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "none");
    assertTrue(token.endsWith("."));
    var verified = tokens.verifyClaims(token, "secret", "none");
    assertEquals("none", ((Map<?, ?>) verified.get("header")).get("alg"));
    assertEquals("reader", ((Map<?, ?>) verified.get("payload")).get("sub"));
    assertEquals("", verified.get("digest"));
}

@ParameterizedTest
@ValueSource(strings = {"HS256", "RS256", "ES256"})
void refusesAnUnsignedTokenWhenASignatureWasAskedFor(String algorithm) throws Exception {
    var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "none");
    var error = assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", algorithm));
    assertEquals("The token uses none, not " + algorithm + ".", error.getMessage());
}

@Test
void refusesASignedTokenWhenNoneWasAskedFor() throws Exception {
    var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "HS256");
    assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", "none"));
}

@Test
void refusesAnExpiredUnsignedToken() throws Exception {
    var token = tokens.encode(Jwts.builder().subject("reader").expiration(new Date(0)), "secret", "none");
    assertThrows(ExpiredJwtException.class, () -> tokens.verifyClaims(token, "secret", "none"));
}
```

In `KeyServiceTest`, assert that `getSigningKey("secret", "none")` and `getVerifyingKey("secret", "none")` throw `BadRequestException` with the message above, and that the "Use one of" message for an unknown name lists `none` first.

- [ ] **Step 2: Run them and see them fail**

Run: `mvn -o test -pl api-jwt -am -Dtest='KeyServiceTest,TokenServiceTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL with `Unknown algorithm 'none'`.

- [ ] **Step 3: Add the `none` branch**

`encode` compacts without signing. `verifyClaims` keeps the same header check, then uses `Jwts.parser().unsecured()` with the same clock skew and `parseUnsecuredClaims`. Call `unsecured()` only in this branch.

- [ ] **Step 4: Run the tests**

Run: the command from Step 2
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add api-jwt/src
git commit -m "Support unsigned JWTs when asked for by name"
```

---

### Task 4: Export public keys unless the private key is asked for

**Files:**
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/KeyService.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/service/TokenIssuerService.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/api/JwtApi.java`, `api-jwt/src/main/java/org/chthonios/jwt/bus/JwtRoutes.java` (pass `false`)
- Test: `api-jwt/src/test/java/org/chthonios/jwt/service/KeyServiceTest.java`
- Test: `api-jwt/src/test/java/org/chthonios/jwt/JwtTests.java`

**Interfaces:**
- Produces:
  - `String KeyService.exportPem(String secret, String algorithm, boolean includePrivate) throws Exception`, replacing `getVerifyingKeyAsPem`
  - `String TokenIssuerService.getIssuerKeys(String issuer, String secret, String algorithm, boolean includePrivate) throws Exception`

| Algorithm | `includePrivate` false | `includePrivate` true |
|---|---|---|
| RS, PS, ES | `PUBLIC KEY` (X.509) | `PRIVATE KEY` (PKCS#8), newline, `PUBLIC KEY` |
| HS | 400: "HS256 has no public key. Ask for the private key to export its secret." | `SECRET KEY` (raw bytes) |
| `none` | 400: "The none algorithm has no key." | the same |

- [ ] **Step 1: Write the failing tests**

In `KeyServiceTest`:

```java
@ParameterizedTest
@CsvSource({"RS256,RSA", "PS256,RSASSA-PSS", "ES256,EC"})
void exportsOnlyThePublicKeyByDefault(String algorithm, String keyType) throws Exception {
    var pem = keys.exportPem("secret", algorithm, false);
    assertFalse(pem.contains("PRIVATE KEY"));
    var encoded = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
    var exported = KeyFactory.getInstance(keyType).generatePublic(new X509EncodedKeySpec(encoded));
    assertArrayEquals(keys.getVerifyingKey("secret", algorithm).getEncoded(), exported.getEncoded());
}

@Test
void exportsBothKeysWhenThePrivateKeyIsAskedFor() throws Exception {
    var pem = keys.exportPem("secret", "RS256", true);
    assertTrue(pem.contains("-----BEGIN PRIVATE KEY-----"));
    assertTrue(pem.endsWith(keys.exportPem("secret", "RS256", false)));
}

@Test
void exportsASharedSecretOnlyWhenAskedFor() throws Exception {
    var error = assertThrows(BadRequestException.class, () -> keys.exportPem("secret", "HS256", false));
    assertEquals("HS256 has no public key. Ask for the private key to export its secret.", error.getMessage());
    assertTrue(keys.exportPem("secret", "HS256", true).startsWith("-----BEGIN SECRET KEY-----"));
}
```

In `JwtTests`, through an autowired `TokenIssuerService`:

```java
@Test
public void privateKeyExportNeedsAnExplicitPassphrase() throws Exception {
    var error = Assertions.assertThrows(InvalidCredentialException.class,
            () -> tokenIssuerService.getIssuerKeys("unreserved", "", "RS256", true));
    Assertions.assertEquals("Give the issuer's passphrase to export its private key.", error.getMessage());
}
```

A blank passphrase normally falls back to the issuer's name, which anyone can guess.

- [ ] **Step 2: Run them and see them fail**

Run: `mvn -o test -pl api-jwt -am -Dtest='KeyServiceTest,JwtTests' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation fails on `exportPem`.

- [ ] **Step 3: Implement both methods**

Follow the table. Delete `getVerifyingKeyAsPem` and `toPEMString(KeyPair)`. Check the passphrase in `TokenIssuerService` before the issuer is authenticated. `JwtApi` and `JwtRoutes` pass `false` for now. Change `JwtTests.issuerPassphraseRequiredForKeyExport` to send `RS256`.

- [ ] **Step 4: Run the tests**

Run: the command from Step 2
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add api-jwt/src
git commit -m "Keep private keys out of public key exports"
```

---

### Task 5: New endpoints, bus operations and SDK names

HTTP, bus, SDK and callers change together, because none works without the others.

**Files:**
- Create: `api-jwt/src/main/java/org/chthonios/jwt/model/IssueRequest.java`, `VerifyRequest.java`, `KeysRequest.java`, `package-info.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/api/JwtApi.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/bus/JwtRoutes.java`
- Modify: `api-jwt/src/main/java/org/chthonios/jwt/sdk/Jwt.java`
- Modify: `core/src/main/java/org/chthonios/core/bus/Headers.java:153-155`
- Modify: `api-iam/src/main/java/org/chthonios/iam/service/IamService.java` (`issueSignedToken` call)
- Modify: `bus-policy/src/main/java/org/chthonios/policy/bus/PolicyRoutes.java:180`
- Modify: `CHANGELOG.md`
- Test: `api-jwt/src/test/java/org/chthonios/jwt/JwtTests.java`

**Interfaces:**
- Consumes: `TokenIssuerService.issueToken` (both overloads, unchanged), `getIssuedClaims` (unchanged), and `getIssuerKeys(..., boolean includePrivate)` from Task 4.
- Produces, in `org.chthonios.jwt.model`:

```java
public record IssueRequest(String issuer, String passphrase, String algorithm, String content, String contentType,
                           String subject, List<String> audience, String id, Long issuedAt, Long expiration,
                           Long notBefore, Map<String, Object> claims) {}
public record VerifyRequest(String issuer, String passphrase, String algorithm, String token) {}
public record KeysRequest(String issuer, String passphrase, String algorithm, boolean includePrivate) {}
```

- Produces, in `Headers`: `JWT_OPERATION_ISSUE = "issue"`, `JWT_OPERATION_VERIFY = "verify"`, `JWT_OPERATION_KEYS = "keys"` (replacing the three old constants), and `JWT_INCLUDE_PRIVATE = "x-chth-jwt-include-private"`.
- Produces, in the `Jwt` SDK:
  - `issue(...)`: `issueSignedToken` renamed, same 12 `String` parameters
  - `verify(...)`: `getSignedClaims` renamed, same parameters
  - `RemoteExchange<String> keys(String issuer, String passphrase, String algorithm, boolean includePrivate) throws Exception`

- [ ] **Step 1: Write the failing tests**

Move the existing HTTP tests in `JwtTests` to the new paths, sending a JSON body in place of query parameters. Keep their assertions, including the golden HS256 token in `simpleIssueToken` and the header-wins checks. Rename the SDK calls. Then add:

```java
@Test
public void ignoresAPassphraseInTheQueryString() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/issue")
                    .param("passphrase", reservedIssuerSecret1)
                    .contentType("application/json")
                    .content("{\"issuer\":\"" + reservedIssuerName1 + "\"}"))
            .andExpect(status().isUnauthorized());
}

@Test
public void issuesFromHeadersAlone() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/issue").header(JWT_ISSUER, ISSUER).accept("text/plain"))
            .andExpect(status().isOk())
            .andExpect(content().string("eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY"));
}

@Test
public void refusesAnUnknownAlgorithmOverHttpAndBus() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/issue")
                    .contentType("application/json").content("{\"algorithm\":\"RSA256\"}"))
            .andExpect(status().isBadRequest());
    var error = Assertions.assertThrows(RemoteException.class,
            () -> jwt.issue("test", null, "RSA256", null, null, null, null, null, null, null, null, null));
    Assertions.assertEquals(BadRequestException.class.getName(), error.getRemoteExceptionName());
}

@Test
public void refusesAnUnsignedTokenUnlessNoneIsAskedFor() throws Exception {
    String token = jwt.issue("test", null, "none", null, null, "reader", null, null, null, null, null, null).getBody();
    mvc.perform(MockMvcRequestBuilders.post("/verify").contentType("application/json")
                    .content("{\"issuer\":\"test\",\"token\":\"" + token + "\"}"))
            .andExpect(status().isUnauthorized());
    mvc.perform(MockMvcRequestBuilders.post("/verify").contentType("application/json")
                    .content("{\"issuer\":\"test\",\"algorithm\":\"none\",\"token\":\"" + token + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.payload.sub").value("reader"));
}

@Test
public void exportsPublicKeysAsPemOrJson() throws Exception {
    String body = "{\"issuer\":\"" + reservedIssuerName1 + "\",\"passphrase\":\"" + reservedIssuerSecret1
            + "\",\"algorithm\":\"RS256\"}";
    String pem = mvc.perform(MockMvcRequestBuilders.post("/keys").contentType("application/json").content(body)
                    .accept("application/x-pem-file"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/x-pem-file"))
            .andReturn().getResponse().getContentAsString();
    Assertions.assertTrue(pem.startsWith("-----BEGIN PUBLIC KEY-----"));
    Assertions.assertFalse(pem.contains("PRIVATE"));
    Assertions.assertEquals(pem, jwt.keys(reservedIssuerName1, reservedIssuerSecret1, "RS256", false).getBody());
    Assertions.assertTrue(jwt.keys(reservedIssuerName1, reservedIssuerSecret1, "RS256", true).getBody()
            .startsWith("-----BEGIN PRIVATE KEY-----"));
    mvc.perform(MockMvcRequestBuilders.post("/keys").contentType("application/json").content(body)
                    .accept("application/json"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").value(pem));
}

@ParameterizedTest
@ValueSource(strings = {"/signed/token", "/signed/claims", "/issuer/keys", "/issuer/keys.pem"})
public void oldPathsAreGone(String path) throws Exception {
    mvc.perform(MockMvcRequestBuilders.get(path)).andExpect(status().isNotFound());
}
```

- [ ] **Step 2: Run them and see them fail**

Run: `mvn -o test -pl api-jwt -am -Dtest=JwtTests -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation fails on `jwt.issue`.

- [ ] **Step 3: Change the constants, SDK, route and callers**

- `JwtRoutes` dispatches on the three new operations and reads `JWT_INCLUDE_PRIVATE` as a boolean, false when absent. Its default operation is currently `issue-token`, which is not a valid one. Make it `JWT_OPERATION_ISSUE`.
- The SDK sends `JWT_INCLUDE_PRIVATE` as `"true"` or `"false"`.
- Rename the calls in `IamService` and `PolicyRoutes`.

- [ ] **Step 4: Replace the endpoints in `JwtApi`**

- `@PostMapping("/issue")`, `@PostMapping("/verify")` and `@PostMapping("/keys")`, each with `@RequestBody(required = false)` for its record. A missing body means every field is null. Declare no `@RequestParam`.
- Each field has the same `x-chth-jwt-*` header as now, read with `headerOrParameter`, so the header wins. Audience and claims headers stay JSON strings, and time headers stay milliseconds.
- `/issue` and `/verify` produce `application/json` and `text/plain`. `/keys` also produces `application/x-pem-file`: when `Accept` contains it, set that `Content-Type` and return the PEM as it is.
- Rewrite the OpenAPI annotations for the bodies and headers. List the 13 algorithm names, and drop `password`.

- [ ] **Step 5: Update the changelog**

Under `## [Unreleased]`:

- **Changed:** the old and new path table from the spec. Parameters move from the query string to a JSON body. Bus operations are now `issue`, `verify` and `keys`, so IAM, policy and JWT must be deployed together.
- **Changed:** key export returns public keys unless `includePrivate` is set with the issuer's passphrase.
- **Added:** `none`, only when asked for by name. IAM never issues or accepts it.
- **Fixed:** RS, PS, ES and HS512 names used an HS256 key. Tokens issued under those names no longer verify and must be issued again. HS256 and HS384 tokens are unaffected. Unknown names are now a 400. IAM refuses any algorithm other than its configured one.
- **Security:** the exported "public key" contained the private key. Anyone who received an RS, PS or ES export should treat that issuer's passphrase as exposed and change it.

- [ ] **Step 6: Run every affected module**

Run: `mvn -o test -pl api-jwt,api-iam,bus-policy,api-iac,deployment-all -am`
Expected: `BUILD SUCCESS`. Then run `grep -rnE 'issueSignedToken|getSignedClaims|JWT_OPERATION_(GET|ISSUE_SIGNED)|"/signed/|"/issuer/' --include='*.java' api-* bus-* core* deployment-all`, which should match only `oldPathsAreGone`.

- [ ] **Step 7: Commit**

```bash
git add api-jwt/src core/src/main/java/org/chthonios/core/bus/Headers.java api-iam/src/main/java/org/chthonios/iam/service/IamService.java bus-policy/src/main/java/org/chthonios/policy/bus/PolicyRoutes.java CHANGELOG.md
git commit -m "Replace the signed-token endpoints with issue, verify and keys"
```

---

## Not in this plan

ADR-0050 is superseded in stage 2, when IAM stops using this service. The README's token section changes in the stage that replaces `/auth/token`.
