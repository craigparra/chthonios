# Stage 4 Interactive IAM Login Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Open a protected IAC link or run `chth login` against a chosen application, sign in through its trusted realm, and retain the intended permissions across replicas.

**Architecture:** IAM owns browser state, OIDC federation, approvals and rotating credentials in SQL. IAC resolves opaque application handles through authenticated Camel operations and decides resource access locally. The existing Bash launcher obtains a device grant per named context.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Security 7.2.0, Thymeleaf, Camel, Artemis, Flyway, H2, PostgreSQL, JUnit Jupiter, Bash, Python 3 and curl.

**Spec:** [Approved Stage 4 design](../specs/2026-12-14-iam-interactive-login-design.md) at `ecefb39`. Read it with [the original contract](../specs/2026-12-13-iam-realms-oauth-design.md). [Stage 5](../specs/2026-12-14-iam-service-delegation-design.md) is separate.

## Global Constraints

- At execution create a fresh worktree from main containing this plan. Leave `.worktrees/iam-core` on `iam-services`, the main index, README, legacy documents and running services alone. Use random ports, temporary homes, disposable databases and isolated broker destinations.
- Keep issuer and callback configuration authoritative. HTTPS with Secure, HttpOnly, SameSite=Lax cookies. HTTP exceptions only for explicitly configured local development origins.
- Keep service verification local for JWTs, introspection for PATs, `iam:groups` for memberships and existing realm-qualified names. Never place groups in JWTs or identity headers.
- Redact credentials, callback parameters, provider claims and passphrases from errors, logs, tracing and audit. Preserve thread-local cleanup and transport parity. No interactive pages over the bus.
- One distinct IAC audience at most per credential. IAM's own audience can coexist. An application handle never leaves its application/IAM boundary.
- Normal lifetime 30 minutes idle and 12 hours absolute. Optional remember me 3 days idle and 7 days absolute. No Stage 5 grants or username exchange for interactive clients.
- Keep `in-memory`, `standalone`, `compose` and `ide-to-compose` working from blank with **DO NOT USE IN PRODUCTION**. Preserve the Stage 3 migration and append paired migrations.
- Public Java APIs follow existing Javadoc conventions. Keep Boot security starters out of shared modules. No new sign-up, password reset, admin console or gateway.
- Ship only after the final checks. Never release Stage 3 by itself to an environment requiring Entra.

## Review Focus

- A legacy bearer has both application audiences and a flat write scope. Every consumer refuses it even with a cached result (Tasks 2–3).
- Two tabs finish in reverse order through different IAM replicas. Each returns to the right local path exactly once (Tasks 5, 9 and 11).
- A browser sends a stale cookie and explicit invalid credentials to a mixed Cryptograph rule. It gets the explicit error without login or credential fallback (Tasks 10–11).
- LDAP and Entra sessions for one linked user have different groups. Even after cache hits, replayed events or PAT renewal they cannot borrow memberships (Tasks 12–15).
- Two CLI processes refresh concurrently while an endpoint is overridden. Tokens stay bound to the original target and a legitimate race cannot revoke the family (Tasks 8, 17–18).

---

## File map and execution conventions

Paths below use these exact prefixes. Java entries omit `.java`. A leading `+` creates a file. Exclude read-only inputs from commits. Test paths use the same prefix with `src/main` replaced by `src/test`. Brace lists expand to individual paths.

| Prefix | Root | Responsibility |
| --- | --- | --- |
| R | `api-iam/src/main/java/org/chthonios/iam/realm/` | Policy, grants, protocols, provider adapters |
| M | `api-iam/src/main/resources/` | Paired SQL migrations, pages and packaged assets |
| I | `api-iac/src/main/java/org/chthonios/iac/` | IAC browser boundary and rule evaluation |
| A | `core-api/src/main/java/org/chthonios/core/` | Shared credential verification and HTTP support |
| C | `core/src/main/java/org/chthonios/core/` | Identity model, SDK, message contracts and configuration |
| D | `deployment-all/src/main/java/org/chthonios/` | Full application tests under the corresponding test root |

Tasks 1–3 establish isolation. Tasks 4–11 deliver a local browser round trip. Tasks 12–15 add federation. Tasks 16–18 deliver device login. Tasks 19–20 verify deployment boundaries and release behaviour. Execute in order. Each task leaves a passing focused suite. The test snippets specify exact cases and assertions. Define named fixture helpers in that task's test with the inputs stated there. Use existing `OAuthCalls`, `IamTestDatabase`, `IacTokenTest` and `StandaloneRealmsTest` patterns.

Run this function from the execution worktree in Bash or zsh. Omit `-o` for the first dependency resolution if necessary. For each red run require a missing new symbol or the named behavioural assertion to fail. For green require the named tests to run, zero failures/errors and `BUILD SUCCESS`. Verify the test count in the owning module because upstream modules may match nothing.

```sh
stage4_test() {
  mvn -o -pl "$1" -am -Dtest="$2" -Dsurefire.failIfNoSpecifiedTests=false test
}
```

For each commit, expand the task paths, stage only its listed changes with `git add --` followed by the expanded paths, inspect `git diff --cached --stat` and run `git diff --cached --check`. Use the commit command in the task in the isolated worktree. Never stage build output.

## Planning choices to review

- Use a dedicated IAM browser chain at order 0, ahead of the existing order 1 realm API chain and order 2 IAC chain. Serve pages and assets under the configured realm root. Keep login independent of Basic and password-for-token.
- Use 5-minute login attempts, 60-second authorization codes, 10-minute device grants with a 5-second initial poll interval and at most 10 seconds for an internal browser request JWT. Use injected clocks throughout.
- Use configuration for public registrations and provider metadata. Keep existing DB-managed machine clients confidential. No DB administration UI. Require explicit mappings for named deployments and use one CLI endpoint and SDK producer per target.
- Retain the Bash entry point and isolate platform keyring access and JSON handling in a Python 3 helper using the standard library and native credential APIs or helpers. Make the dependency and headless opt-in clear before starting login.

### Task 1: Register logical applications

**Files:** `R/{RealmProperties,RealmFactory,RealmsConfiguration}`, `+R/access/ApplicationCatalog`, `C/conf/Properties`

