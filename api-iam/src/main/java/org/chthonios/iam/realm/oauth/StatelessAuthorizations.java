package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.key.RealmKeys;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;

import java.util.HashMap;
import java.util.Map;

/**
 * Stands in for Spring's store of issued tokens. Access tokens are not stored: one is found by checking its signature
 * with the current realm's keys.
 *
 * @since 1.0.0
 */
class StatelessAuthorizations implements OAuth2AuthorizationService {

    private final RealmKeys keys;
    private final RealmClients clients;

    StatelessAuthorizations(RealmKeys keys, RealmClients clients) {
        this.keys = keys;
        this.clients = clients;
    }

    /**
     * @param token     the token
     * @param tokenType ignored, because a token's type is clear from the token
     * @return the token with its own claims, or null when it is not a valid token of the current realm
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when its key could not be looked up
     */
    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        Jwt jwt;
        try {
            jwt = keys.decoder(RealmContext.current()).decode(token);
        } catch (JwtException e) {
            return null;
        }
        // The decoder has checked the times, allowing for clocks that differ. Spring would check this one again
        // without allowing for that, and call a token another instance has just made inactive.
        Map<String, Object> claims = new HashMap<>(jwt.getClaims());
        claims.remove(JwtClaimNames.NBF);
        OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token,
                jwt.getIssuedAt(), jwt.getExpiresAt());
        return OAuth2Authorization.withRegisteredClient(clients.findById(jwt.getClaimAsString("azp")))
                .principalName(jwt.getSubject())
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .token(accessToken, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims))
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
