package org.chthonios.core.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jwt.JWTParser;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks bearer tokens for a service over HTTP and the bus. A service applies its own scope and access rules
 * to the returned identity.
 *
 * @since 1.0.0
 */
public class TokenChecker implements AuthenticationManager {

    private final Iam iam;
    private final TrustedRealms realms;
    private final String audience;
    private final Set<String> allowedCompanions;
    private final String basic;
    private final Clock clock;
    private final Map<String, RealmJwts> issuers = new HashMap<>();
    private final Cache<String, AuthenticationDetails> pats;

    /**
     * @param iam          the bus client for public keys and PAT introspection
     * @param realms       IAM's base URL and the realms the service trusts
     * @param audience     the only audience permitted on the token
     * @param clientId     the service's own client ID
     * @param clientSecret its secret for introspection
     */
    public TokenChecker(Iam iam, TrustedRealms realms, String audience, String clientId, String clientSecret) {
        this(iam, realms, audience, clientId, clientSecret, Set.of());
    }

    /**
     * @param iam               the bus client for public keys and PAT introspection
     * @param realms            IAM's base URL and the realms the service trusts
     * @param audience          the audience every token must include
     * @param clientId          the service's own client ID
     * @param clientSecret      its secret for introspection
     * @param allowedCompanions other audiences that may accompany the required audience
     */
    public TokenChecker(Iam iam, TrustedRealms realms, String audience, String clientId, String clientSecret,
                        Set<String> allowedCompanions) {
        this(iam, realms, audience, clientId, clientSecret, allowedCompanions, Clock.systemUTC(), Ticker.systemTicker());
    }