**Tests:** `+R/access/ApplicationCatalogTest`

**Interfaces:** Bind `chthonios.service.iam.applications.<id>` to `Application(id, publicRoot, audience, machineClient, realms)` with URI roots and string IDs. Expose `ApplicationCatalog.require(String realm, String id): Application`, `iacAudiences(): Set<String>` and `Application.callback(): URI` and `Application.browserClient(): String`.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void replicasShareOneRegistration() {
  assertEquals("iac-browser-compute", catalog.require("default","compute").browserClient());
  assertEquals("https://compute.example.org/iac/login/callback", compute.callback().toString());
  assertEquals(1, sharedAudienceCatalog.iacAudiences().size());
}
```

- [ ] Run `stage4_test api-iam ApplicationCatalogTest` and confirm the new case fails for the expected reason.
- [ ] Build immutable mappings from trusted configuration.
- [ ] Use `chthonios.base-url` plus service paths and explicit overrides.
- [ ] Preserve `iac-browser` for the implicit single app and `chth-cli` for every enabled realm.
- [ ] Test redirects with query, fragment or userinfo, unsafe HTTP, unknown realms, client/callback collisions, disabled clients and identical audiences with distinct callbacks. Never infer origins from request headers.
- [ ] Bind `chthonios.service.iac.application-id` on IAC, default `iac`. Fail on blank machine mappings in enabled named applications.
- [ ] Keep the implicit installation usable when IAC is absent.
- [ ] Rerun `stage4_test api-iam ApplicationCatalogTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Register realm applications and exact browser callbacks"`.

### Task 2: Prevent scope aggregation at issuance

**Files:** `R/access/{AccessService,Grant}`, `R/{RealmFactory,RealmsConfiguration,ShippedGrants}`, `R/admin/{GrantAdmin,ClientAdmin}`, `R/pat/PatService`, `+R/access/TargetPolicy`

**Tests:** `R/access/AccessServiceTest`, `R/oauth/{ActForUserTest,TokenEndpointTest}`, `R/pat/PatApiTest`

**Interfaces:** Consume `ApplicationCatalog.iacAudiences()`. Add `TargetPolicy.select(Map<String,Set<String>> granted, Set<String> resources, Set<String> scopes): Access` before flattening. Keep `AccessService.forUser`, `forUserThrough`, `forClient` and `stillGranted` as entry points.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void distinctIacAudiencesNeedSelection() {
  assertInvalid("invalid_target", () -> issue(both, Set.of()));
  assertInvalid("invalid_target", () -> issue(both, Set.of(context, compute)));
  assertEquals(Set.of("iac:read"), issue(both, Set.of(compute)).scopes());
}
```

- [ ] Run `stage4_test api-iam AccessServiceTest,ActForUserTest,TokenEndpointTest,PatApiTest` and confirm the new case fails for the expected reason.
- [ ] Give Context write and Compute read. Replace the existing assertion combining IAC and `other` for two registered IAC targets. Filter per target and client before union. Permit IAM plus one IAC with separate scope namespaces.
- [ ] Reject misassigned `iac:*` or `iam:*` grants, including DB changes.
- [ ] Preserve unrelated scopes and single-target defaults.
- [ ] Verify password, machine, username exchange, repeated resource, PAT creation and introspection. Never copy the original default grant to a new app. For machine clients with multiple audiences, accept the existing flat scope list only where namespaces map unambiguously. If applications need different machine scope ceilings, require separate client registrations.
- [ ] Rerun `stage4_test api-iam AccessServiceTest,ActForUserTest,TokenEndpointTest,PatApiTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Enforce one IAC target per issued credential"`.

### Task 3: Reject incompatible credentials at consumers

**Files:** `A/auth/{TokenChecker,RealmJwts}`, `I/conf/IacSecurity`, `R/oauth/{RealmTokens,StatelessAuthorizations}`, `R/pat/PatService`

**Tests:** `A/auth/TokenCheckerTest`, `I/api/IacTokenTest`, `I/bus/IacBusTokenTest`, `R/pat/PatApiTest`

**Interfaces:** Add `TokenChecker(Iam, TrustedRealms, String audience, String clientId, String clientSecret, Set<String> allowedCompanions)` with the existing overload defaulting to the empty set. Supply only IAM's configured audience at IAC.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void oldMultiTargetBearerIsRefused() {
  assertEquals(403, http(oldWriteJwt));
  assertEquals(403, bus(oldWriteJwt));
  assertEquals(200, http(iamPlusCompute));
}
```

- [ ] Run `stage4_test core-api,api-iam,api-iac TokenCheckerTest,IacTokenTest,IacBusTokenTest,PatApiTest` and confirm the new case fails for the expected reason.
- [ ] Use one audience predicate for both signed JWTs and introspection results before caching.
- [ ] Require the target and reject extra audiences outside the allowlist. In IAM reject ambiguous stored grants before narrowing them or deriving PATs.
- [ ] Exercise inactive legacy PATs, group limits, cached results, wrong issuer, valid shared audience and expired tokens. Distinguish unauthenticated 401 from wrong audience 403.
- [ ] Rerun `stage4_test core-api,api-iam,api-iac TokenCheckerTest,IacTokenTest,IacBusTokenTest,PatApiTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Reject ambiguous JWT and PAT targets on both transports"`.

### Task 4: Make interactive clients explicit

**Files:** `R/oauth/{RealmClients,RealmSecurity,Discovery}`, `R/{RealmProperties,RealmFactory}`, `R/admin/ClientAdmin`, `+R/oauth/InteractiveClients`

**Tests:** `R/oauth/{ClientLookupTest,RealmSecurityTest}`, `R/admin/AdminApiTest`

