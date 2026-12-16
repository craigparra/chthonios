# Service authentication

IAC checks [IAM realm tokens](iam-realms.md) on HTTP requests and bus messages. A token must come from a trusted
realm, name IAC as an audience and grant a scope for the operation. IAC applies
[RoleBindings](#scopes-and-rolebindings) to resource access.

## Try it

Start the [in-memory server](iam-realms.md#try-it). In Bash, request a read-only token and list the namespaces.
Enter the development password when curl prompts. The examples use `jq`.
The pipe keeps the token out of curl's arguments.

```sh
BASE=http://localhost:8080
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials -d scope=iac:read \
  -d resource=https://service-iac-v1.dev.chthonios.org \
  "$BASE/iam/realms/default/oauth2/token" | jq -er .access_token)
printf 'Authorization: Bearer %s\n' "$TOKEN" | curl -fsS -H @- "$BASE/iac/kinds/Namespace"
```

A [personal access token](iam-realms.md#personal-access-tokens) (PAT) goes in the same header. On the internal IAC
queue put just the token in `x-chth-iam-token`. On HTTP, `x-chth-iam-token` takes precedence over a bearer token
in `Authorization` and over Basic credentials when Basic sign-in is enabled. When it is disabled, Basic credentials
give a 401 even with a valid `x-chth-iam-token`. Use only one header. Protect the transport and keep credentials
out of URLs, logs and command arguments.

## Configure IAC

Set these properties under `chthonios.service.iac`.

| Property | Default | Purpose |
| --- | --- | --- |
| `audience` | `https://service-iac-v1.dev.chthonios.org` | Must match the audience in the realm's grants |
| `realms` | `default` | Comma-separated trusted realms in lookup order, for example `default,partners` |
| `client.id` | Required | IAC's own client in each trusted realm |
| `client.secret` | Required | Its secret, supplied from your secret store |
| `basic-auth` | `false` | Offer [HTTP Basic sign-in](#basic-sign-in) |
| `interactive-auth` | `true` | Allow browser login for eligible resource navigations |
| `application-id` | `iac` | Logical application shared by replicas |
| `base-url` | Derived from the common base or IAM origin | Public IAC root including its path |

Set `chthonios.service.iam.base-url` to the same public URL on IAC and IAM, including IAM's path and no trailing slash.
IAC constructs the exact issuer for each realm by appending `/realms/{name}`. It refuses an empty list, duplicates
and the reserved names `client` and `system`.

**IAC will not start without a client ID and secret.** Register the same ID and secret in each trusted realm.
Give it IAM's audience (`chthonios.service.iam.audience`) and `iam:groups` so it can look up memberships.
Any registered confidential client can check PATs. Leave `acts-for-users` off for IAC.

For example, add this entry to IAM's `chthonios.service.iam.realms.default.clients` list. Preserve other entries
when replacing a list. Use `htpasswd -nBC 10 iac` and replace `<hash>` with everything after the colon.
Set `CHTHONIOS_SERVICE_IAC_CLIENT_ID=iac` and supply the **original secret** to IAC through
`CHTHONIOS_SERVICE_IAC_CLIENT_SECRET`. Only IAM takes the hash.

```yaml
- id: iac
  secret: "{bcrypt}<hash>"
  audiences: [https://service-iam-v1.dev.chthonios.org]
  scopes: [iam:groups]
```

The local development profiles `standalone`, `in-memory`, `compose` and `ide-to-compose` set up this client with
a published secret, enable Basic and allow everyone to exchange a password for a token. Keep these servers private.

## Browser requests

An anonymous HTML navigation to a protected resource can start [interactive login](iam-interactive-login.md).
Public access stays public. A machine-only or Cryptograph-only rule cannot initiate human login.
A mixed rule can offer login when the caller supplied no credential. Explicit credentials take
precedence, including a bad bearer or passphrase. There is no retry with cookies or another identity.
API requests, previews, writes and messages retain their existing authentication requirements.

IAC checks each browser handle with IAM, then verifies a local request JWT lasting at most ten seconds.
It requires its own audience and permits only IAM as an additional audience. This check applies to
cached results too. The default `TokenChecker` constructor rejects all additional audiences.
Configure companions explicitly only for services that need them.

## Scopes and RoleBindings

| IAC verb | Scope required on the token |
| --- | --- |
| `get`, `list` | `iac:read` or `iac:write` |
| Every other verb, including custom verbs | `iac:write` |

The scope check runs even when no RoleBinding covers the resource or a list is empty. A scope alone cannot override
a RoleBinding. A request without a token still reaches the rules for anonymous callers and Cryptograph passphrases.
An invalid token fails the request.

Write previews (`dryRun`) require `iac:write` on a token. An update preview checks the existing resource's
RoleBindings. Previews of a new resource, a single-resource delete or a patch skip the controller's RoleBinding
check. They return only the supplied data, without exposing the stored resource or saving changes.

A Role rule names the resources it protects. A RoleBinding names the principals that receive access.
For example, this rule covers custom `User` resources in `customers.example`.

```yaml
rules:
  - apiGroups: [customers.example]
    resources: [User]
    verbs: [get]
```

The corresponding binding can grant access to an IAM user in the `partners` realm.

```yaml
subjects:
  - apiGroup: rbac.chthonios.org
    kind: User
    name: partners:bob
```

The built-in `rbac.chthonios.org/v1` resources are `Role` and `RoleBinding`. In a binding,
`User` and `Group` identify IAM principals and require `apiGroup: rbac.chthonios.org`.
A `Cryptograph` subject requires `apiGroup: iac.chthonios.org`. IAC rejects invalid subjects
when a binding is created. Invalid subjects in stored bindings grant no access, and the
binding's rules still apply.

IAC checks the caller's realm and subject directly for a user match. When a rule needs
group membership, IAC looks it up through IAM and applies any group limit on the token.
IAM resolves memberships across the realm's configured sources. A token's group limit
alone cannot establish membership.

A custom `User` or `Group` stores application data in the IAC database. Creating one cannot
establish an IAM identity or membership. A rule with `apiGroups: ["*"]` covers all API groups
that define the requested kind. When several groups define it, supply the full `apiVersion`,
such as `customers.example/v1`. An ambiguous request without a version returns HTTP 400.

Use these names in RoleBinding subjects. The prefix prevents a user in another realm inheriting a local user's access.

| Kind | In `default` | In `partners` |
| --- | --- | --- |
| User | `bob` | `partners:bob` |
| User for a registered client | `client:builder` | `partners:client:builder` |
| Group | `Ops` | `partners:Ops` |

Match registered client subjects exactly, including capitals. IAC compares usernames and group names in lowercase
using the same locale-independent rules as IAM's membership checks. In `default`, IAC ignores group names
containing `:` because a name like `partners:Ops` identifies a group in another realm. Before upgrading, rename
any such local group in its source, update its RoleBindings and grants, and replace any PAT limited to the old name.

`system:authenticated` matches authenticated callers from **every trusted realm**. Review those bindings before
adding a realm. `system:unauthenticated` matches callers without a token. Directory groups inside other groups
count too, so a binding to a parent group can give access to more people.

IAC checks direct matches first, including a matching user or passphrase. Only if it still needs a group does it
ask IAM, using its own service token, the caller's subject and any verified membership evidence
reference. Keep that reference with the identity on trusted events. Never substitute another
sign-in's groups for the same subject. Both caches respect the evidence deadline. Clients have no groups.
For a PAT, IAC intersects the answer with the PAT's `group_limit` after reading the cache. An empty limit allows no groups. An absent limit
allows all current memberships. A named group only counts if the owner still belongs to it.

### Events and custom advice

HTTP and the internal queue ignore caller-supplied `x-chth-iam-auth-*` identity headers. Keep the privileged
IAC queue and event producers restricted to trusted code. Trusted events carry the checked identity, scopes
and any PAT limit. Handlers look up current memberships when they need them. When reading an older event, IAC
treats its former roles as a limit on current groups in `default`.

External advice receives no group names. A restricted PAT has an **empty** group limit there, even if the original
limit named a group. Do not grant group access on that basis. If an integration needs groups, use its own
`iam:groups` client and apply the limit it received. Remove dependencies on `x-chth-iam-auth-roles` and on
populated `roles` in authentication details.

## Basic sign-in

Basic sends a reusable password on every request. Browsers can remember and resend it. IAC therefore defaults
to no Basic challenge and returns 401 if sent Basic credentials while disabled. Prefer a short-lived bearer token
or a limited PAT. Use HTTPS outside a local test.

To enable Basic, set `chthonios.service.iac.basic-auth=true`. For a user, IAM must also allow
[password exchange](directory-client-credentials.md#turn-it-on-or-off) in the **first** trusted realm.
IAC asks that realm for a 10-second token for its audience, then checks it like any other token. There is no
fallback to another realm. For a directory user each request costs a password check and a directory sign-in.

The CLI HTTP endpoint has a separate switch, `chthonios.service.cli.basic-auth`, with the same defaults.
It exchanges Basic credentials with the first realm in `chthonios.service.iac.realms` and forwards the token
to IAC. Set the audience and realm list consistently on both services.

```sh
curl -fsS -u chthonios http://localhost:8080/iac/kinds/Namespace
```

## When IAM is down

IAC checks a JWT locally with public keys fetched from the realm over the bus. It verifies the key ID, signature,
algorithm, issuer, time bounds (including a required expiry), subject and audience. It accepts RSA and elliptic
curve signatures matching the published algorithm. It refuses unsigned and HMAC tokens. A PAT is opaque, so
IAC asks the trusted realms in order to introspect it until one confirms it is active.

| Check | What happens during an outage | When a change takes effect |
| --- | --- | --- |
| JWT | A known key still works for a direct user rule. A required key that cannot be fetched gives 503. | IAC refreshes keys on use after 1 minute and can refresh early for an unknown key ID. IAM can publish a deleted key for **about 1 minute**. IAC can accept it for **another minute**, or **up to 1 hour from IAC's last successful fetch** if IAM is down. Token expiry still applies. |
| PAT | An active result cached by token digest still works until cache or token expiry. A required introspection that cannot complete gives 503. | Revocation can take **1 minute** to reach IAC. |
| Group | A cached membership still counts. If a binding needs a lookup and it fails, IAC returns 503. Only a confirmed `404 user_not_found` for a lookup without external evidence counts as no groups. | With IAM's default 5 minutes and IAC's 1 minute, a lost group can count for **6 minutes**. |
| Browser handle | An unavailable resolver gives 503. | Sign-out revokes the handle. The next eligible read clears a stale cookie. |
| Basic | Each request needs IAM. Failure to reach it gives 503. | Each request signs in again. |

A rejected credential gives 401. A valid token with the wrong audience or insufficient access gives 403.
A JWT keeps its issued scopes even after a grant changes or the user leaves, until expiry (normally 30 minutes).
Group checks for RoleBindings still use current memberships subject to the caches above.

## Add token checks to a service

For a Spring MVC service using Chthonios's bus, include `core-api` and add `spring-boot-starter-security` to
the service module. Make sure the application scans `org.chthonios.core.sdk` for `Iam` and has the
[realm queue](iam-realms.md#use-the-bus) configured. Leave services designed for open access unchanged.

This example protects a reports endpoint. Register the reports client in `default` for PAT introspection,
set `reports.client.id` and `reports.client.secret`, and give readers a grant for
`https://reports.example.org` with `reports:read`. Put this code in a package your application scans.

```java
import java.util.List;

import org.chthonios.core.auth.ServiceChains;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

record ReportTokens(TokenChecker checker) {}

@Configuration(proxyBeanMethods = false)
class ReportSecurity {
    @Bean
    ReportTokens reportTokens(Iam iam, @Value("${chthonios.service.iam.base-url}") String base,
                              @Value("${reports.client.id}") String id,
                              @Value("${reports.client.secret}") String secret) {
        var realms = new TrustedRealms(base, List.of("default"));
        return new ReportTokens(new TokenChecker(iam, realms, "https://reports.example.org", id, secret));
    }

    @Bean
    @Order(2)
    SecurityFilterChain reportChain(HttpSecurity http, ReportTokens tokens)
            throws Exception {
        return ServiceChains.build(http, "/reports", tokens.checker(), null);
    }
}

@RestController
class Reports {
    @GetMapping("/reports/reader")
    String reader(@AuthenticationPrincipal AuthenticationDetails caller) {
        if (caller == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (!caller.has("reports:read")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return caller.name();
    }
}
```

**The chain checks supplied credentials and allows anonymous requests through.** Each protected operation must
require a caller and check scopes, as `reader` does. Use a distinct path for each service on a shared server,
with IAM's realm chain first. A blank path matches the whole server. The last argument disables Basic when null.

The `ReportTokens` wrapper keeps the service's checker out of Spring's global `AuthenticationManager` selection
when several services share a JVM. Inject `ReportTokens` in the bus handler too. Remove any supplied identity
headers, take the bare token out of the message and pass `tokens.checker().check(token)` to the same `reader` method.
Map `InvalidCredentialException` to 401, `UnauthorisedAccessException` to 403 and `ServiceUnavailableException`
to 503. Strip credentials and identity headers on both success and failure.

For group rules, follow [IAC's configuration](../api-iac/src/main/java/org/chthonios/iac/conf/IacSecurity.java)
to create `ServiceToken` and `GroupLookup` for your own client. Call `groups(caller)` only when needed.
