package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Checks a bearer token against the current realm and rejects conflicting application audiences.
 * Endpoints that disclose more than the caller's own details must also require their audience and scope.
 *
 * @since 1.0.0
 */
class RealmTokens implements AuthenticationManager {

    private final RealmKeys keys;
    private final PatService pats;
    private final TargetPolicy targets;

    private final Clock clock;

    RealmTokens(RealmKeys keys, PatService pats, TargetPolicy targets, Clock clock) {
        this.clock = clock;
        this.targets = targets;
        this.keys = keys;
        this.pats = pats;
    }

    /**
     * @param authentication the bearer token as it was sent
     * @return an authentication whose principal is the {@link Caller}, without the token
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the token's key, or the personal
     *                                                                 access token, could not be looked up
     */
    @Override
    public Authentication authenticate(Authentication authentication) {
        String token = ((BearerTokenAuthenticationToken) authentication).getToken();
        Realm realm = RealmContext.current();
        if (PatService.isPat(token)) {
            Caller owner = pats.check(realm, token).orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
            return new PreAuthenticatedAuthenticationToken(owner, null, List.of());
        }
        Jwt jwt = verifiedJwt(token).orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
        String[] scopes = StringUtils.tokenizeToStringArray(jwt.getClaimAsString(OAuth2ParameterNames.SCOPE), " ");
        Long deadline = jwt.getClaim(AccessTokenClaims.EVIDENCE_EXP);
        Caller caller = new Caller(realm, jwt.getSubject(), RealmClients.isClient(jwt.getSubject()),
                Set.copyOf(jwt.getAudience()), Set.copyOf(Arrays.asList(scopes)), null, null, actor(jwt),
                jwt.getClaim(AccessTokenClaims.EVIDENCE_ID), deadline == null ? null : Instant.ofEpochSecond(deadline));
        var result = new PreAuthenticatedAuthenticationToken(caller, null, List.of());
        if (jwt.hasClaim("token_use")) {
            result.setDetails(InteractiveTokens.class);
        }
        return result;
    }

    /**
     * Returns a verified access token of the current realm. Returns empty when it is invalid or is not an access
     * token.
     */
    Optional<Jwt> verifiedJwt(String token) {
        try {
            Jwt jwt = keys.decoder(RealmContext.current()).decode(token);
            if (!validEvidence(jwt) || jwt.hasClaim("token_use") && !"access".equals(jwt.getClaims().get("token_use"))
                    || jwt.getAudience() == null || jwt.getAudience().isEmpty()
                    || targets.ambiguous(Set.copyOf(jwt.getAudience()))) {
                return Optional.empty();
            }
            return Optional.of(jwt);
        } catch (JwtException e) {
            return Optional.empty();
        }
    }

    private boolean validEvidence(Jwt jwt) {
        if (!jwt.hasClaim(AccessTokenClaims.EVIDENCE_ID) && !jwt.hasClaim(AccessTokenClaims.EVIDENCE_EXP)) {
            return true;
        }
        return jwt.getClaims().get(AccessTokenClaims.EVIDENCE_ID) instanceof String id && !id.isBlank()
                && jwt.getClaims().get(AccessTokenClaims.EVIDENCE_EXP) instanceof Long deadline
                && deadline > clock.instant().getEpochSecond() && deadline <= Instant.MAX.getEpochSecond()
                && !RealmClients.isClient(jwt.getSubject());
    }

    private static String actor(Jwt jwt) {
        return switch (jwt.getClaims().get(AccessTokenClaims.ACTOR)) {
            case null -> null;
            case Map<?, ?> actor -> String.valueOf(actor.get(JwtClaimNames.SUB));
            default -> throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
        };
    }
}