**Interfaces:** Consume `ApplicationCatalog.require`. Add `InteractiveClients.find(String realm, String clientId): Optional<RegisteredClient>` and `requiresConsent(String realm, String clientId): boolean`. Bind per-realm enabled clients, exact redirect URIs, allowed grants, resources, scopes and consent.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void publicDoesNotMeanMissingSecret() {
  assertTrue(browser.getClientSettings().isRequireProofKey());
  assertFalse(browser.getClientSettings().isRequireAuthorizationConsent());
  assertTrue(clients.requiresConsent("default","third-party"));
  assertEquals(401, clientCredentialsWithoutSecret("iac"));
}
```

- [ ] Run `stage4_test api-iam ClientLookupTest,RealmSecurityTest,AdminApiTest` and confirm the new case fails for the expected reason.
- [ ] Build explicit public code and device registrations alongside the existing secret-based clients.
- [ ] Reject file and DB collisions, including later admin creation. Deny client credentials, introspection and username exchange to public clients.
- [ ] Bind first-party clients to their application. Publish only functioning grant types as each subsequent endpoint lands.
- [ ] Keep integration fixtures working when built-ins are disabled.
- [ ] Keep configuration keys under `chthonios.service.iam.realms.<name>.interactive`, with `enabled`, `browser-enabled`, `device-enabled` and `clients`.
- [ ] Reject a public client registered under a machine ID, even if its application is disabled.
- [ ] Rerun `stage4_test api-iam ClientLookupTest,RealmSecurityTest,AdminApiTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Separate public interactive clients from confidential services"`.

### Task 5: Persist realm sessions and one-use attempts

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.002__sessions.sql`, `+R/browser/{SessionStore,AttemptStore,SessionPolicy,BrowserSecrets}`, `R/{RealmProperties,RealmsConfiguration}`

**Tests:** `+R/browser/{SessionStoreTest,AttemptStoreTest}`

**Interfaces:** Use IAM's datasource and `Clock`. Provide `SessionStore.Session` and `AttemptStore.Attempt` as the persisted types. Expose `SessionStore.open(String realm,String subject,boolean remember): String`, `resolve(String realm,String handle,boolean touch): Optional<Session>`, `revoke(String realm,String handle,boolean all): int`, `AttemptStore.save(Attempt attempt): String` and `consume(String state,String browserBinding): Optional<Attempt>`. Nested records carry realm, subject or client, timestamps, target and flow-specific data.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void idleNeverSlidesAbsoluteExpiry() {
  assertEquals(Duration.ofMinutes(30), normal.idle());
  assertEquals(Duration.ofHours(12), normal.maximum());
  assertEquals(Duration.ofDays(3), remembered.idle());
  assertEquals(Duration.ofDays(7), remembered.maximum());
  assertEquals(1, concurrentConsumesAcrossTwoStores());
}
```

- [ ] Run `stage4_test api-iam SessionStoreTest,AttemptStoreTest` and confirm the new case fails for the expected reason.
- [ ] Index realm, expiry and subject. Generate 256-bit opaque random values, store digests and protect recoverable secrets with authenticated encryption and a purpose-specific key.
- [ ] Store attempt issuer, nonce, verifier, callback, local path and correlation digest for 5 minutes.
- [ ] Use atomic transactions for consume, idle touch, rotation and revocation.
- [ ] Verify exact expiry boundaries, remember disabled, reversed tabs, restart, concurrent logout and cleanup without extending idle.
- [ ] Rerun `stage4_test api-iam SessionStoreTest,AttemptStoreTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Persist bounded browser sessions and one-use attempts in IAM"`.

### Task 6: Serve local realm login and logout

**Files:** `api-iam/pom.xml`, `R/oauth/{RealmSecurity,RealmContextFilter,RealmBodyFilter}`, `+R/browser/{BrowserSecurity,LoginPages,BrowserCookies}`, `+M/templates/iam/{login,signed-out,denied}.html`, `+M/static/iam/login.css`, `docs/images/tentacles.jpeg (read only)`

**Tests:** `+R/browser/LoginPagesTest`, `R/oauth/RealmSecurityTest`

**Interfaces:** Use `SessionStore`, `AttemptStore` and existing `UserChain`. Add `BrowserSecurity.browserChain(HttpSecurity): SecurityFilterChain` and `LoginPages` for realm-relative `GET/POST /login`, `POST /logout` and `GET /signed-out`. Logout accepts `all=true` for all browser sessions of this realm subject.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void signInDoesNotEnablePasswordExchange() {
  assertEquals(403, postWithoutCsrf("/login"));
  assertEquals(303, loginWithValidCsrfAndDisabledExchange());
  assertEquals(0, sessionsAfterLogoutEverywhereInThisRealm());
  assertEquals(1, sessionsInOtherRealm());
}
```

- [ ] Run `stage4_test api-iam LoginPagesTest,RealmSecurityTest` and confirm the new case fails for the expected reason.
- [ ] Add Boot Thymeleaf to IAM only. Package the tracked JPEG via a Maven resource include and serve realm-scoped assets.
- [ ] Use CSRF, safe redirects, identifier rotation, no-store, no-referrer, CSP, frame protection and cookie paths per realm.
- [ ] Check password source order, lock down repeated failures, show remember only when enabled. Render accessible system colours, labelled inputs and manual sign-in on logout.
- [ ] Verify malformed forms, Basic independence, wrong passwords, unknown realms and zero browser routes reachable by bus.
- [ ] Match only the enumerated browser routes at order 0. Reuse realm selection and cleanup without the API JSON error wrapper. Filter request sizes before parsing.
- [ ] Test the all-in-one path and the standalone root. Pass `List.of(password)` to `UserChain.authenticate`.
- [ ] Rerun `stage4_test api-iam LoginPagesTest,RealmSecurityTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Serve accessible IAM login and realm logout with CSRF protection"`.

### Task 7: Issue authorization codes and enforce consent

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.003__codes.sql`, `+R/oauth/{CodeGrant,ConsentStore,InteractiveTokens}`, `+R/browser/AuthorizationPages`, `+M/templates/iam/consent.html`, `R/oauth/{AccessTokenClaims,RealmSecurity,Discovery,StatelessAuthorizations,RealmTokens,UserInfoProvider}`, `A/auth/TokenChecker`

**Tests:** `+R/oauth/CodeGrantTest`, `R/oauth/TokenEndpointTest`, `A/auth/TokenCheckerTest`

**Interfaces:** Use the browser chain for `GET /oauth2/authorize` and `POST /consent`. Expose `CodeGrant.redeem(String code,String clientId,URI redirect,String verifier): ApprovedGrant` and `InteractiveTokens.issue(ApprovedGrant grant): OAuth2AccessToken`. `CodeGrant.ApprovedGrant` records realm, subject, clientId, resource, scopes, session ID and approval time.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void codeIsSingleUseAndBoundToClient() {
  assertEquals("invalid_grant", redeemWithOtherVerifier());
  assertEquals("alice", accessToken.getSubject());
  assertEquals("iac-browser", accessToken.getClaimAsString("azp"));
  assertEquals("invalid_grant", replaySuccessfulCode());
}
```

