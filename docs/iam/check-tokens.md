# Check tokens in your service

Use the shared checker in a Chthonios service. Any other service can make the same checks itself.

## In a Chthonios service

For a Spring MVC service using Chthonios's bus, include `core-api` and add `spring-boot-starter-security` to
the service module. Make sure the application scans `org.chthonios.core.sdk` for `Iam` and has the
[realm queue](reference.md#use-the-bus) configured. Leave services designed for open access unchanged.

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

For group rules, follow [IAC's configuration](../../api-iac/src/main/java/org/chthonios/iac/conf/IacSecurity.java)
to create `ServiceToken` and `GroupLookup` for your own client. Call `groups(caller)` only when needed.

## In any other service

An access token is a JWT. This is what one for `chthonios` holds:

```json
{
  "iss": "http://localhost:8080/iam/realms/default",
  "sub": "chthonios",
  "azp": "chthonios",
  "aud": ["https://service-iac-v1.dev.chthonios.org", "https://service-iam-v1.dev.chthonios.org", "https://service-user-v1.dev.chthonios.org"],
  "scope": "iac:read iac:write iam:tokens user:self",
  "iat": 1797200000, "nbf": 1797200000, "exp": 1797201800,
  "jti": "0b9e6d3c-5f0e-4f0e-9d5b-2f6b8f5f7a11"
}
```

1. Check the signature with the keys from `GET /oauth2/jwks`, and accept only the realm's algorithm.
2. Check `iss`, `exp` and every entry in `aud`. Require your audience and reject unapproved companions.
   IAC permits only IAM alongside its own audience. Reject ID tokens as service credentials.
3. **Check `scope` too.** A token can carry your audience and no scopes at all.
4. For group rules, [look up the subject as a service](#look-up-groups) and apply any PAT limit.
   When the verified credential includes `evidence_id` and `evidence_exp`, pass `evidence_id`
   with the subject, verify the echoed ID and reject expired evidence even on cache hits.
   A missing or mismatched reference must never trigger a password-source lookup.

A PAT starts with `pat-` and is not a JWT. Send it to `/oauth2/introspect` as a client, then check `active`, `aud` and
`scope` in the reply. Any authenticated confidential client may do this for PATs and access tokens. This uses the
shell from [Try it](index.md#try-it):

```sh
printf %s "$TOKEN" | curl -fsS -u iac --data-urlencode token@- $REALM/oauth2/introspect
```

For a PAT with a group limit, introspection also returns `group_limit`. If you look up groups as a service, count only
the user's current groups that are in this list. Compare the names without regard to capitals. An empty list allows no
groups. An absent field means there is no limit. This applies to PATs made before realms too.

**A locally checked access token can retain its scopes until expiry**, even if its user or
client is deleted or loses a grant. External credentials are also bounded by evidence expiry.

## Look up groups

Use a client with IAM's audience and `iam:groups`.

```sh
SERVICE=$(curl -fsS -u iac -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
bearer "$SERVICE" "$REALM/groups?subject=chthonios"
```

If `groups` returns 404, check the `error` field before using the result. Only `user_not_found` means the user has no
groups to count. Any other 404 can mean the realm or endpoint is missing. If access depends on those groups, refuse
the request with 503 and leave the result out of the cache.
