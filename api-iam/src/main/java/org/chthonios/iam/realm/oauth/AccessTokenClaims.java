package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.Access;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Completes the claims Spring gives an access token: who it is for, who asked for it, where it is accepted, what it
 * allows and, when a service acts for a user, which service. Groups, email and display name are never among them.
 *
 * @since 1.0.0
 */
class AccessTokenClaims implements OAuth2TokenCustomizer<JwtEncodingContext> {

    /** The parameter of a grant that holds the {@link Access} worked out for it. */
    static final String ACCESS = Access.class.getName();

    static final String EVIDENCE_ID = "evidence_id";
    static final String EVIDENCE_EXP = "evidence_exp";
    static final String AUTHORIZED_PARTY = "azp";
    /** The claim that names the service acting for the user. */
    static final String ACTOR = "act";

    @Override
    public void customize(JwtEncodingContext context) {
        OAuth2AuthorizationGrantAuthenticationToken grant = context.getAuthorizationGrant();
        Map<String, Object> parameters = grant.getAdditionalParameters();
        Access access = (Access) parameters.get(ACCESS);
        RegisteredClient client = context.getRegisteredClient();
        context.getJwsHeader().algorithm(SignatureAlgorithm.from(RealmContext.current().algorithm()));
        context.getClaims().subject(client.getId()).claim(AUTHORIZED_PARTY, client.getClientId())
                .audience(List.copyOf(new TreeSet<>(access.audiences())));
        if (!access.scopes().isEmpty()) {
            context.getClaims().claim(OAuth2ParameterNames.SCOPE, String.join(" ", new TreeSet<>(access.scopes())));
        }
        if (grant instanceof ActForUser acting) {
            context.getClaims().claim(ACTOR, Map.of(JwtClaimNames.SUB, acting.actor()));
        } else if (parameters.get(ClientCredentialsProvider.TOKEN_LIFETIME) instanceof Duration ttl) {
            context.getClaims().claims(claims -> {
                Instant issued = (Instant) claims.get(JwtClaimNames.IAT);
                claims.put(JwtClaimNames.EXP, issued.plus(ttl));
            });
        }
    }
}