- [ ] Run `stage4_test api-iam,core-api CodeGrantTest,TokenEndpointTest,TokenCheckerTest` and confirm the new case fails for the expected reason.
- [ ] Wire Spring authorization code handling alongside existing converters and providers.
- [ ] Require S256 and an exact callback.
- [ ] Store hashed single-use codes for 60 seconds. Recheck the live session, client caps and Task 2 permissions. Remember approvals per realm, user, client, resource and scope set. Reprompt on expansion, refuse denial and preserve state safely. Sign client-bound ID tokens only for OpenID with nonce and reject them as resource credentials.
- [ ] Test concurrent redemption, changed issuer, invalid redirect, third-party consent, first-party exemption, discovery and userinfo.
- [ ] Use a distinct ID-token purpose, access-token validation and the configured realm signing algorithm.
- [ ] Ensure `AccessTokenClaims` retains the service and existing acting-client subject rules.
- [ ] Rerun `stage4_test api-iam,core-api CodeGrantTest,TokenEndpointTest,TokenCheckerTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Bind authorization codes and consent to realm client and resource"`.

### Task 8: Rotate independent refresh families

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.004__refresh.sql`, `+R/oauth/{RefreshFamilies,RefreshGrant}`, `R/oauth/{RealmSecurity,Discovery,RevocationProvider,StatelessAuthorizations}`, `R/RealmProperties`

**Tests:** `+R/oauth/RefreshGrantTest`, `R/bus/ContractTest`

**Interfaces:** Consume `CodeGrant.ApprovedGrant` and `InteractiveTokens.issue`. Add `RefreshFamilies.start(ApprovedGrant grant,boolean remember): String`, `rotate(String realm,String clientId,String token): Rotation` and `revoke(String realm,String clientId,String token): void`. `Rotation` holds the narrowed grant and new opaque token.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void replayRevokesTheEntireFamily() {
  var next = rotate(first);
  assertEquals("invalid_grant", errorOnRefresh(first));
  assertEquals("invalid_grant", errorOnRefresh(next.token()));
  assertTrue(otherFamilyStillActive());
}
```

- [ ] Run `stage4_test api-iam RefreshGrantTest,ContractTest` and confirm the new case fails for the expected reason.
- [ ] Store a digest chain and fixed family deadline. Rotate atomically across replicas and commit replay revocation even on a refused exchange. Restrict to eligible code and device grants. Recheck current user, grants, admission and original target without widening consent.
- [ ] Keep CLI deadlines configurable with Task 5 defaults.
- [ ] Test exact idle timeout, wrong client/realm, reduced rights, refresh after browser logout, separate CLI revocation and bus parity.
- [ ] Preserve JWT/PAT revocation semantics.
- [ ] Add a cleanup query for expired families and spent tokens, retaining replay records through family expiry.
- [ ] Rerun `stage4_test api-iam RefreshGrantTest,ContractTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Rotate and revoke independent refresh families"`.

### Task 9: Add the authenticated application back channel

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.005__app_handles.sql`, `+R/browser/{ApplicationSessions,ApplicationApi}`, `R/bus/RealmOperation`, `R/oauth/{RealmSecurity,CodeGrant}`, `+C/sdk/BrowserIam`

**Tests:** `+R/browser/ApplicationSessionsTest`, `R/bus/{ContractTest,RealmRoutesTest}`

**Interfaces:** Implement `BrowserIam.start(String realm,String app,String path,String binding)`, `complete(String realm,String state,String code,String binding)` and `resolve(String realm,String handle)` returning `Iam.Reply`. Use `Iam.call` with machine authentication and `browser.start`, `browser.complete`, `browser.resolve` mapped to POST JSON `/browser/{start,complete,resolve}` under the realm API.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void sameAudienceStillHasDistinctHandles() {
  assertEquals(403, resolveAs("iac-context",computeHandle).status());
  assertEquals(200, resolveAs("iac-compute",computeHandle).status());
  assertEquals(401, resolveAfterParentLogout().status());
}
```

- [ ] Run `stage4_test api-iam ApplicationSessionsTest,ContractTest,RealmRoutesTest` and confirm the new case fails for the expected reason.
- [ ] Use Task 5 attempts and Task 7 redemption. Start returns authorization URL and state, completion returns an app handle, local path and persistence deadline, resolution returns a target JWT valid at most 10 seconds and bounded by the session.
- [ ] Bind all operations to the mapped machine and realm.
- [ ] Require the browser binding on completion. Digest handles, join the parent on each read and recheck grants.
- [ ] Test mismatched state, wrong machine, public client rejection, revoked parent, parallel tabs, service outage, log redaction and HTTP/direct/JMS parity.
- [ ] Store the server-generated verifier encrypted and only the browser correlation digest.
- [ ] Match `state` plus correlation on completion before consuming the code.
- [ ] Limit return paths to the application root and allowlisted local query parameters. No automatic redirects to arbitrary callback URLs.
- [ ] Rerun `stage4_test api-iam ApplicationSessionsTest,ContractTest,RealmRoutesTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Resolve application-bound browser sessions through IAM"`.

### Task 10: Distinguish a possible user login in RBAC

**Files:** `I/service/ResourceAuthenticator`, `I/bus/ResourceRoutes`, `C/bus/ExceptionProcessor`, `+C/lang/InteractiveLoginRequiredException`, `A/api/AbstractApi`

**Tests:** `I/service/ResourceAuthenticatorTest`, `I/bus/IacBusTokenTest`

