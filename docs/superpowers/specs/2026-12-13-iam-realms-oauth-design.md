# IAM realms, OAuth and per-service policy

Status: approved, 2026-12-13

Items marked **(call)** were chosen by the author, not agreed in discussion. Check those first.

## Why

The JWT, IAM and policy code works, but it is idiosyncratic and makes poor use of Spring Security. It was shaped by a design in which everything crossed the message bus. Controllers now call service beans directly, so that shape no longer earns its cost.

- IAM has its own endpoints where OAuth 2.1 and OpenID Connect (OIDC) already define them.
- `bus-policy` centralises other services' rules, which breaks their boundaries. Its tests already live in `api-iam`.
- Every token gets the same fixed audiences, whoever the user is.
- User sources are three hard-wired LDAP searches plus a special case for Entra.

## Goals

- IAM is a standard OAuth/OIDC provider for people, apps, scripts and services.
- IAM supports several realms, with one called `default`. Each realm has an ordered chain of user sources.
- Users and groups decide which audiences and scopes a token gets.
- Each service checks its own tokens and owns its own rules. `bus-policy` is deleted.
- HTTP and bus share one shape: the same operations, parameters, JSON and errors, run by the same code.
- Basic auth straight to an endpoint keeps working, behind a switch.
- Tokens stay small however many groups a user has.

## Non-goals

- An admin user interface, or self-service sign-up and password reset.
- Replacing IAC's RoleBindings or its Cryptograph passphrases. IAM never sees `x-chth-iam-passphrase`.
- Adding auth to services that are open by design (ADR-0044).
- A compatibility layer for the old paths.
- Entitlements as a concept separate from scopes and groups.

## What would make this a failure

- The bus and HTTP behave differently for the same request.
- A heavily connected user fails where an ordinary one succeeds.
- A hand-written version of something Spring Security already provides.

## What is wrong in today's code

The build must fix these, not carry them over:

| Where | Problem |
|---|---|
| `KeyService.getSigningKey` / `getVerifyingKey` | Every RS, PS and ES name falls through to an HS256 key. Tests pass because they ask for `RSA256`, an unknown name that happens to reach RSA |
| `KeyService.getKey` | `HS512` builds an HS256 key |
| `KeyService.toPEMString(KeyPair)` | The block labelled `PUBLIC KEY` contains the private key |
| `KeyService`, unknown algorithms | `none`, or any typo, silently signs with RSA |
| `PolicyRoutes.checkTokenClaims` | Never compares the token's audience with the one requested. Every configured role list is empty |
| `IamService.getAuthorisation` | For Entra tokens, only the username comes from AD. Groups come from the token and are null when Entra omits them, which IAC then dereferences |
| `DelegatingAuthenticationManager` | A wrong password in one source falls through to the next |
| `AbstractResourceApi` | Passes a hard-coded `true` for Basic auth. There is no configuration switch |
| `UseOnceToken` | The token can be reused. It lives 10 seconds, plus a 30-second clock allowance |

## Approaches

1. **Spring's authorization server, with the bus feeding into it. Chosen.** A bus message becomes an in-memory request through the same Spring Security chain as HTTP. One set of parsing, rules and errors means the two cannot drift. The cost is a small adapter to maintain.
2. **Spring's authorization server for HTTP, with separate bus handlers.** The bus code reads more naturally, but parameters and errors are handled twice and only tests keep them matching.
3. **Our own OAuth endpoints over `IamService`.** Full control, but it means hand-writing security protocol code, which is the problem being fixed.

Keycloak was ruled out. It is a separate server with no bus, and ADR-0051 already rejected it.

## Realms

Each realm has its own issuer, signing keys, clients, user sources, grants and tokens. Nothing is shared between realms.

- The issuer is `{base-url}/realms/{realm}`, for example `https://host/iam/realms/default`.
- `base-url` is configuration. Both transports set it before the Spring chain runs, so a caller's `Host` header can never change an issuer. **(call)**
- Realms, their sources and external providers are defined in configuration and need a restart to change. **(call)**

