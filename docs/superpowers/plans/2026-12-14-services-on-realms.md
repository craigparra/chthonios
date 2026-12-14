# Services on Realms Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** IAC checks realm tokens itself, over HTTP and the bus, and the policy gateway, the old `/auth/*` paths and the trusted queue are deleted.

**Architecture:** `core-api` gets one token checker built on Spring's resource server. It checks JWTs locally with keys fetched over the bus and PATs through `introspect`. IAC uses it in a Spring Security chain for HTTP and calls it directly for bus messages. Identity travels without groups. IAC asks IAM for groups only when a RoleBinding names one.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Security 7.2.0 (`-web`, `-config`, `-oauth2-resource-server`, `-oauth2-jose`), Nimbus JOSE, Caffeine 3.2.4, Camel, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-12-13-iam-realms-oauth-design.md`, stage 3.

## Global Constraints

- Work in `.worktrees/iam-core`, branch `iam-services`, which starts at `3361e10`. Never `cd` to the main checkout or use bare `git stash`.
- `core-api` offers checking only. It knows no service's audience, scopes or rules.
- A JWT is accepted only if its signature, algorithm, issuer, expiry **and audience** are right. `none` and HS names are never accepted.
- A service accepts tokens only from the realms it lists. The default list is `default`.
- Anonymous and passphrase callers reach RoleBindings exactly as now.
- No group list in a token, a header, an event or a custom advice call.
- If groups are needed and cannot be fetched, access is refused with a 503. Never treat an outage as "no groups" or "unknown token".
- HTTP and the bus use the same checker and give the same outcome for the same token.
- Basic sign-in is off by default, and on in `standalone` and `in-memory`. When it is off, no Basic challenge is sent.
- Services that are open by design (ADR-0044) stay open. They gain no login and no Spring Security filter chain.
- Passwords, secrets, tokens and the `authorization` value are never logged, and never in a query string, a reply header or an exception message.
- No compatibility layer for the old paths.
- Do not edit `README.md` or the older decision records. Stage only the files a task names. Javadoc on public classes and methods, with `@since 1.0.0` on classes.
- No changelog entry for the unfinished `http` profile. Do clean its properties file.
- Maven: `caffeinate -i mvn -o test -pl <modules> -am`. Run Task 3's first build once without `-o` if a Spring Security module is missing locally.
- Craig's own Chthonios and containers run on this machine. Use free ports and stop only what you start.

## Calls made while planning

These refine the spec. **Check them when reviewing. The first four affect people using Chthonios.**

1. **Until stage 4 there is no sign-in page**, so outside the development profiles a person can get a token only if `password-for-token` is `everyone`. The default, `service-accounts`, would leave people with only the PATs they already have. The upgrade notes say so.
2. **The `compose` and `ide-to-compose` profiles get `password-for-token=everyone`, Basic sign-in and the development client.** The spec names only `standalone` and `in-memory`, but these are local development too. Without this, nobody could sign in there after the upgrade.
3. **IAC does not start without its client ID and secret.** It needs them to check PATs and look up groups. Starting anyway would turn every PAT and every group RoleBinding into a 503. In a rolling upgrade the old instances keep serving.
4. **Old session tokens stop at the upgrade; PATs and Basic sign-in carry on.** While both releases run, a new token fails on an old instance and an old token fails on a new one. That is the cost of having no compatibility layer.
5. **`iac:write` includes reading.** `get` and `list` need `iac:read` or `iac:write`. Every other verb needs `iac:write`. The check applies to every token, also where no RoleBinding covers the resource.
6. **Names from other realms are qualified.** The user `bob` of realm `partners` is `partners:bob` in RoleBindings, and their group `Ops` is `partners:Ops`. Names in `default` stay as they are. Otherwise an administrator of `partners` could create `bob` and receive the real Bob's access. `:` is already refused in usernames. A service refuses to trust a realm called `client` or `system`, as those prefixes are taken.
7. **`system:authenticated` matches users of every realm the service trusts.**
8. **IAC always looks groups up as itself**, with `iam:groups` and a `subject`, never with the caller's token. The caller's token is for IAC's audience and may have expired by the time an event is handled. IAC then applies the PAT's group limit, so `introspect` must report it, as `group_limit`.
9. **IAC keeps groups and PAT checks for 1 minute.** With IAM's 5 minutes, a lost group can take 6 minutes to show. A revoked PAT can work for 1 more minute.
10. **A 10-second token needs a new token request parameter, `token_lifetime`**, in seconds. It can only shorten a token. OAuth has no standard one.
11. **With Basic sign-in off, a request that sends Basic credentials gets a 401**, rather than being treated as anonymous.
12. **The development client `iac` loses `acts-for-users`.** IAC does not need it, and its secret is published.
13. **`Realms`, `Authentication`, `UseOnceToken` and IAM's `Iam` become one client, `org.chthonios.core.sdk.Iam`.** Nothing outside this branch uses `Realms` yet.
14. **IAM keeps checking its own tokens in-process**, with `RealmTokens`, rather than through the shared checker. It already makes the same checks, and the shared one would have IAM call itself for its own keys.