**Interfaces:** Keep `ResourceAuthenticator.authenticateResource` and `requireScope` signatures. Emit `InteractiveLoginRequiredException` only on anonymous denial where at least one applicable subject permits user identity. Map it to the existing 401 response with an internal reason available to IAC HTTP code.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void cryptographOnlyNeverSuggestsLogin() {
  assertEquals(401, anonymousCryptographOnly().status());
  assertFalse(anonymousCryptographOnly().loginPossible());
  assertTrue(anonymousMixedBinding().loginPossible());
  assertEquals(403, authenticatedDenial().status());
}
```

- [ ] Run `stage4_test api-iac ResourceAuthenticatorTest,IacBusTokenTest` and confirm the new case fails for the expected reason.
- [ ] Accumulate the user option during existing matching.
- [ ] Cover inherited namespaces, verb mismatch, public and unauthenticated bindings, user, named group, direct passphrase match, missing secret and wrong explicit secret.
- [ ] Preserve the reason through trusted exception mapping only. Ignore forged headers and never serialize the passphrase or offer a secret form.
- [ ] Ensure no group lookup after a direct match. Bus errors remain noninteractive. Subclass `InvalidCredentialException` and add its exact remote name to `AbstractApi.setCodeForExceptionName` to avoid the 500 fallback.
- [ ] Rerun `stage4_test api-iac ResourceAuthenticatorTest,IacBusTokenTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Classify login-eligible IAC denials during rule evaluation"`.

### Task 11: Complete protected browser navigation

**Files:** `I/conf/IacSecurity`, `+I/api/{BrowserNavigation,BrowserCallback}`, `I/api/ResourceApi`, `A/auth/ServiceChains`, `A/api/AbstractApi`, `C/conf/Properties`, `R/browser/LoginPages`, `M/templates/iam/{login,denied}.html`

**Tests:** `+I/api/BrowserNavigationTest`, `I/api/IacTokenTest`, `A/auth/ServiceChainsTest`

**Interfaces:** Add `BrowserNavigation.eligible(HttpServletRequest request): boolean`, `onDenial(HttpServletRequest,HttpServletResponse,Exception): boolean` and `BrowserCallback` at the IAC root plus `/login/callback`. Consume `BrowserIam` and `TokenChecker.check`. Wire `chthonios.service.iac.interactive-auth=true` by default.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void explicitCredentialsAlwaysWin() {
  assertEquals(401, mixedRuleWithStaleCookieAndBadBearer());
  assertEquals(403, signedInWithoutRole());
  assertEquals(503, unavailableResolver());
  assertEquals(200, protectedLinkAfterCallback());
}
```

- [ ] Run `stage4_test api-iac BrowserNavigationTest,IacTokenTest,ServiceChainsTest` and confirm the new case fails for the expected reason.
- [ ] Restrict cookies and redirects to matching resource HTML GET navigation with no explicit credentials.
- [ ] Reject wildcard-only, HTML q=0, fetch, API/CLI, writes and dry-run.
- [ ] Keep JSON and Basic semantics.
- [ ] Use first trusted realm and a pre-SSO switch that starts fresh state. Issue per-attempt binding cookies.
- [ ] Reject external and double-encoded return paths. Resolve on every authenticated read, run normal checks and clear expired cookies once.
- [ ] Preserve the checked principal through `CallerContext` and the short JWT only where the internal queue needs it.
- [ ] Test reverse-order callbacks, unavailable IAM, switch links, disabled integration, no redirect loop and no cookie leakage to Camel.
- [ ] Use one invocation of `BrowserNavigation.onDenial` before writing a response or setting a Basic challenge. Do not create an application HttpSession.
- [ ] Rerun `stage4_test api-iac BrowserNavigationTest,IacTokenTest,ServiceChainsTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Resume eligible IAC browser links through central IAM"`.

### Task 12: Separate membership evidence across sign-ins

**Files:** `+R/user/MembershipEvidence`, `R/user/{GroupService,GroupsApi}`, `R/access/AccessService`, `R/web/Caller`, `R/oauth/{AccessTokenClaims,RealmTokens,InteractiveTokens,CodeGrant}`, `C/model/auth/AuthenticationDetails`, `A/auth/{GroupLookup,TokenChecker}`, `C/bus/AuthenticationDetailsProcessor`, `R/oauth/StatelessAuthorizations`, `R/browser/{ApplicationSessions,SessionStore}`

**Tests:** `R/user/{GroupsApiTest,GroupServiceTest}`, `A/auth/GroupLookupTest`, `I/bus/watcher/EventIdentityTest`

**Interfaces:** Introduce `MembershipEvidence(String source,String version,Instant validUntil)` in IAM. Add optional opaque `evidenceId` and deadline to approved grants and verified details. Extend `GroupService.groups(Realm,String,String evidenceId): Set<String>` and the `groups` request with that reference. Keep old constructors for local identities.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void linkedUserNeverBorrowsAnotherSessionGroups() {
  assertEquals(Set.of("Ops"), groups(ldapAlice));
  assertEquals(Set.of("Billing"), groups(entraAlice));
  assertEquals(Set.of("Ops"), groups(replayedLdapEvent));
}
```

- [ ] Run `stage4_test api-iam,api-iac GroupsApiTest,GroupServiceTest,GroupLookupTest,EventIdentityTest` and confirm the new case fails for the expected reason.
- [ ] Key both caches by realm, canonical subject and evidence version. Bound lifetime by the evidence deadline.
- [ ] Use trusted references only and preserve PAT limits after lookup.
- [ ] Apply the same source to scope grants. Refuse mismatched or ambiguous references, preserve local subject-only lookups, ensure missing sources give 503 and never place memberships in headers.
- [ ] Use a test evidence resolver for this task and wire persistent evidence in Task 13. On wire use `evidence_id` and `evidence_exp` (epoch seconds), persisted alongside the grant. Do not accept evidence from request headers.
- [ ] Rerun `stage4_test api-iam,api-iac GroupsApiTest,GroupServiceTest,GroupLookupTest,EventIdentityTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Preserve source-specific group evidence across IAM and IAC"`.

