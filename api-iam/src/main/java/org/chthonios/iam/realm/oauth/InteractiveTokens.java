package org.chthonios.iam.realm.oauth;

import com.nimbusds.jose.jwk.JWKSet;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Signs a person's access token for one resource or an identity assertion for the requesting client.
 *
 * @since 1.0.0
 */
@Component
public final class InteractiveTokens {

    private final Realms realms;
    private final RealmKeys keys;
    private final RealmProperties properties;
    private final Clock clock;

    InteractiveTokens(Realms realms, RealmKeys keys, RealmProperties properties, @Qualifier("iamBrowserClock") Clock clock) {
        this.realms = realms;
        this.keys = keys;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * @param grant the current, verified grant
     * @return an access token with the authenticated person as subject
     */
    public OAuth2AccessToken issue(ApprovedGrant grant) {
        return issue(grant, AuthorizationGrantType.AUTHORIZATION_CODE);
    }

    /** Issues an access token for an approved grant. */
    OAuth2AccessToken issue(ApprovedGrant grant, AuthorizationGrantType type) {
        Jwt jwt = sign(grant, null, type, Instant.MAX);
        return new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, jwt.getTokenValue(),
                jwt.getIssuedAt(), jwt.getExpiresAt(), grant.scopes());
    }

    /** Issues an ID token for an approved grant. Requires the {@code openid} scope and a nonce. */
    String identity(ApprovedGrant grant, String nonce) {
        if (!grant.scopes().contains("openid") || nonce == null || nonce.isBlank()) {
            throw new IllegalArgumentException("Missing OpenID authorization");
        }
        return sign(grant, nonce, AuthorizationGrantType.AUTHORIZATION_CODE, Instant.MAX).getTokenValue();
    }

    /**
     * @param grant the application's current authorization
     * @param deadline exclusive parent session deadline
     * @return an access token for the current request, valid for at most ten seconds
     */
    public String forRequest(ApprovedGrant grant, Instant deadline) {
        Instant limit = clock.instant().plusSeconds(10);
        return sign(grant, null, AuthorizationGrantType.AUTHORIZATION_CODE,
                deadline.isBefore(limit) ? deadline : limit).getTokenValue();
    }

    private Jwt sign(ApprovedGrant grant, String nonce, AuthorizationGrantType type, Instant limit) {
        Realm realm = realms.find(grant.realm()).orElseThrow();
        Instant now = clock.instant();
        Instant expiry = now.plus(properties.accessTokenTtl());
        if (limit.isBefore(expiry)) {
            expiry = limit;
        }
        if (grant.evidenceExpiresAt() != null && grant.evidenceExpiresAt().isBefore(expiry)) {
            expiry = grant.evidenceExpiresAt();
        }
        if (expiry.getEpochSecond() <= now.getEpochSecond()) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
        }
        var claims = JwtClaimsSet.builder().issuer(realm.issuer()).subject(grant.subject())
                .claim(AccessTokenClaims.AUTHORIZED_PARTY, grant.clientId()).issuedAt(now).notBefore(now)
                .expiresAt(expiry).id(UUID.randomUUID().toString());
        if (nonce == null) {
            claims.audience(List.of(grant.resource())).claim("token_use", "access")
                    .claim("grant_type", type.getValue());
            if (grant.evidenceId() != null) {
                claims.claim(AccessTokenClaims.EVIDENCE_ID, grant.evidenceId())
                        .claim(AccessTokenClaims.EVIDENCE_EXP, grant.evidenceExpiresAt().getEpochSecond());
            }
            if (!grant.scopes().isEmpty()) {
                claims.claim("scope", String.join(" ", new TreeSet<>(grant.scopes())));
            }
        } else {
            claims.audience(List.of(grant.clientId())).claim("token_use", "id").claim("nonce", nonce);
        }
        var encoder = new NimbusJwtEncoder((selector, context) -> selector.select(new JWKSet(keys.signingKey(realm))));
        var header = JwsHeader.with(SignatureAlgorithm.from(realm.algorithm())).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build()));
    }
}
