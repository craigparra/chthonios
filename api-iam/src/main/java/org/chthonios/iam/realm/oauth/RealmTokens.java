package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a bearer token, with the current realm's keys or as a personal access token, and says whose it is. Any
 * audience will do here, so an endpoint that tells callers about more than themselves must check the audience and scope
 * it needs.
 *
 * @since 1.0.0
 */
class RealmTokens implements AuthenticationManager {

    private final RealmKeys keys;
    private final PatService pats;

    RealmTokens(RealmKeys keys, PatService pats) {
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
        Caller caller = caller(((BearerTokenAuthenticationToken) authentication).getToken());
        return new PreAuthenticatedAuthenticationToken(caller, null, List.of());
    }

    private Caller caller(String token) {
        Realm realm = RealmContext.current();
        if (PatService.isPat(token)) {
            return pats.check(realm, token).orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
        }
        Jwt jwt;
        try {
            jwt = keys.decoder(realm).decode(token);
        } catch (JwtException e) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
        }
        String[] scopes = StringUtils.tokenizeToStringArray(jwt.getClaimAsString(OAuth2ParameterNames.SCOPE), " ");
        return new Caller(realm, jwt.getSubject(), RealmClients.isClient(jwt.getSubject()),
                Set.copyOf(jwt.getAudience()), Set.copyOf(Arrays.asList(scopes)), null, null, actor(jwt));
    }

    private static String actor(Jwt jwt) {
        return switch (jwt.getClaims().get(AccessTokenClaims.ACTOR)) {
            case null -> null;
            case Map<?, ?> actor -> String.valueOf(actor.get(JwtClaimNames.SUB));
            default -> throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
        };
    }
}