### Task 13: Link external identities and enforce admission

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.006__external.sql`, `+R/user/{ExternalIdentities,ProviderAdmission,ExternalGroups,GraphGroups,LdapLink}`, `R/user/{LdapSource,GroupService}`, `R/{RealmProperties,RealmFactory}`

**Tests:** `+R/user/{ExternalIdentitiesTest,ProviderAdmissionTest,GraphGroupsTest}`

**Interfaces:** Add `ExternalIdentities.resolve(String realm,URI issuer,String subject,Map<String,Object> claims): LinkedUser`, `ExternalGroups.load(LinkedUser): Set<String>` and `ProviderAdmission.check(LinkedUser): MembershipEvidence`. `LinkedUser` retains provider key, stable external ID and canonical local subject. Persist links and versioned evidence references from Task 12.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void emailCannotLinkOrAdmit() {
  assertNotEquals(localAlice, unlinkedSameEmail());
  assertEquals(localAlice, uniqueConfiguredSidMatch());
  assertTrue(ambiguousDirectoryMatchDenied());
  assertTrue(missingProductionAdmissionRejectsStartup());
}
```

- [ ] Run `stage4_test api-iam ExternalIdentitiesTest,ProviderAdmissionTest,GraphGroupsTest` and confirm the new case fails for the expected reason.
- [ ] Enforce unique realm/issuer/subject, no automatic re-link, collision-safe external names and stable configured claim to LDAP attribute mapping.
- [ ] Bind `groups-from` to ldap, graph or claim.
- [ ] Require provider `admission.allow-all` or nonempty `allowed-groups` outside the four local profiles.
- [ ] Check before adding local groups.
- [ ] Reject reserved names, overage and incomplete results.
- [ ] Test Graph pagination with app credentials, outages, nested LDAP, concurrent linking, separate identity using LDAP groups and bounded claim evidence with a fake clock and local provider fixtures.
- [ ] Bind under `chthonios.service.iam.realms.<name>.providers.<id>`.
- [ ] Use `groups-cache-ttl` (5 minutes by default) for claim freshness unless explicitly configured.
- [ ] Require fresh provider evidence when stale and return a specific reauthentication result to the browser, never an anonymous retry.
- [ ] Rerun `stage4_test api-iam ExternalIdentitiesTest,ProviderAdmissionTest,GraphGroupsTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Link external identities and check provider admission"`.

### Task 14: Complete OIDC federation and upstream logout

**Files:** `api-iam/pom.xml`, `+R/browser/{ExternalLogin,ProviderLogout}`, `R/browser/{BrowserSecurity,LoginPages,ApplicationSessions,SessionStore}`, `R/oauth/{RefreshGrant,CodeGrant}`, `M/templates/iam/{login,signed-out,denied}.html`, `R/browser/BrowserCookies`, `R/oauth/RefreshFamilies`

**Tests:** `+R/browser/{ExternalLoginTest,ProviderLogoutTest}`, `R/oauth/RefreshGrantTest`

**Interfaces:** Add Spring Security OAuth2 client to IAM. Implement `ExternalLogin.finish(String realm,String registration,OidcUser user,String state): String` returning a rotated session handle and `ProviderLogout.destination(String realm,String registration,String state): Optional<URI>`. Use realm-relative `/providers/{registration}` and `/callback/{registration}`.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void logoutStaysLocalByDefault() {
  assertEquals(0, upstreamLogoutCount());
  assertFalse(redirectsFromSignedOutPage());
  assertTrue(localSessionRevokedEvenIfProviderFails());
}
```

- [ ] Run `stage4_test api-iam ExternalLoginTest,ProviderLogoutTest,RefreshGrantTest` and confirm the new case fails for the expected reason.
- [ ] Bind state, nonce, PKCE, registration and issuer in SQL attempts. Validate provider signature, audience and time bounds.
- [ ] Use Task 13 admission on login, resolution and refresh. Never reuse expired claims. Invalidate affected sessions on changed links or disabled providers. Automatically redirect only for one external method without passwords unless disabled.
- [ ] Preserve chooser, account switch and cancellation.
- [ ] Test wrong issuer, lost membership, expired evidence, local-first revocation, validated logout return and upstream failure with a local OIDC stub. Separate cancellation and account switch from automatic redirection. Never redirect again on a provider error.
- [ ] Keep SSO, application and CLI revocation boundaries distinct.
- [ ] Rerun `stage4_test api-iam ExternalLoginTest,ProviderLogoutTest,RefreshGrantTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Federate realm login and optional provider logout"`.

### Task 15: Bind personal tokens to provider evidence

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.007__pat_evidence.sql`, `R/pat/{Pat,PatStore,PatService,PatApi}`, `R/oauth/StatelessAuthorizations`, `A/auth/TokenChecker`

**Tests:** `R/pat/PatApiTest`, `A/auth/TokenCheckerTest`

**Interfaces:** Retain `PatService` issue and find contracts. Persist the source, immutable link reference, evidence version and effective expiry on each external PAT. Resolve external owners through `ExternalIdentities` and `ProviderAdmission`.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void childPatCannotExtendEvidence() {
  assertEquals(snapshotExpiry, child.expires());
  assertTrue(activeAfterBrowserLogout());
  assertFalse(activeAfterEvidenceExpires());
  assertEquals(503, providerOutageDuringRequiredLookup());
}
```

- [ ] Run `stage4_test api-iam,core-api PatApiTest,TokenCheckerTest` and confirm the new case fails for the expected reason.
- [ ] Require `iam:tokens`. Cap children by parent, selected resource, scope, group limit and evidence validity. Show the actual deadline. Recheck current admission, link, grants and account status on introspection. Propagate the evidence reference and bound positive cache entries. Revoke access for changed links and disabled sources.
- [ ] Test that a fresh password login cannot revive an old claim PAT and existing local PATs retain their behaviour.
- [ ] Rerun `stage4_test api-iam,core-api PatApiTest,TokenCheckerTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Keep external PAT authority bound to its source"`.

### Task 16: Issue device grants with explicit browser approval

**Files:** `+M/db/migration/iam/{h2,postgres}/V1.0.0.008__device.sql`, `+R/oauth/DeviceGrant`, `+R/browser/DevicePages`, `+M/templates/iam/device.html`, `R/browser/BrowserSecurity`, `R/oauth/{RealmSecurity,Discovery}`, `R/bus/RealmOperation`, `R/oauth/RealmClients`