Shape of the configuration (exact property names are the builder's):

```yaml
chthonios.service.iam:
  base-url: https://host/iam
  password-for-token: service-accounts   # nobody | service-accounts | everyone
  realms:
    default:
      sources: [file, db, ldap]
      login-with:
        entra:
          issuer-uri: https://login.microsoftonline.com/<tenant>/v2.0
          groups-from: ldap              # ldap | graph | claim
    partners:
      password-for-token: nobody         # a realm can override
      sources: [db]
```

### The user chain

- Sources are tried in order. The first one that **knows the user** decides, and a wrong password stops there.
- A source that is unavailable is an error, not "user not found". Users in earlier sources are unaffected, so a file account can be the way in when LDAP is down.
- `file` holds users, groups, grants and clients in configuration, with hashed passwords.
- `db` holds the same in the IAM database.
- `ldap` keeps the standard, privileged and service-account search bases, as one source that searches all three. A username matching more than one base is an error. **(call)**
- File and DB groups can list users from any source.
- A source marks which of its users are service accounts: a flag in file and DB, the service-account search base in LDAP. Where that base is the same as the people base, as in the development directory, nobody from LDAP is a service account. **(call)**

### External providers

- Any number per realm, using Spring's OAuth2 login. They appear as buttons on the login page and sit beside the chain, because they never hand IAM a password.
- A user is matched on issuer and subject, never on email.
- Services accept only tokens from Chthonios realms. An external provider's token is not accepted directly: the user signs in through IAM and gets a realm token. This replaces `JwtValidationService`. **(call)**

## Grants

A grant gives a user or group an audience and, for that audience, scopes. Grants live in file and DB, and all that match are added together.

- `system:authenticated` can be used as a group and matches every signed-in user, as it does in IAC.
- The caller asks for `scope` and, optionally, `resource` (the audience). The token gets only what was both asked for and granted. If either is omitted, everything granted is included. **(call)**
- If nothing is left, the request is refused.
- A registered client also has its own allowed audiences and scopes, which cap what a user can get through it. **(call)**
- Refreshing a token works the grants out again.

The `default` realm ships with `system:authenticated` granted IAM and IAC, so current users keep the access they have. **(call)**

Scopes for the services in this repository **(call)**:

| Scope | Allows |
|---|---|
| `iam:tokens` | Managing your own personal access tokens |
| `iam:admin` | Managing DB users, groups, grants and clients |
| `iam:groups` | Looking up another user's groups. For services only |
| `iac:read`, `iac:write` | The most a token can do in IAC. RoleBindings still decide within that |

The shipped grant includes all of these except `iam:admin` and `iam:groups`.

## Tokens

Access tokens are JWTs signed with the realm's own key, RS256 by default. They contain:

`iss`, `sub`, `aud`, `azp`, `scope`, `iat`, `nbf`, `exp`, `jti`

- `azp` is the client the token was issued to. For a service account it is the account itself.
- **Groups, email and display name are never in an access token.** They are looked up. Entra itself omits its groups claim above 200 groups.
- IAM holds its realm keys in its own database, encrypted. Old public keys stay published until every token they signed has expired. IAM does not use `api-jwt` for this.
- IAM and the services accept only the realm's configured algorithm. `none` is never accepted as a credential.
- The cached UUID session token is removed. Refresh tokens replace it, with idle and maximum lifetimes. **(call)**

### Looking up groups

One operation, `groups`, on both transports:

- **With the user's own token,** it returns that user's groups.
- **With a service's token** that has `iam:groups`, it takes a `subject`. IAC needs this for event handlers, which act for a user after the original request has ended.

The list is always in the reply body, never in a header, and no group list is put in bus headers either.

- IAM resolves groups from the user's own source and adds file and DB groups.
- Results are cached for about 5 minutes per user.
- If the lookup fails and nothing is cached, access is refused.
- Nested AD groups are followed. Today's lookup sees only direct ones, so **some users may gain access through RoleBindings that name a parent group**. This needs a changelog entry.

For external providers, `groups-from` decides the source:

| Value | For | Notes |
|---|---|---|
| `ldap` | Entra synced with AD. The important case | Needs a stable link from the Entra user to the AD user, such as the on-premises SID. It is a configured pair of claim and LDAP attribute. No match means sign-in is refused |
| `graph` | Cloud-only Entra | IAM calls `transitiveMemberOf` as itself, which needs the `User.Read.All` application permission |
| `claim` | Small OIDC providers | Kept from sign-in. Refused if the provider signals that groups were left out |

## How people and programs get tokens

| Who | Flow |
|---|---|
| Browser, or an app offering "log in with Chthonios" | Authorization code with PKCE |
| CLI | Device code, approved in the browser |
| CI and automation | Personal access token |
| Service account | Directory-backed client credentials |
| A named service acting for a user | Token exchange. Replaces the "trusted" queue |

### The extension: directory-backed client credentials

```
curl -u svc-launch:$PASSWORD -d grant_type=client_credentials \
     https://host/iam/realms/default/oauth2/token
```

The request and reply are standard OAuth, so any OAuth library can send it. What is ours: when the client ID is not a registered client, IAM checks the ID and secret against the realm's user chain.

- `password-for-token` decides who may do this: nobody, service accounts or everyone. The default is service accounts. The development profiles (`standalone` and `in-memory`) set it to everyone.
- The token's subject and `azp` are the account. Audiences and scopes come from its grants.
- No refresh token is issued. The account asks again.
- Registered clients are checked first. If the ID is registered, the user chain is never tried.
- OAuth says to percent-encode the ID and secret in a Basic header, but `curl -u` does not. IAM must accept a directory password containing `%` or `+` from both, and must not turn one wrong password into two failed attempts at the directory where decoding changes nothing. **(call)**

This gets its own page in `docs/`, saying what is standard, what is ours, when to use it, and how to turn it off.

### Token exchange for named services

Today, anything on the trusted queue can get a token for any username without a password. It becomes a standard token exchange request in which the service authenticates as itself and names the user with our own subject token type. Only clients explicitly allowed to do this can, the token lasts 10 seconds as now, and it records which service asked.

### Personal access tokens

PATs keep working, with their digests, names, expiry and revocation. They become a realm resource:

- `GET`, `POST` and `DELETE` under `/realms/{realm}/tokens`, needing `iam:tokens`.
- A PAT is limited to audiences and scopes its owner holds. It can also be limited to some of the owner's groups, as `roles` does today.
- **The group limit must survive the move to lookup.** `groups` called with a PAT returns only the groups that PAT allows, and IAC's events carry the limit with them.
- Existing PATs move to the `default` realm with their audiences and group limits intact, and get that realm's shipped scopes for those audiences. **(call)**
- Services check a PAT through `introspect`, because it is not a JWT.

## API and bus

Under `/realms/{realm}`:

| Operation | HTTP | Bus |
|---|---|---|
| Get a token | `POST /oauth2/token` | `token` |
| Check a token | `POST /oauth2/introspect` | `introspect` |
| Revoke a token | `POST /oauth2/revoke` | `revoke` |
| Who is this? | `GET /userinfo` | `userinfo` |
| Groups | `GET /groups` | `groups` |
| Public keys | `GET /oauth2/jwks` | `jwks` |
| Discovery | `GET /.well-known/openid-configuration` | `discovery` |
| PATs | `GET`, `POST`, `DELETE /tokens` | `tokens.list`, `tokens.issue`, `tokens.revoke` |
| Administration | REST under `/admin` | `admin.*`, one per HTTP operation |

Login, consent and device approval pages are HTTP only, because they need a browser.

A bus message carries the operation, the realm (default `default`), the same parameters as the HTTP request, and the caller's credentials. The reply carries the HTTP status and the same JSON body, including OAuth's `error` and `error_description`.

- The adapter builds an in-memory request and runs it through IAM's Spring Security chain and controllers, then turns the response into a reply. It makes no network call and must not use Spring's test classes.
- It must leave no security context or thread-local state behind on the consumer thread.
- It accepts only the operations in the table, never an arbitrary path.
- The existing `POST /exchange/…` message endpoints and the cluster passphrase are transport and stay as they are.
- `core`'s SDK classes (`Authentication`, `UseOnceToken`) and `Iam` become thin clients for these operations. `Policy` is deleted.

## How services check tokens

`core-api` provides shared support built on Spring's resource server. It offers checking only, with no knowledge of any service's rules. Each service supplies its own audience, scopes and rules.

- JWTs are checked locally with the realm's public keys, fetched from IAM over whichever transport is configured and cached.
- Signature, algorithm, issuer, expiry **and audience** are all checked. A service lists the realms it trusts.
- PATs are checked with `introspect` and cached briefly (about a minute). **(call)**
- The bus path of a service uses the same checker as its HTTP path.

A service that calls IAM as itself, for `introspect` or another user's groups, is a registered client in the realm's file configuration. The development profiles ship one for IAC. **(call)**

In this repository that means IAC and IAM. IAC's internal queue route checks the token itself instead of forwarding to the policy gateway. Anonymous and passphrase callers reach RoleBindings exactly as now. Groups are looked up only when a matching RoleBinding names a directory group.

### Basic auth straight to an endpoint

1. Someone opens an endpoint in a browser, or uses `curl -u`. If the resource needs a login, the service replies with a Basic challenge.
2. The service swaps the credentials with IAM, using the extension above, for a 10-second token limited to its own audience.
3. The request carries on as that user.

- Built on Spring's `httpBasic` in `core-api`, so the user and message gateways can adopt it.
- Each service has a switch. It is off by default and on in `standalone` and `in-memory`. It is off elsewhere because browsers resend Basic credentials automatically, which lets another site make requests as that user.
- It also needs `password-for-token` to allow that user.
- The token stays inside the service and is never returned to the caller. This keeps the spirit of "one time" without tracking each use.
- With the switch off, no Basic challenge is sent.

## The JWT service

`api-jwt` stays an open, general-purpose tool:

| Now | Becomes |
|---|---|
| `GET /jwt/signed/token` | `POST /jwt/issue` |
| `GET /jwt/signed/claims` | `POST /jwt/verify` |
| `GET /jwt/issuer/keys` and `keys.pem` | `POST /jwt/keys`, with PEM chosen by `Accept` **(call)** |

- Passphrases move out of query strings and into the body.
- Every listed algorithm uses a real key of its own type. An unknown name is a 400 error.
- `none` is supported for issuing and verifying, only when asked for by name. A verify request for any other algorithm rejects an unsigned token.
- `keys` returns a private key only for a caller who gives the issuer's passphrase and asks for it. The default is public keys. For HS algorithms there is no public key, so the default is an error.
- Bus operations are renamed to match: `issue`, `verify`, `keys`.
- Tokens issued under RS, PS, ES or HS512 names before this change stop verifying, because they were really HS256. This needs a changelog entry.

## Stages

Each stage gets its own plan, and leaves the build passing and the system usable.

1. **JWT service.** Keys, `none` and paths. IAM keeps using it with HS256 until stage 2.
2. **IAM core.** Realms, the chain, grants, keys, token operations, groups, PATs, administration and the bus adapter. The old `/auth/*` paths and `bus-policy` stay until stage 3 so IAC keeps working. They are the only overlap.
3. **Services.** Shared checking in `core-api`, IAC and IAM moved onto it, and the Basic switch. Then `bus-policy`, `Policy`, the old `/auth/*` paths and the trusted queue are deleted.
4. **People signing in.** Login and consent pages, the CLI device flow (replacing the CLI's `login`), external providers and `groups-from`.

Entra tokens stop being accepted directly at stage 3, and Entra sign-in arrives at stage 4. **Do not release stage 3 without stage 4 anywhere Entra is in use.**

## Testing

- One contract suite runs every shared operation over HTTP and over the bus and compares status and body, including errors.
- JWT tests use the real algorithm names and check the token header and key type, and that no private key appears in public output.
- Chain tests: order, a wrong password stopping the chain, an unavailable source, and the same username in two sources.
- A user with several thousand groups can sign in, call IAC and match a RoleBinding.
- A PAT limited to one group gets no other group's access, including in IAC event handlers.
- A token for one audience is refused by a service with another. Tokens from another realm are refused.
- Each value of `password-for-token`, and the Basic switch on and off.

## Decision records

New records supersede ADR-0050, ADR-0051 and ADR-0052. ADR-0046 is amended: services still check JWTs without a network call, but group rules and PATs need IAM. The README's token section and the changelog are updated in the stage that changes them.

## Left to the builder

Property and class names, table layout, the adapter's internals, cache implementation, page styling, and the order of work within a stage.