    TokenChecker(Iam iam, TrustedRealms realms, String audience, String clientId, String clientSecret,
                 Set<String> allowedCompanions, Clock clock, Ticker ticker) {
        this.iam = iam;
        this.realms = realms;
        this.audience = audience;
        this.allowedCompanions = Set.copyOf(allowedCompanions);
        this.basic = Iam.basic(clientId, clientSecret);
        this.clock = clock;
        for (String realm : realms.names()) {
            String issuer = realms.baseUrl() + "/realms/" + realm;
            issuers.put(issuer, new RealmJwts(iam, realm, issuer, clock));
        }
        pats = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1))
                .ticker(ticker).build();
    }

    /** Checks the bearer token and returns its details as the principal, without the credential. */
    @Override
    public Authentication authenticate(Authentication authentication) {
        try {
            var bearer = (BearerTokenAuthenticationToken) authentication;
            return new PreAuthenticatedAuthenticationToken(check(bearer.getToken()), null, List.of());
        } catch (InvalidCredentialException e) {
            throw new InvalidBearerTokenException("Invalid bearer token");
        } catch (UnauthorisedAccessException e) {
            throw new AccessDeniedException("Token does not grant this audience");
        } catch (ServiceUnavailableException e) {
            throw new AuthenticationServiceException("IAM unavailable");
        }
    }

    /**
     * @param token a JWT or personal access token, without the Bearer prefix
     * @return the checked identity and its grants
     * @throws InvalidCredentialException  for an invalid or expired token
     * @throws UnauthorisedAccessException for a missing required audience or a forbidden extra audience
     * @throws ServiceUnavailableException when the check needs IAM and IAM cannot answer
     */
    public AuthenticationDetails check(String token)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        if (token == null || token.isBlank()) {
            throw new InvalidCredentialException();
        }
        return token.startsWith("pat-") ? pat(token) : requireAudience(jwt(token));
    }

    private AuthenticationDetails requireAudience(AuthenticationDetails details) throws UnauthorisedAccessException {
        if (!details.audience().contains(audience) || details.audience().stream()
                .anyMatch(other -> !audience.equals(other) && !allowedCompanions.contains(other))) {
            throw new UnauthorisedAccessException();
        }
        return details;
    }

    private AuthenticationDetails jwt(String token) throws InvalidCredentialException, ServiceUnavailableException {
        try {
            // The unverified issuer can only select a fixed, trusted decoder. That decoder verifies it again.
            var realm = issuers.get(JWTParser.parse(token).getJWTClaimsSet().getIssuer());
            if (realm == null) {
                throw new InvalidCredentialException();
            }
            Jwt jwt = realm.decode(token);
            if (!StringUtils.hasText(jwt.getSubject()) || jwt.hasClaim("token_use")
                    && !"access".equals(jwt.getClaims().get("token_use"))) {
                throw new InvalidCredentialException();
            }
            Long deadline = jwt.getClaim("evidence_exp");
            if (deadline != null && deadline <= clock.instant().getEpochSecond()) {
                throw new InvalidCredentialException();
            }
            return new AuthenticationDetails(realm.realm(), jwt.getSubject(), jwt.getAudience(),
                    scopes(jwt.getClaim("scope")), null, List.of(), jwt.getExpiresAt().toEpochMilli(),
                    jwt.getClaim("evidence_id"), deadline);
        } catch (JwtException e) {
            if (e.getCause() instanceof KeySourceException) {
                throw new ServiceUnavailableException();
            }
            throw new InvalidCredentialException();
        } catch (RuntimeException | ParseException e) {
            // Parsing and claim conversion failures may include untrusted input.
            throw new InvalidCredentialException();
        }
    }

    private AuthenticationDetails pat(String token)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        String digest = digest(token);
        AuthenticationDetails cached = pats.getIfPresent(digest);
        if (cached != null) {
            if (expired(cached)) {
                throw new InvalidCredentialException();
            }
            return requireAudience(cached);
        }
        boolean unavailable = false;
        for (String realm : realms.names()) {
            AuthenticationDetails details;
            try {
                details = introspect(realm, token);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ServiceUnavailableException();
            } catch (Exception e) {
                unavailable = true;
                continue;
            }
            if (details != null) {
                if (expired(details)) {
                    throw new InvalidCredentialException();
                }
                pats.put(digest, requireAudience(details));
                return details;
            }
        }
        if (unavailable) {
            throw new ServiceUnavailableException();
        }
        throw new InvalidCredentialException();
    }

    private boolean expired(AuthenticationDetails details) {
        return details.expires() <= clock.millis()
                || details.evidenceExp() != null && details.evidenceExp() <= clock.instant().getEpochSecond();
    }

    // Only an explicit active=false is a negative answer. A malformed reply is a failed lookup.
    private AuthenticationDetails introspect(String realm, String token) throws Exception {
        Iam.Reply reply = iam.call(realm, "introspect", basic, Map.of("token", token));
        JsonNode body = reply.body();
        if (reply.status() != 200 || body == null || !body.path("active").isBoolean()) {
            throw new ServiceUnavailableException();
        }
        if (!body.get("active").booleanValue()) {
            return null;
        }
        JsonNode exp = body.path("exp");
        if (!exp.isIntegralNumber() || !exp.canConvertToLong()
                || (body.has("scope") && !body.get("scope").isString())) {
            throw new ServiceUnavailableException();
        }
        JsonNode aud = body.path("aud");
        List<String> audiences = aud.isString() ? List.of(text(aud)) : strings(aud);
        List<String> limit = body.has("group_limit") ? strings(body.get("group_limit")) : null;
        String scope = body.has("scope") ? body.get("scope").stringValue() : null;
        JsonNode deadline = body.get("evidence_exp");
        if (deadline != null && (!deadline.isIntegralNumber() || !deadline.canConvertToLong())) {
            throw new ServiceUnavailableException();
        }
        long expires = deadline == null ? exp.longValue() : Math.min(exp.longValue(), deadline.longValue());
        return new AuthenticationDetails(realm, text(body.path("sub")), audiences, scopes(scope), limit,
                List.of(), Math.multiplyExact(expires, 1000),
                body.has("evidence_id") ? text(body.get("evidence_id")) : null,
                deadline == null ? null : deadline.longValue());
    }

    private static List<String> scopes(String scope) {
        return List.of(StringUtils.tokenizeToStringArray(scope, " "));
    }

    private static List<String> strings(JsonNode node) throws ServiceUnavailableException {
        if (!node.isArray()) {
            throw new ServiceUnavailableException();
        }
        List<String> strings = new ArrayList<>();
        for (JsonNode item : node) {
            strings.add(text(item));
        }
        return strings;
    }

    private static String text(JsonNode node) throws ServiceUnavailableException {
        if (!node.isString() || node.stringValue().isBlank()) {
            throw new ServiceUnavailableException();
        }
        return node.stringValue();
    }

    private static String digest(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