**Tests:** `+R/oauth/DeviceGrantTest`, `R/bus/ContractTest`

**Interfaces:** Implement `DeviceGrant.begin(String clientId,String resource,Set<String> scopes,boolean remember): DeviceCodes`, `decide(String userCode,String session,boolean approved): void` and `poll(String clientId,String deviceCode): ApprovedGrant`. POST `/oauth2/device_authorization`, browser GET/POST `/device`, polling through `/oauth2/token` and `token`.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void ssoNeverApprovesADevice() {
  assertEquals("authorization_pending", firstPoll());
  assertEquals("slow_down", earlyPoll());
  assertEquals(1, competingRedemptionsAfterApproval());
  assertEquals("expired_token", pollAfterTenMinutes());
}
```

- [ ] Run `stage4_test api-iam DeviceGrantTest,ContractTest` and confirm the new case fails for the expected reason.
- [ ] Store separate digests for human and device codes.
- [ ] Limit guesses and polling. Show realm, account, application, scope and code.
- [ ] Require CSRF-protected explicit approval even on trusted clients.
- [ ] Enforce 5-second initial polling and add 5 seconds after slowdown.
- [ ] Bind to the original client and resource, return access and independent rotating refresh credentials per Tasks 7–8.
- [ ] Test denied, reused, wrong realm, remember disabled, expiry, discovery and absence of browser approval operations from the bus. Publish `device_authorization_endpoint` and the device grant type in discovery.
- [ ] Use `device.authorize` for the back-channel request. Return the canonical approved subject in the device response for credential-store binding.
- [ ] Rerun `stage4_test api-iam DeviceGrantTest,ContractTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Implement explicit device approval and polling"`.

### Task 17: Store credentials per named CLI context

**Files:** `+cli/chth_context.py`, `+cli/chth_store.py`, `+cli/chth_native.py`

**Tests:** `+cli/tests/test_context.py`

**Interfaces:** Add `select(home: Path, name: str | None, env: Mapping[str,str]) -> Context` and `CredentialStore.read(key: str) -> bytes | None`, `replace(key: str, value: bytes) -> None`, `delete(key: str) -> None`, `locked(key: str)` as a context manager. Use `python3 -m unittest discover -s cli/tests` with stub native stores and temporary homes.

- [ ] Write the failing case and companion checks listed below.

```python
def test_override_keeps_default(self):
    self.assertEqual("compute", self.select("compute").name)
    self.assertEqual("dev", self.select(None).name)
    self.assertFalse(self.credentials_visible_in_list())
    self.assertEqual(0, self.network_calls_for_unknown_context())
```

- [ ] Run `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s cli/tests` and confirm the new case fails for the expected reason.
- [ ] Keep context metadata under `X_CHTH_HOME` or `~/.chth`.
- [ ] Implement `context set NAME --iam URL --realm REALM --app ID --audience URI --cli URL`, `list`, `use NAME` and the implicit local default from the spec. Scope keys by context, endpoints, issuer, client, app, audience and account.
- [ ] Use Keychain, Credential Manager or Secret Service with no secret arguments. Fail before network if unavailable unless `--file-store` is explicit.
- [ ] Test permissions 0700/0600 or owner-only ACL, symlink rejection, atomic replace, unsafe directories, endpoint overrides and competing locks. Default to `http://localhost:8080/cli/`, `http://localhost:8080/iam/realms/default` and `https://service-iac-v1.dev.chthonios.org`.
- [ ] Keep `X_CHTH_BASE_URL` and `X_CHTH_BASE_AUTH_URL` as inputs to the implicit default only.
- [ ] Rerun `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s cli/tests`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Bind native and opt-in CLI storage to named contexts"`.

### Task 18: Replace legacy CLI login and refresh

**Files:** `chth`, `+cli/chth_auth.py`, `cli/chth_context.py`, `api-cli/src/main/java/org/chthonios/cli/command/Login.java`

**Tests:** `+cli/tests/test_device.py`, `api-cli/src/test/java/org/chthonios/cli/api/CliSignInTest.java`

**Interfaces:** Use Task 17 storage. Expose `login(context: Context, remember: bool) -> None`, `access(context: Context) -> bytes`, `logout(context: Context) -> None`. Invoke through `chth login [--context NAME] [--remember-me] [--file-store]`, `chth logout` and `chth --context NAME ...`. Pass credentials privately to curl through stdin or an inherited descriptor.

- [ ] Write the failing case and companion checks listed below.

```python
def test_two_processes_rotate_once(self):
    self.assertEqual(1, self.concurrent_refresh_count())
    self.assertEqual([], self.secrets_in_argv_or_logs())
    self.assertEqual(0, self.bearers_sent_after_endpoint_change())
```

- [ ] Run `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s cli/tests && bash -n chth && stage4_test api-cli CliSignInTest` and confirm the new case fails for the expected reason.
- [ ] Use discovery with exact configured issuer, trusted endpoints and target binding. Print only user code and verification link. Handle polling interval, slowdown, expiry, denial and interrupt. Lock, reread and atomically rotate per context.
- [ ] Bind account identity to the verified response. Clear revoked family locally, report logout network failures and preserve other contexts.
- [ ] Reject UUID files with login guidance.
- [ ] Preserve explicit automation credentials, CLI arguments, input upload and output formatting. Update console help.
- [ ] Test headless failure, legacy env settings, context isolation, TLS rejection, no accidental command retry and delivery to the correct CLI. Resolve the helper relative to the installed script even through a symlink. Fail clearly for missing dependencies. Never execute scripts from a context directory.
- [ ] Rerun `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s cli/tests && bash -n chth && stage4_test api-cli CliSignInTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Use device authorization and named contexts from chth"`.

### Task 19: Exercise isolated deployments and observe failures

**Files:** `+deployment-all/src/test/resources/interactive/{context,compute}.properties`, `+R/browser/InteractiveAudit`, `R/browser/{LoginPages,ApplicationSessions,ExternalLogin,DevicePages}`, `R/oauth/{CodeGrant,RefreshGrant}`, `I/api/BrowserNavigation`, `deployment-all/pom.xml`