## Review Focus

- IAM is down: a JWT already checkable keeps working for user RoleBindings, and a binding that names only a group gives a 503, not a 403 or access. (Tasks 3, 6)
- A caller sends `x-chth-iam-auth-details` or `x-chth-iam-auth-subject` themselves, over HTTP or on the internal queue, with and without a token: they are ignored. (Tasks 5, 7)
- A binding matches a user directly and another names a group: no lookup is made, so the user is not refused when IAM is down. (Task 6)
- A PAT limited to one group triggers an event handler: the handler gets no access through the owner's other groups. (Task 7)
- A browser that remembers Basic credentials opens a service with the switch off: a 401 without a Basic challenge, not a login prompt that never succeeds. (Task 5)

## What was checked in the code

- Boot's security auto-configuration is in the separate module `spring-boot-security`. `core-api` must depend on the plain `spring-security-*` libraries only. Adding a Boot security starter there would lock the open services (encryption, cache, CLI and so on). `api-iac` takes the starter.
- Old and new PATs both start with `pat-`. `introspect` gives an old one IAC's shipped scopes, `iac:read` and `iac:write`, so it passes the new scope check.
- `IAC_API_PATH` is empty when IAC runs alone, so its chain can match every path. IAM's `/realms/**` chain must come first where both run.
- `AbstractApi.getHeaders` clears `ThreadLocalState` and then signs the caller in. `withRequestContext` clears it afterwards. IAC reads `IAM_AUTH_SUBJECT` and `IAM_AUTH_DETAILS` from it in five places. Keep that contract and change only who fills it.
- `CustomResourceAdviceController` sends `x-chth-iam-auth-roles` to external URIs.
- The CLI `login` command is an empty definition with no behaviour. Stage 4 gives it one.
- IAC's own tests sign in through IAM's old SDK in `AbstractIacServiceTest`, so most IAC tests depend on it.

## File Structure

| Place | Change |
|---|---|
| `core/.../core/sdk/Iam.java` | New. The one client, replacing `Realms` and `Authentication` |
| `core/.../model/auth/AuthenticationDetails.java` | Gains realm, scopes and group limit |
| `core-api/.../core/auth/` | New. `TrustedRealms`, `RealmJwts`, `TokenChecker`, `ServiceToken`, `GroupLookup`, `BasicSignIn`, `CallerContext`, `ServiceChains` |
| `core-api/.../api/AbstractApi.java` | Takes the caller from the security context. Loses `Policy` and `UseOnceToken` |
| `api-iam/.../iam/realm/web/` | New package for `Caller`, `OAuthErrors`, `StrictJson`, moved from `realm.oauth` |
| `api-iam/.../iam/realm/admin/PatAdmin.java` | New. List and revoke other people's PATs |
| `api-iac/.../iac/conf/IacSecurity.java` | New. IAC's audience, scopes, client and chain |
| `api-iac/.../iac/service/ResourceAuthenticator.java` | Scopes first, then RoleBindings, then groups if needed |
| `bus-policy/`, `core-api/.../sdk/{Policy,UseOnceToken}.java`, `api-iam/.../iam/{api,bus,sdk,service,model}` | Deleted in Task 9 |

