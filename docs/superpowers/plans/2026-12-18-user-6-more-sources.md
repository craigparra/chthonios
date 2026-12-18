# 6 · Graph directory, Slack and Jira links Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fill cloud-only and guest accounts from Microsoft Graph behind AD, and add Slack and Jira link providers, completing the spec's component list.

**Architecture:** `spi-user-directory-graph` is a directory source over a `bus-http` Graph adapter, listed after `ldap` so AD stays authoritative. `spi-user-link-slack` and `spi-user-link-jira` are link providers with admin assertion, summaries and, for Slack, an IM delivery address. Neither ever matches by email to create a link; Slack offers email-based `match` only as `unverified` candidates.

**Tech Stack:** Java 25, Maven, Spring Boot 4.2.0, Jackson 3.1.3, JUnit Jupiter, WireMock, Microsoft Graph v1.0, Slack Web API, Jira Cloud REST API v3.

**Spec:** [User gateway design](../specs/2026-12-18-user-gateway-design.md), sections "Directory and profiles", "Linked accounts" and "Proposed order". Builds on plans 1–5.

## Global Constraints

- Everything in plans 1 and 2's Global Constraints still binds, including "never derived from email" and the source-qualified anchors.
- "The typical hybrid realm lists `ldap` then `graph`, so AD is authoritative and Graph adds cloud-only and guest accounts." Plan 1's final review added that `iam` comes before any source covering the same names. The documented order is `iam, ldap, graph`.
- A Graph principal's anchor is the Entra `oid`. Its subject must be the one IAM uses for that person's realm sign-in. For a cloud-only Entra account that is IAM's external-identity subject, so the Graph source can only list accounts IAM has linked.
- A source never writes to Entra, Slack or Jira.
- Slack's `match` may return candidates by email, labelled `unverified` and never stored, as plan 2 requires.

## Review Focus

1. A Graph account that IAM has never linked must not appear, since it has no realm subject (Task 1).
2. A Graph page that fails midway must fail the scan, never shrink the directory (Task 1).
3. An AD-synced user appearing in both LDAP and Graph must keep the LDAP card (Tasks 1 and 4).
4. A Slack email match must never become an address or a stored link (Task 2).
5. A Jira account ID that the API reports as inactive must still summarise without failing the profile (Task 3).

---

## File map and execution

`A`, `U` and `D` as in plan 1. `GR = spi-user-directory-graph/src/main/java/org/chthonios/user/directory/graph`, `SL = spi-user-link-slack/src/main/java/org/chthonios/user/link/slack`, `JI = spi-user-link-jira/src/main/java/org/chthonios/user/link/jira`, with test roots `GRT`, `SLT` and `JIT`.

1. **Graph directory source** Register the module. Create `GR/{GraphDirectoryFactory,GraphDirectorySource,GraphDirectoryConfiguration}.java`. Modify `A/realm/user/IdentitiesApi.java` if a bulk form is needed (see Task 1).
2. **Slack link provider** Register the module. Create `SL/{SlackLinkFactory,SlackLinkProvider,SlackLinkConfiguration}.java`.
3. **Jira link provider** Register the module. Create `JI/{JiraLinkFactory,JiraLinkProvider,JiraLinkConfiguration}.java`.
4. **Composition** Modify `deployment-all/pom.xml` and its profiles, `docs/{api-user,bus-http}.md`, `CHANGELOG.md`. Test `D/HybridDirectoryCompositionTest.java`.

Proposed defaults beyond the design:

- Graph settings: `adapter` (a `bus-http` adapter for `https://graph.microsoft.com/v1.0` with client credentials and `User.Read.All`, `GroupMember.Read.All`), `tenant-id`, `iam-provider`, `iam` client settings as in `spi-user-directory-iam`. Users come from `GET /users?$select=id,displayName,mail,jobTitle,department,companyName,officeLocation,businessPhones,mobilePhone,userType,onPremisesSyncEnabled&$expand=manager($select=id)` with `$top=999` and `@odata.nextLink` paging. Groups come from `GET /groups` with transitive members.
- Subjects for Graph accounts come from IAM's linked external identities, through a bulk form of plan 5's endpoint: `GET /realms/{realm}/identities?provider=` returning `[{subject, oid}]`. Accounts without a subject are left out.
- Accounts with `onPremisesSyncEnabled = true` are left to LDAP. Guests (`userType = Guest`) are `PERSON` cards.
- Slack settings: `adapter` (the bot token adapter from `docs/bus-http.md`), `message-provider` (the api-message `im` instance that sends to this workspace). Methods: `admin`. `summary` uses `users.info`, `address` is `DeliveryAddress("im", <message-provider>, <user id>)`, and `match` uses `users.lookupByEmail` as `unverified`.
- Jira settings: `adapter`. Methods: `admin`. `summary` uses `GET /rest/api/3/user?accountId=` and returns `{displayName, active}`. No address or match.

Use plan 1's test command, red/green rules and path-limited commits.

### Task 1: Graph directory source

**Files:** Map row 1. Test `GRT/GraphDirectorySourceTest.java` with WireMock behind a loopback `bus-http` adapter, plus `AT/realm/user/IdentitiesApiTest.java` for the bulk form.

- [ ] **Step 1: Write `cloudAndGuestAccounts`.** Use three pages of users, one synced user, one cloud-only user linked in IAM, one guest linked in IAM, one unlinked cloud user, a manager reference, a nested group, and a failure on the third page.

```java
assertEquals(Set.of("cloud1","guest1"), subjects(scan));
assertEquals(oid("cloud1"), anchorOf(scan, "cloud1"));
assertThrows(SourceUnavailableException.class, this::failOnPageThree);
```

- [ ] **Step 2: Verify red**, implement, and **verify green.** Run `mvn -pl api-iam test` in full if IAM changed, and pause for review: it is an IAM change.
- [ ] **Step 3: Commit** with `git commit -m "Add the Microsoft Graph directory source" -- "$@"`.

### Task 2: Slack link provider

**Files:** Map row 2. Test `SLT/SlackLinkProviderTest.java`.

- [ ] **Step 1: Write `summaryAddressAndUnverifiedMatch`.** Cover a summary of `U123`, `user_not_found` (throws `LinkUnavailableException`, so the section reports `failed` and the link keeps its status), the address on the configured message provider, and a match by email returned as a candidate with no store write.
- [ ] **Step 2: Verify red**, implement, and **verify green.**
- [ ] **Step 3: Commit** with `git commit -m "Add the Slack link provider" -- "$@"`.

### Task 3: Jira link provider

**Files:** Map row 3. Test `JIT/JiraLinkProviderTest.java`.

- [ ] **Step 1: Write `summaryOnly`.** Cover active, inactive, not found, and a timeout (`unknown`).
- [ ] **Step 2: Verify red**, implement, **verify green** and commit with `git commit -m "Add the Jira link provider" -- "$@"`.

### Task 4: Composition

**Files:** Map row 4. Test `D/HybridDirectoryCompositionTest.java`.

- [ ] **Step 1: Write `hybridRealm`.** Realm `default` lists `iam, ldap, graph` with WireMock Graph. `alice` (AD-synced) keeps her LDAP card, `cloud1` appears from Graph, a Slack link gives `alice` an IM address that `api-notify` uses, and a Jira link shows a summary. Repeat with `api-user` as a separate process.
- [ ] **Step 2: Verify red**, implement the configuration (loopback in standalone, placeholders elsewhere), the hybrid-realm guide in `docs/api-user.md`, the adapter examples and the CHANGELOG, then **verify green** and run `mvn -pl deployment-all -am test`.
- [ ] **Step 3: Commit** with `git commit -m "Compose the hybrid directory and remaining link providers" -- "$@"`.