**Tests:** `+D/InteractiveTopologyTest`, `+R/browser/InteractiveAuditTest`

**Interfaces:** Add `InteractiveAudit.record(String event,String realm,String subject,String app,String outcome,String correlationId): void`. Run a fixture with two IAM replicas sharing SQL, a CLI/SDK pair per target, distinct IAC databases and trusted local test issuers. Exercise direct routes and an isolated Artemis broker.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void oneLoginAndTwoAuthorisationDecisions() {
  assertEquals(1, corporateSignInCount());
  assertEquals(200, contextWriteWithExplicitToken());
  assertEquals(403, computeWriteWithReadOnlyGrant());
  assertEquals(0, crossedEventsOrCommands());
}
```

- [ ] Run `stage4_test deployment-all,api-iam InteractiveTopologyTest,InteractiveAuditTest` and confirm the new case fails for the expected reason.
- [ ] Configure all producer and consumer URIs, privileged forwarding, events, topics and subscriptions per app. Isolate leader groups and cache namespaces.
- [ ] Verify shared audience tolerates deliberate bearer reuse while handles stay private. Change replicas during callback and logout. Simulate group outage and IAM timeout. Audit login, approval, realm and link changes, refresh, denial and logout. Measure resolution latency, failures and SQL pool pressure. Capture logs and assert no secrets, high-cardinality metric labels or leaked thread identity. Boot isolated test services on random ports. Export aggregate counts and timings by operation, status and application only.
- [ ] Keep unique IDs in audit records.
- [ ] Rerun `stage4_test deployment-all,api-iam InteractiveTopologyTest,InteractiveAuditTest`. Require all named tests to pass.
- [ ] Stage the task paths and run `git commit -m "Verify independent IAC deployments and instrument interactive access"`.

### Task 20: Verify upgrades and document operation

**Files:** `deployment-all/src/main/resources/application-{standalone,compose,ide-to-compose}.properties`, `core/src/main/resources/application-in-memory.properties`, `docs/{iam-environments,iam-realms,service-authentication}.md`, `+docs/iam-interactive-login.md`

**Tests:** `+D/InteractiveProfilesTest`, `D/StandaloneRealmsTest`, `R/RealmsProfileTest`

**Interfaces:** Consume all preceding contracts. Use the existing random-port standalone harness and a new `InteractiveProfilesTest` with a temporary filesystem, a captured warning log and private schema fixtures. Keep platform configuration separate from deployment secrets.

- [ ] Write the failing case and companion checks listed below.

```java
@Test void blankInstallCanSignInWithoutAnExternalProvider() {
  assertEquals(200, localLoginThenProtectedRead());
  assertTrue(logs.contains("DO NOT USE IN PRODUCTION"));
  assertFalse(productionDefaultsOfferBasic());
  assertTrue(originalMigrationChecksumUnchanged());
}
```

- [ ] Run `stage4_test deployment-all,api-iam InteractiveProfilesTest,StandaloneRealmsTest,RealmsProfileTest` and confirm the new case fails for the expected reason.
- [ ] Set development-only origin and automatic admission defaults.
- [ ] Verify in-memory restart resets state and standalone restart preserves it.
- [ ] Check both Flyway dialects from empty and a Stage 3 snapshot. Document exact properties, CLI dependencies, context creation, group and PAT freshness, revocation limits, shared audience risks, user-visible errors, monitoring and the ordered rollout below.
- [ ] Keep docs adjacent to the existing guides with no README changes. Document shipping the Python helpers with `chth`, scope-limited refresh and recovery after interrupted writes.
- [ ] Check profile-specific settings against the running all-in-one application.
- [ ] Rerun `stage4_test deployment-all,api-iam InteractiveProfilesTest,StandaloneRealmsTest,RealmsProfileTest`. Require all named tests to pass. Complete the release gate below before committing.
- [ ] Stage the task paths and run `git commit -m "Document and verify Stage 4 rollout and local profiles"`.

## Release gate for Task 20

- [ ] Run `mvn -o test` from the execution worktree and require every module to pass. Run `bash -n chth` and `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s cli/tests`. Check that no existing suite was silently skipped.
- [ ] Run the two PostgreSQL profile smoke tests with `stage4_test deployment-all InteractiveProfilesTest` against disposable PostgreSQL and Artemis instances. The fixture must allocate random ports and separate schema names. Never reuse the developer's Compose database or change a running stack. Require a populated test result for both profiles. Use the same migration chain as H2 and verify single redemption under contention.
- [ ] In a browser test light and dark OS preferences, keyboard-only forms, remember me, direct protected URLs, a realm switch before automatic SSO, denial and signed-out pages. Inspect the redirect chain for accidental Basic prompts, wrong-host cookies and leaked return paths. Verify on a second application after signing out on the first.
- [ ] Exercise the native store on available platforms and the opt-in headless path with a temporary home. Record which native backends were simulated. Confirm SSH device login with the browser on a different host, one pending approval and cancellation. Use local OIDC and Graph fixtures. Record any live provider checks requiring deployment configuration.
- [ ] Stage delivery in this order. Apply IAM schema and registration changes. Enforce issuance and consumer limits, reissue incompatible PATs and drain older JWTs. Confirm distinct public callbacks, trusted issuers, service identities, clocks, shared IAM keys and isolated routes. Only then enable the second application. Roll back interactive access with `chthonios.service.iac.interactive-auth=false` while retaining audience checks.
- [ ] Compare the finished branch with the approved design and `git diff --check`. Record test results, release limitations and any intentional compatibility breaks. Keep Stage 5 disabled.

## Coverage index

| Design section | Tasks |
| --- | --- |
| Applications, client defaults and routing | 1, 4, 19 |
| Audience isolation across old and new credentials | 2–3, 7–9, 15–16 |
| Session state, OIDC code flow, refresh and logout | 5–9, 14 |
| IAC navigation, RBAC, Cryptograph and Basic | 10–11 |
| External identities, admission, group evidence and PATs | 12–15 |
| Device flow, context handling and native credentials | 16–18 |
| Two deployments, telemetry, migrations and rollout | 19–20 |
