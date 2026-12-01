package org.chthonios.policy.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;

import java.util.List;

import static org.chthonios.core.conf.Properties.*;

@Component
public class JwtValidationService {

    private JwtDecoder jwtDecoder;

    @Value(POLICY_ENTRA_ISSUER_URI)
    private String issuerUri;
    @Value(POLICY_ENTRA_CLIENT_ID)
    private String clientId;

    @PostConstruct
    public void init() {
        // Fetch OIDC metadata and track Microsoft's public keys
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuerUri).build();

        // Enforce that the token was explicitly intended for this app instance
        OAuth2TokenValidator<Jwt> audienceValidator = new JwtClaimValidator<List<String>>(
                JwtClaimNames.AUD,
                aud -> aud != null && aud.contains(clientId)
        );

        // Combine signature/expiration checks with the audience check
        OAuth2TokenValidator<Jwt> combinedValidator = new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuerUri),
                audienceValidator
        );

        decoder.setJwtValidator(combinedValidator);
        this.jwtDecoder = decoder;
    }

    /**
     * Verifies the signature and standard claims of a raw JWT string.
     * @param rawToken The "Bearer ..." string or raw token payload.
     * @return A validated Jwt object containing proven claims.
     * @throws JwtException If the token is fake, expired, tampered with, or wrong audience.
     */
    public Jwt validateToken(String rawToken) throws JwtException {
        // Strip out 'Bearer ' prefix if present
        String cleanToken = rawToken.replaceFirst("(?i)^Bearer ", "").trim();

        return this.jwtDecoder.decode(cleanToken);
    }
}
