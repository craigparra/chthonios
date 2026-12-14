package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.pat.PatService.ActivePat;
import org.chthonios.iam.realm.web.Caller;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;

import java.util.HashMap;
import java.util.Map;

/**
 * Stands in for Spring's store of issued tokens. Access tokens are not stored: one is found by checking its signature
 * with the current realm's keys. A personal access token is found by asking {@link PatService}.
 *
 * @since 1.0.0
 */
class StatelessAuthorizations implements OAuth2AuthorizationService {

    private final RealmTokens bearers;
    private final RealmClients clients;
    private final PatService pats;

    StatelessAuthorizations(RealmTokens bearers, RealmClients clients, PatService pats) {
        this.bearers = bearers;
        this.clients = clients;
        this.pats = pats;
    }

    /**
     * @param token     the token
     * @param tokenType ignored, because a token's type is clear from the token
     * @return the token with its own claims, or null when it is not a valid token of the current realm
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when it, or its key, could not be looked up
     */
    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        if (PatService.isPat(token)) {
            return pats.find(RealmContext.current(), token).map(pat -> authorization(token, pat)).orElse(null);
        }
        Jwt jwt = bearers.verifiedJwt(token).orElse(null);
        if (jwt == null) {
            return null;
        }
        // The decoder has checked the times, allowing for clocks that differ. Spring would check this one again
        // without allowing for that, and call a token another instance has just made inactive.
        Map<String, Object> claims = new HashMap<>(jwt.getClaims());
        claims.remove(JwtClaimNames.NBF);
        OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token,
                jwt.getIssuedAt(), jwt.getExpiresAt());
        return authorization(jwt.getClaimAsString(AccessTokenClaims.AUTHORIZED_PARTY), jwt.getSubject(), accessToken, claims);
    }

    private OAuth2Authorization authorization(String token, ActivePat pat) {
        Caller owner = pat.caller();
        Map<String, Object> claims = new HashMap<>(Map.of(OAuth2TokenIntrospectionClaimNames.SUB, owner.subject(),
                OAuth2TokenIntrospectionClaimNames.AUD, owner.audiences().stream().sorted().toList()));
        if (!owner.scopes().isEmpty()) {
            claims.put(OAuth2TokenIntrospectionClaimNames.SCOPE, owner.scopes().stream().sorted().toList());
        }
        if (owner.evidenceId() != null) {
            claims.put(AccessTokenClaims.EVIDENCE_ID, owner.evidenceId());
            claims.put(AccessTokenClaims.EVIDENCE_EXP, owner.evidenceExpiresAt().getEpochSecond());
        }
        if (owner.groupLimit() != null) {
            claims.put("group_limit", owner.groupLimit().stream().sorted().toList());
        }
        return authorization(owner.subject(), owner.subject(),
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token, null, pat.expires()), claims);
    }

    private OAuth2Authorization authorization(String client, String subject, OAuth2AccessToken token,
                                              Map<String, Object> claims) {
        boolean interactive = "access".equals(claims.get("token_use"));
        String id = interactive && clients.isPublic(client) ? InteractiveClients.PUBLIC_PREFIX + client : client;
        return OAuth2Authorization.withRegisteredClient(clients.findById(id))
                .principalName(subject)
                .authorizationGrantType(interactive ? new AuthorizationGrantType(
                        (String) claims.getOrDefault("grant_type", AuthorizationGrantType.AUTHORIZATION_CODE.getValue()))
                        : AuthorizationGrantType.CLIENT_CREDENTIALS)
                .token(token, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims))
                .build();
    }

    /** Finds nothing, because nothing is stored. */
    @Override
    public OAuth2Authorization findById(String id) {
        return null;
    }

    /** Does nothing, because nothing is stored. */
    @Override
    public void save(OAuth2Authorization authorization) {
    }

    /** Does nothing, because nothing is stored. */
    @Override
    public void remove(OAuth2Authorization authorization) {
    }
}
