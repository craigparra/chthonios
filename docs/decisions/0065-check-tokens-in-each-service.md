---
parent: docs/decisions
nav_order: 0065
title: Check tokens in each service
status: accepted
date: 2026-12-14
---
# Check tokens in each service

This decision supersedes ADR-0052, the policy gateway. It completes the move to the realms of
[ADR-0064](0064-use-spring-authorization-server-for-identity-and-access.md).

## Context and Problem Statement

The policy gateway sat between a caller and the service that decided whether to allow an operation. It added a
bus call to requests with credentials. The service still had to know the resource and its access rules. Realm
access tokens now have signatures a service can verify with public keys.

How can HTTP and bus callers get the same decision without depending on a gateway or carrying thousands of group
names with every request?

## Decision Drivers

* A service chooses which issuers, audiences, scopes and callers it accepts.
* A request with a verifiable JWT and a direct user binding can succeed during an IAM outage.
* A caller cannot assert an identity by supplying headers.
* A PAT's group restriction must survive an asynchronous operation.

## Considered Options

* Check tokens in each service with a shared checker.
* Keep the gateway and teach it about realms.
* Ask IAM about every token.

## Decision Outcome

Each service that needs authentication uses Spring Security's resource server and the same `core-api` checker
for HTTP and bus credentials. The checker knows the trusted realms and audience supplied by the service.
It verifies JWTs locally with public keys fetched over the bus and asks IAM to introspect opaque PATs.
IAM checks its own tokens in process. Services open by design under ADR-0044 stay open.

IAC applies its scopes and RoleBindings. It tries direct matches before fetching groups as its own client.
Trusted events carry the checked identity and any PAT limit so handlers can apply it to current membership.
They carry no resolved groups. External advice receives no group names. A required check that IAM cannot
answer fails with 503.

We remove the gateway, the old IAM paths and the trusted IAM queue. HTTP Basic sign-in is optional and exchanges
credentials for a short-lived realm token. There is no translation between old sessions and realm tokens.

### Consequences

* Services can check most JWT requests without calling IAM. A gateway or introspection on every request would
  put another service on the critical path even for direct user bindings.
* Services must configure trusted realms and protect their own client credentials. We share the checking code
  to keep the transport implementations consistent.
* Caching trades prompt revocation for availability. IAC may accept a revoked PAT for one more minute and
  count a lost membership for six minutes with the default settings. During an outage a cached signing key
  can remain usable for up to an hour from its last fetch.
* Old instances cannot authorise group access for events written by new instances. Upgrade IAC instances together.

## Validation

`TokenCheckerTest`, `ServiceChainsTest` and `GroupLookupTest` cover local verification, HTTP sign-in and membership
lookups. `IacBusTokenTest` checks the bus boundary. `OldPathsAreGoneTest` checks the retired routes and an
existing PAT in the all-in-one deployment.

## More Information

* [Service authentication](../service-authentication.md)
* [IAM realms](../iam-realms.md)
* [Upgrade notes](../../CHANGELOG.md#upgrade-notes)