---

### Task 1: One IAM client, and no package cycle

**Files:**
- Create: `core/src/main/java/org/chthonios/core/sdk/Iam.java`, `core/src/test/java/org/chthonios/core/sdk/IamTest.java` (from `RealmsTest`)
- Delete: `core/src/main/java/org/chthonios/core/sdk/Realms.java` and `RealmsTest`
- Move: `Caller`, `OAuthErrors`, `StrictJson` from `realm/oauth` to `realm/web`, with every user of them
- Modify: `docs/iam-realms.md` (the client's name)

**Interfaces, produced:**

```java
@Component("iamClient")   // api-iam's old Iam bean keeps the name "iam" until Task 9
public class Iam extends AbstractClient {
    public record Reply(int status, JsonNode body) {}          // toString shows the status only
    public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters) throws Exception;
    public static String basic(String id, String secret);      // percent-encodes both, as RFC 6749 asks
    public static String bearer(String token);
}
```

- [ ] **Step 1: Write the failing tests.** Keep every `RealmsTest` case under the new name, and add:

```java
@Test void basicEncodesWhatOAuthSaysToEncode()   // basic("iac", "a:b%+ü") decodes to "iac:a%3Ab%25%2B%C3%BC"
@Test void nothingShowsACredential()             // toString and exceptions of Iam and Reply
```

- [ ] **Step 2: Run them.** `mvn -o test -pl core -Dtest=IamTest`. Expected: FAIL to compile, no `Iam`.
- [ ] **Step 3: Implement**, then move the three IAM classes. `realm.web` must import nothing from `realm.oauth`, `realm.pat`, `realm.admin` or `realm.user`.
- [ ] **Step 4: Run** `mvn -o test -pl core,api-iam,deployment-all -am`. Expected: PASS, with the same number of IAM tests as before.
- [ ] **Step 5: Commit** with the message "Give IAM one client and break its package cycle".

### Task 2: What services need from IAM

**Files:**
- Modify: `realm/oauth/StatelessAuthorizations`, `ClientCredentialsProvider`, `AccessTokenClaims`, `RealmSecurity`; `realm/bus/RealmOperation`; `realm/admin/AdminApi`
- Create: `realm/admin/PatAdmin.java`
- Test: `TokenEndpointTest`, `PatApiTest`, `AdminApiTest`, `ContractTest`

**Interfaces, produced:**

| What | Detail |
|---|---|
| `introspect` of a PAT with a group limit | Adds `"group_limit": ["DG-Developers"]`. An empty limit is `[]`. No limit leaves the field out. Old and new PATs alike |
| `token_lifetime` at the token endpoint | Whole seconds, 1 up to `access-token-ttl`. Anything else, or given twice, is a 400 `invalid_request`. For `client_credentials` only: the exchange grant stays at 10 seconds and refuses it |
| `GET /admin/tokens?user=`, `admin.tokens.list` | That user's unrevoked PATs, old ones included: id, name, audience, scope, groups, expires. Never the token or its digest. `user` is required |
| `DELETE /admin/tokens/{id}`, `admin.tokens.revoke` | 204. 404 for an unknown or revoked one, or one of another realm |

- [ ] **Step 1: Write the failing tests.**

```java
@Test void introspectReportsAGroupLimit()               // limited, empty, unlimited (field absent), old PAT
@Test void aTokenCanBeMadeShorterButNeverLonger()       // 10 gives exp - iat == 10; 0, -1, "x", ttl + 1 are 400
@Test void anAdministratorListsAndRevokesAnotherUsersPats() // any capitals; gone from introspect at once; refused on /auth too
@Test void anAdministratorCannotReachAnotherRealmsPats()    // list is empty, revoke is 404
```

`ContractTest.everyOperationHasACase` and the admin scope test fail by themselves until the two operations are covered.

- [ ] **Step 2: Run them.** Expected: FAIL, the field is missing and the paths are 404.
- [ ] **Step 3: Implement**, following `PatService` and `AdminChanges` (transaction, one INFO line for the revocation, `Cache-Control: no-store`). Replace the SQL in `docs/iam-realms.md` for finding and revoking PATs with the new operations.
- [ ] **Step 4: Run** `mvn -o test -pl api-iam -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Report group limits, shorten tokens and administer PATs".

### Task 3: The shared token checker

**Files:**
- Modify: `core-api/pom.xml` (the four plain `spring-security-*` libraries and Caffeine), `core/.../model/auth/AuthenticationDetails.java`
- Create: `core-api/src/main/java/org/chthonios/core/auth/{TrustedRealms,RealmJwts,TokenChecker}.java`
- Test: `core-api/src/test/java/org/chthonios/core/auth/TokenCheckerTest.java`, `AuthenticationDetailsTest` in `core`

**Interfaces:**
- Consumes: `Iam.call(realm, "jwks" | "introspect", ...)`, `group_limit`.
- Produces:

```java
public record AuthenticationDetails(String realm, String subject, List<String> audience, List<String> scopes,
                                    List<String> groupLimit, List<String> roles, long expires) {
    public String name();              // "bob", or "partners:bob" outside the realm "default"
    public boolean has(String scope);
}
public record TrustedRealms(String baseUrl, List<String> names) {}   // refuses empty, "client", "system", duplicates
public class TokenChecker implements AuthenticationManager {
    public TokenChecker(Iam iam, TrustedRealms realms, String audience, String clientId, String clientSecret);
    public AuthenticationDetails check(String token);   // the same check, for bus messages
}
```

- `check` throws `InvalidCredentialException` for a bad token, `UnauthorisedAccessException` for a token without this audience, and `ServiceUnavailableException` when IAM cannot answer. `authenticate` turns these into Spring's `InvalidBearerTokenException`, `AccessDeniedException` and `AuthenticationServiceException`.
- `roles` is always empty in new details. It stays in the record for one reason: an event written by the previous release has `roles` and no `realm`. Reading one gives realm `default`, scopes `iac:read` and `iac:write`, and the old roles as its group limit. Remove that in the release after this one.
- A JWT's `iss` picks the realm, and must equal `{base-url}/realms/{name}` of a trusted one. The key is chosen by `kid`, and the header's `alg` must equal the key's own `alg`. A key without `alg`, or with an HS one, is ignored. Clock allowance is 5 seconds, as in IAM.
- Keys are kept for 1 minute. An unknown `kid` fetches early, at most once every 5 seconds per realm. If IAM is down, the last keys are used for up to 1 hour.
- A token starting `pat-` goes to `introspect` in each trusted realm in order until one says `active`. Active answers are kept for 1 minute, under a digest of the token and never the token itself. Inactive answers and failures are not kept. If any realm could not answer and none said `active`, the result is "unavailable".

- [ ] **Step 1: Write the failing tests**, with a stub `Iam` that returns real JWKS made by Nimbus in the test.

```java
@Test void acceptsATokenOfATrustedRealm()
@ParameterizedTest void refuses(String why, String token)
// wrong signature, expired, not yet valid, no expiry, alg none, HS256 signed with the public key, RS256 against a PS256 key,
// issuer of an untrusted realm, issuer with another host, unknown kid, no kid, not a JWT, blank
@Test void aTokenForAnotherAudienceIsUnauthorisedNotInvalid()
@Test void anOutageIsUnavailableAndNeverInvalid()             // jwks with nothing cached; introspect
@Test void checksJwtsWhileIamIsDownOnceItHasTheKeys()
@Test void aRotatedKeyIsFoundAndMadeUpKidsDoNotFloodIam()     // 1,000 made-up kids in 5 s: at most 2 calls
@Test void aPatIsCheckedOnceAMinuteAndKeepsItsGroupLimit()    // null, [] and ["DG-Developers"] stay different
@Test void aPatIsTriedInEachTrustedRealm()
@Test void namesOutsideDefaultAreQualified()
@Test void readsDetailsWrittenByThePreviousRelease()
```

- [ ] **Step 2: Run them.** Expected: FAIL to compile.
- [ ] **Step 3: Implement** on `NimbusJwtDecoder` with our own `JWKSource`. Do not parse or verify a JWT by hand, except to read `iss` in order to choose the decoder.
- [ ] **Step 4: Prove the open services stay open:** run `mvn -o test -pl api-encryption,api-cache,api-cli,api-datastore -am`. Expected: PASS, and no `springSecurityFilterChain` bean in `api-encryption`. Add that assertion to an existing context test there.
- [ ] **Step 5: Commit** with the message "Check realm tokens in one shared place".

### Task 4: The service's own token and group lookup

**Files:**
- Create: `core-api/src/main/java/org/chthonios/core/auth/{ServiceToken,GroupLookup}.java`
- Test: `core-api/src/test/java/org/chthonios/core/auth/GroupLookupTest.java`

**Interfaces, produced:**

```java
public class ServiceToken {   // client_credentials for IAM's audience and iam:groups
    public String get(String realm);                 // kept until a minute before it expires
}
public class GroupLookup {
    public Set<String> groups(AuthenticationDetails caller);   // qualified names, cut to the group limit
}
```

- Full groups are kept for 1 minute per realm and user, at most 10,000 users. The limit is applied after the cache, so a limited and an unlimited token cannot get each other's answer.
- Capitals are ignored when comparing with the limit. The directory's spelling is returned.
- A 404 (the user has gone) is an empty set. A 401 drops the service token and tries once more. Anything else is `ServiceUnavailableException`, logged once a minute with the realm and status.
- A registered client's caller (`client:...`) has no groups and causes no call.
- Concurrent callers for one user share one lookup, as `GroupService` does in IAM.

- [ ] **Step 1: Write the failing tests.**

```java
@Test void cutsToTheLimitAfterTheCache()         // limited first and then unlimited, and the reverse
@Test void anOutageIsUnavailableNotNoGroups()
@Test void aUserWhoHasGoneHasNoGroups()
@Test void renewsTheServiceTokenOnceAfterA401()
@Test void twentyCallersMakeOneLookup()          // own threads and bounded waits; also with ActiveProcessorCount=2
@Test void groupsOutsideDefaultAreQualified()
```

- [ ] **Step 2: Run them.** Expected: FAIL to compile.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `mvn -o test -pl core-api -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Look up a caller's groups as the service".

### Task 5: The HTTP side: filter chain and Basic sign-in

**Files:**
- Create: `core-api/src/main/java/org/chthonios/core/auth/{ServiceChains,BasicSignIn,CallerContext}.java`
- Modify: `core-api/.../api/AbstractApi.java`
- Test: `core-api/src/test/java/org/chthonios/core/auth/ServiceChainsTest.java`, `AbstractApiHeadersTest`

**Interfaces, produced:**

```java
public final class ServiceChains {
    public static SecurityFilterChain build(HttpSecurity http, String path, TokenChecker tokens,
                                            BasicSignIn basicOrNull) throws Exception;
}
public class BasicSignIn implements AuthenticationProvider {       // used by httpBasic
    public BasicSignIn(Iam iam, TokenChecker tokens, String realm, String audience);
    public String token(String authorizationHeader);               // for the CLI, Task 8
}
public final class CallerContext {
    public static void apply(ObjectMapper mapper);   // security context -> ThreadLocalState
    public static void clear();
}
// AbstractApi: protected boolean offersBasic() { return false; }
```

- The chain is stateless and permits every request, because RoleBindings decide. It has no CSRF, login page or saved request.
- A bearer token comes from `x-chth-iam-token`, then from the `Authorization` header, as now. Never from the query or a form.
- `BasicSignIn` passes the header on unchanged to `token` with `grant_type=client_credentials`, `resource={audience}` and `token_lifetime=10`, then checks the result with `TokenChecker`. The token never leaves the service.
- Failures: a bad credential is a 401, a wrong audience a 403, and an outage a 503, all in `AbstractApi`'s existing error body with a correlation ID.
- Challenges: a 401 carries `Bearer`, and `Basic realm="..."` only when the service offers it. A 403 carries no Basic challenge, because a signed-in browser would prompt again.
- `getHeaders` keeps its signatures. Caller-supplied `x-chth-iam-auth-*` headers are dropped before anything else.

- [ ] **Step 1: Write the failing tests** against a small test controller on a real server.

```java
@Test void anonymousRequestsPassThrough()
@Test void aBearerTokenSetsTheCaller()               // both headers; x-chth-iam-token wins
@Test void aBadTokenIsA401EvenOnAnOpenResource()
@Test void identityHeadersFromTheCallerAreIgnored()  // with and without a token
@Test void basicWorksWhenSwitchedOn()                // correct, wrong, '%', '+', ':' and 'ü' in the password
@Test void basicIsRefusedWithoutAChallengeWhenSwitchedOff()
@Test void anOutageIsA503OnBearerAndBasic()
@Test void nothingIsLeftOnTheThread()                // two requests on one thread, the first one failing
@Test void noCredentialIsLogged()                    // org.chthonios at TRACE
```

- [ ] **Step 2: Run them.** Expected: FAIL to compile.
- [ ] **Step 3: Implement** with `oauth2ResourceServer(o -> o.authenticationManagerResolver(...))` and `httpBasic`. Leave `Policy` and `UseOnceToken` in place for IAC, IAM and the CLI until Tasks 6, 8 and 9: use them only when no `SecurityContext` authentication exists and the subclass still asks for them.
- [ ] **Step 4: Run** `mvn -o test -pl core-api,api-iam,api-iac,api-cli -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Sign callers in with Spring Security for any service".

### Task 6: IAC over HTTP

**Files:**
- Modify: `api-iac/pom.xml` (`spring-boot-starter-security`), `core/.../conf/Properties.java`, `api-iac/.../service/ResourceAuthenticator.java`, `api-iac/.../api/AbstractResourceApi.java`, `application-standalone.properties`, `application-in-memory.properties` in `core` and `api-iac`'s tests, `compose-platform.properties`
- Create: `api-iac/src/main/java/org/chthonios/iac/conf/IacSecurity.java`
- Test: `ResourceAuthenticatorTest`, `RbacTests`, `AbstractIacServiceTest`, `iac/api/IacTokenTest`

**Interfaces, produced:** the settings

| Property | Default |
|---|---|
| `chthonios.service.iac.realms` | `default` |
| `chthonios.service.iac.client.id`, `.client.secret` | None. IAC does not start without them, and the message names the property |
| `chthonios.service.iac.basic-auth` | `false` |

The rules, in order, in `ResourceAuthenticator`:
1. A caller with a token must have the scope for the verb (call 5). If not: `UnauthorisedAccessException`, naming the missing scope.
2. Go through the RoleBindings as today, for cryptographs, users, `system:authenticated` and `system:unauthenticated`. Use `AuthenticationDetails.name()` for users. Collect the names of groups in matching rules, without a lookup.
3. Only if nothing matched and groups were collected, call `GroupLookup` once and compare, ignoring capitals.
4. Otherwise refuse as today.

- [ ] **Step 1: Write the failing tests.**

```java
// ResourceAuthenticatorTest
@Test void readNeedsAReadOrWriteScope()             // get, list; also on a resource no binding covers
@Test void everyOtherVerbNeedsTheWriteScope()       // create, update, delete, patch and a custom verb
@Test void groupsAreLookedUpOnlyWhenABindingNeedsThem() // 0 calls for a user, system:authenticated or cryptograph match; 1 for a group
@Test void anOutageRefusesAGroupBindingButNotAUserBinding()
@Test void aUserOfAnotherRealmIsNotTheUserOfThatNameHere()
@Test void anonymousAndPassphraseCallersAreAsBefore()
// IacTokenTest, HTTP
@Test void aTokenForIamIsRefused()                  // 403
@Test void aPatWithOneGroupGetsNoOtherGroupsAccess()
@Test void aUserWithFiveThousandGroupsMatchesABinding() // the last group by name; one lookup for a request creating 100 resources
@Test void aMissingClientSecretStopsStartUp()
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.** Order the chains: IAM's `/realms/**`, then IAC's, then IAM's old one. In `AbstractIacServiceTest`, get realm tokens for HTTP and keep the old ones for the bus until Task 7.
- [ ] **Step 4: Run** `mvn -o test -pl api-iac,deployment-all -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Let IAC check its own tokens over HTTP".

### Task 7: IAC over the bus, events and custom advice

**Files:**
- Modify: `api-iac/.../bus/ResourceRoutes.java`, `core/.../bus/AuthenticationDetailsProcessor.java`, `api-iac/.../service/controller/CustomResourceAdviceController.java`, `api-iac/.../service/ResourceService.java` (`withContext`), `api-iac/.../model/core/ResourceEventContext.java`, `core/.../bus/Headers.java` (remove `IAM_AUTH_ROLES`)
- Test: `iac/bus/IacBusTokenTest`, `iac/bus/watcher/EventIdentityTest`, and the advice tests

- The internal queue removes any `IAM_AUTH_*` header first. With `IAM_TOKEN` it calls `TokenChecker.check` and sets them itself. Then it removes `IAM_TOKEN`. It no longer uses the policy queue.
- The privileged queue and the event topic trust those headers, as today. They carry realm, subject, audience, scopes and group limit.
- Event handlers do not check `expires`: they act for a request that was valid when it was made.
- Custom advice still sends the subject and details, but no roles header, and `roles` is empty in the details.

- [ ] **Step 1: Write the failing tests.**

```java
@ParameterizedTest void httpAndBusAgree(Case c)
// valid, expired, wrong audience, another realm, PAT, limited PAT, no token, passphrase, read scope only, IAM down
@Test void identityHeadersOnTheInternalQueueAreIgnored()     // with and without a token
@Test void anEventHandlerKeepsThePatsGroupLimit()
@Test void anEventHandlerWorksAfterTheTokenHasExpired()
@Test void anEventOfThePreviousReleaseIsHandled()
@Test void noGroupListLeavesIac()                            // events and advice of a user with 5,000 groups: no group name in any header or body
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement**, and drop the old tokens from `AbstractIacServiceTest`.
- [ ] **Step 4: Run** `mvn -o test -pl api-iac,deployment-all -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Let IAC check its own tokens on the bus".

### Task 8: The CLI's HTTP endpoint

**Files:**
- Modify: `api-cli/.../api/CliController.java`, the properties files of Task 6
- Test: `api-cli/src/test/java/org/chthonios/cli/api/CliSignInTest.java`

- A token sent to the CLI is passed to IAC unchecked, as now: IAC checks it.
- New switch `chthonios.service.cli.basic-auth`, `false` by default and on in the same profiles as IAC's. When on, `BasicSignIn.token` swaps the credentials for a 10-second token for **IAC's** audience. When off, Basic credentials get a 401 without a Basic challenge.

- [ ] **Step 1: Write the failing tests.**

```java
@Test void basicReachesIacAsThatUser()               // `ctl get` with curl-style credentials, in-memory profile
@Test void aBearerTokenIsPassedOn()
@Test void basicIsRefusedWhenSwitchedOff()
@Test void commandsThatNeedNoLoginStillWorkWithout() // digest, encrypt
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `mvn -o test -pl api-cli,deployment-all -am`. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Sign CLI callers in through the realm".

### Task 9: Delete the policy gateway and the old IAM

**Files:**
- Delete: the `bus-policy` module; `core-api/.../sdk/{Policy,UseOnceToken}.java`; `core/.../sdk/Authentication.java`; in `api-iam`: `api/IamApi`, `api/IamSecureMessageApi`, `bus/`, `sdk/`, `service/`, `model/`, `conf/{DelegatingAuthenticationManager,IamReferenceData,LdapRepositories}` and the old chain in `conf/WebSecurity`; their tests, after moving any case realms do not cover yet; `StandalonePolicyRoutingTest`
- Modify: the poms that name `bus-policy`; `core/.../conf/Properties.java`, `Headers.java`, `ClusterPassphrases.java`; every properties file and `.docker/configs/activemq/broker.xml` entry for the policy, IAM request, secure and trusted queues

- Before deleting, check each class for remaining users. Keep what realms use: the data source, Flyway setup and LDAP context source.
- **Do not touch the database.** The `tokens` tables and old PATs stay, and old PATs keep working through `introspect`.
- `api-iam` keeps `api-jwt` only if something still uses it. `api-jwt` itself is unchanged.
- Health and version endpoints that mention the policy service are removed with it.

- [ ] **Step 1: Write the failing test**, `deployment-all/.../OldPathsAreGoneTest`:

```java
@ParameterizedTest void isNotFound(String path)      // every old /iam/auth/* path and the policy message endpoints: 404
@Test void noRouteListensOnAnOldQueue()              // policy, IAM request, secure, trusted
@Test void noPropertyNamesTheGateway()               // no chthonios.gateway.policy or chthonios.service.policy key in any packaged properties file
@Test void anOldPatStillWorksAtIac()                 // row inserted as the previous release stored it
```

- [ ] **Step 2: Run it.** Expected: FAIL, the paths answer. `anOldPatStillWorksAtIac` should already pass.
- [ ] **Step 3: Delete**, in the order IAC/CLI leftovers, `bus-policy`, old IAM, properties.
- [ ] **Step 4: Run the whole project:** `caffeinate -i mvn -o test`. Expected: BUILD SUCCESS. List in the report every deleted test and where its case is covered now.
- [ ] **Step 5: Commit** with the message "Delete the policy gateway and the old IAM paths".

### Task 10: Documents and a live check

**Files:**
- Create: `docs/service-authentication.md`, `docs/decisions/0065-check-tokens-in-each-service.md`
- Modify: `docs/iam-realms.md`, `docs/directory-client-credentials.md`, `CHANGELOG.md`

- [ ] **Step 1: Write the documents.**
  - `service-authentication.md`: how a service checks tokens, with a working example for adding it to a new service; IAC's settings and scopes; names from other realms; Basic sign-in and why it is off; what happens when IAM is down; how long changes take, including that IAC accepts a deleted signing key for up to 1 more minute, or up to 1 hour while IAM is down.
  - ADR 0065: supersedes 0052. The old record is not committed here, so list its status change in the final message.
  - `iam-realms.md`: PATs now work with IAC. Remove the notes about `/auth` and "not yet". Change the acting example, because `iac` can no longer act for users.
  - Changelog, **Removed**: the policy gateway, `/auth/*`, UUID session tokens, the trusted queue, `x-chth-iam-auth-roles`. **Changed**: scopes in IAC; Basic sign-in is a switch; nested directory groups now count in RoleBindings, so some users may gain access.
  - **Upgrade notes**, in the order to do them: do not upgrade where Entra tokens are used until stage 4; register IAC's client and set its secret; set `password-for-token=everyone` if people need tokens before stage 4; check that anyone with their own grants has `iac:read` or `iac:write`; switch Basic on if it is used; change anything that reads roles from advice calls or events; review RoleBindings that name parent groups; upgrade IAC instances together, because an old instance refuses group-based access for events written by a new one; people sign in again.
- [ ] **Step 2: Try it for real** with `deployment-all` on free ports, beside Craig's: the `curl` examples of each page; a browser-style Basic request to IAC; a RoleBinding for a group, then for a nested group; a PAT limited to one group; IAM's database stopped. Also start the `compose` profile's settings against throwaway containers, and send the same requests over a throwaway Artemis.
- [ ] **Step 3: Measure** 1,000 IAC `get` requests with a JWT, a PAT and Basic, against the same on `main` before this branch. Report the figures. Basic costs one password check and one directory sign-in per request; say so in the guide.
- [ ] **Step 4: Run everything:** `caffeinate -i mvn -o test`. Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** with the message "Document how services check tokens".

---

## Not in this plan

- **Stage 4:** sign-in and consent pages, the CLI's browser sign-in, refresh tokens, external providers, `groups-from` and `POST /userinfo`.
- **Upload limits for the whole server.** Anyone can still make it write up to 1,000 MB to disk at paths outside the realms, because of `spring.servlet.multipart.max-file-size`. This is older than this work and deserves its own small change.
- Putting the user and message gateways on the shared checker. They can adopt it later.
- Removing the reading of previous-release events. That is for the release after this one.
