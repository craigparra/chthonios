package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.oidc.OidcProviderConfiguration;
import org.springframework.security.oauth2.server.authorization.oidc.OidcProviderMetadataClaimNames;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Cuts Spring's discovery document down to what a realm offers.
 *
 * @since 1.0.0
 */
final class Discovery {

    private static final List<String> CLIENT_AUTHENTICATION = List.of(
            ClientAuthenticationMethod.CLIENT_SECRET_BASIC.getValue(),
            ClientAuthenticationMethod.CLIENT_SECRET_POST.getValue());

    private static final Set<String> NOT_OFFERED = Set.of(
            OidcProviderMetadataClaimNames.END_SESSION_ENDPOINT,
            OidcProviderMetadataClaimNames.SCOPES_SUPPORTED,
            OidcProviderMetadataClaimNames.CODE_CHALLENGE_METHODS_SUPPORTED,
            OidcProviderMetadataClaimNames.TLS_CLIENT_CERTIFICATE_BOUND_ACCESS_TOKENS,
            OidcProviderMetadataClaimNames.DPOP_SIGNING_ALG_VALUES_SUPPORTED);

    private Discovery() {
    }

    /**
     * @param clients the enabled public registrations
     * @param document the document to change
     */
    static void describe(OidcProviderConfiguration.Builder document, InteractiveClients clients) {
        document.claims(claims -> {
            String realm = RealmContext.current().name();
            var scopes = new TreeSet<>(clients.scopes(realm, AuthorizationGrantType.AUTHORIZATION_CODE));
            boolean code = !scopes.isEmpty();
            var device = clients.scopes(realm, AuthorizationGrantType.DEVICE_CODE);
            boolean refresh = !clients.scopes(realm, AuthorizationGrantType.REFRESH_TOKEN).isEmpty();
            var grants = new ArrayList<>(List.of(AuthorizationGrantType.CLIENT_CREDENTIALS.getValue(),
                    AuthorizationGrantType.TOKEN_EXCHANGE.getValue()));
            if (code) {
                grants.add(AuthorizationGrantType.AUTHORIZATION_CODE.getValue());
            }
            if (!device.isEmpty()) {
                grants.add(AuthorizationGrantType.DEVICE_CODE.getValue());
                scopes.addAll(device);
                claims.put("device_authorization_endpoint", RealmContext.current().issuer() + "/oauth2/device_authorization");
            }
            if (refresh) {
                grants.add(AuthorizationGrantType.REFRESH_TOKEN.getValue());
            }
            var publicMethods = List.of("client_secret_basic", "client_secret_post", "none");
            claims.keySet().removeAll(NOT_OFFERED);
            if (!scopes.isEmpty()) {
                claims.put(OidcProviderMetadataClaimNames.SCOPES_SUPPORTED, List.copyOf(scopes));
            }
            if (code) {
                claims.put(OidcProviderMetadataClaimNames.CODE_CHALLENGE_METHODS_SUPPORTED, List.of("S256"));
            }
            claims.putAll(Map.of(
                    OidcProviderMetadataClaimNames.TOKEN_ENDPOINT_AUTH_METHODS_SUPPORTED,
                    !scopes.isEmpty() || refresh ? publicMethods : CLIENT_AUTHENTICATION,
                    OidcProviderMetadataClaimNames.INTROSPECTION_ENDPOINT_AUTH_METHODS_SUPPORTED, CLIENT_AUTHENTICATION,
                    OidcProviderMetadataClaimNames.REVOCATION_ENDPOINT_AUTH_METHODS_SUPPORTED,
                    refresh ? publicMethods : CLIENT_AUTHENTICATION,
                    OidcProviderMetadataClaimNames.GRANT_TYPES_SUPPORTED, grants,
                    OidcProviderMetadataClaimNames.ID_TOKEN_SIGNING_ALG_VALUES_SUPPORTED,
                    List.of(RealmContext.current().algorithm())));
        });
    }
}
