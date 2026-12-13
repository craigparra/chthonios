---
parent: docs/decisions
nav_order: 0064
title: Use Spring Authorization Server for identity and access
status: accepted
date: 2026-12-13
---
# Use Spring Authorization Server for identity and access

## Context and Problem Statement

IAM had its own endpoints for things OAuth 2.1 and OpenID Connect already define. It signed tokens with a shared secret
through the JWT service, and gave every user the same audiences. Its shape came from a design in which everything crossed
the message bus. Controllers now call services directly, so that shape costs more than it gives.

How should IAM issue and check tokens, over both HTTP and the bus, without hand-written security protocol code?

## Decision Drivers

* Any OAuth library can talk to IAM
* HTTP and the bus answer the same request in the same way
* Spring Security provides the protocol code
* Tokens stay small however many groups a user has
* Services can check access tokens without a network call for each one

## Considered Options

* **Spring Security's authorization server, with the bus feeding into it (chosen)**
* Spring Security's authorization server for HTTP, with separate handlers for the bus
* Our own OAuth endpoints over `IamService`
* Keycloak

## Decision Outcome

Chosen option: **"Spring Security's authorization server, with the bus feeding into it"**, because there is one set of
parsing, rules and errors for both transports. A bus message becomes an in-memory request, which runs through the same
security chain and controllers as HTTP. It makes no network call.

With it, we decided:

* **Realms.** Each has its own issuer, keys, users, groups, grants and clients.
* **Own keys.** Each realm signs with its own RSA or elliptic curve keys, kept encrypted in IAM's database. Realms do not
  use the JWT service, which stays as a general tool.
* **No groups in tokens.** Access tokens hold audiences and scopes. Services look groups up.
* **Access tokens are not stored and cannot be revoked.** They last 30 minutes by default. PATs are stored as digests and
  can be revoked.
* **Directory-backed client credentials.** A user or service account can swap a password for a token. This is our
  extension, and it can be turned off.

This decision supersedes ADR-0050 and ADR-0051. It amends ADR-0046: services still check access tokens without a network
call, but group rules and PATs need IAM.

The policy gateway (ADR-0052) is unchanged for now. IAC and the `/auth` paths keep using it, and do not accept realm
tokens until they are moved over.

### Consequences

* Good, because standard clients and libraries work with IAM.
* Good, because a difference between HTTP and the bus cannot grow unseen: one test suite sends each request to both.
* Good, because a service needs only public keys to check a token, not a shared secret.
* Good, because a leaked key affects one realm and can be replaced while running.
* Bad, because we maintain the adapter that turns a message into a request.
* Bad, because an access token works until it expires, even after its user is deleted.
* Bad, because group rules and PATs fail when IAM cannot be reached.
* Neutral, because the older paths and the realms run side by side until the services move over.

## Validation

* `ContractTest` sends every operation over HTTP and the bus and compares the status and body.
* `ManyGroupsTest` checks that a user with 5,000 groups signs in, gets an ordinary token and can list them all.
* Both run in `api-iam`.

## Pros and Cons of the Options

### Separate handlers for the bus

* Good, because the bus code would read more naturally.
* Bad, because parameters and errors would be handled twice, and only tests would keep them the same.

### Our own OAuth endpoints

* Good, because we would control everything.
* Bad, because we would write and maintain security protocol code.

### Keycloak

* Good, because it is complete and widely used.
* Bad, because it is a separate server to run, and has no bus. ADR-0051 rejected it too.

## More Information

* [IAM realms](../iam-realms.md)
* [Directory-backed client credentials](../directory-client-credentials.md)
