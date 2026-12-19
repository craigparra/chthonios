package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.DEVICE_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.REFRESH_TOKEN;

/** Exchanges a public client's single-use authorization code using PKCE. */
final class CodeExchange implements AuthenticationProvider {

    private final CodeGrant codes;
    private final InteractiveTokens tokens;
    private final RefreshFamilies families;

    CodeExchange(CodeGrant codes, InteractiveTokens tokens, RefreshFamilies families) {
        this.families = families;
        this.codes = codes;
        this.tokens = tokens;
    }

    @Override
    public boolean supports(Class<?> type) {
        return OAuth2AuthorizationCodeAuthenticationToken.class.isAssignableFrom(type);
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        var exchange = (OAuth2AuthorizationCodeAuthenticationToken) authentication;
        if (!(exchange.getPrincipal() instanceof OAuth2ClientAuthenticationToken client)
                || !client.isAuthenticated() || !ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE);
        }
        var saved = codes.exchange(exchange.getCode(), client.getRegisteredClient().getClientId(),
                exchange.getRedirectUri(), (String) exchange.getAdditionalParameters().get("code_verifier"));
        var grant = saved.grant();
        Map<String, Object> extra = grant.scopes().contains("openid")
                ? Map.of("id_token", tokens.identity(grant, saved.request().nonce())) : Map.of();
        var access = tokens.issue(grant);
        var refresh = client.getRegisteredClient().getAuthorizationGrantTypes().contains(REFRESH_TOKEN)
                ? new OAuth2RefreshToken(families.startCode(grant), access.getIssuedAt()) : null;
        return new OAuth2AccessTokenAuthenticationToken(client.getRegisteredClient(), client, access, refresh, extra);
    }

    private static final class PublicId extends AbstractAuthenticationToken {
        private final String id;

        private final AuthorizationGrantType grant;

        PublicId(String id, AuthorizationGrantType grant) {
            super(List.of());
            this.grant = grant;
            this.id = id;
        }

        @Override
        public Object getPrincipal() {
            return id;
        }

        @Override
        public Object getCredentials() {
            return null;
        }
    }

    /** Authenticates a public client by its ID and code verifier. */
    static final class Client implements AuthenticationConverter, AuthenticationProvider {
        private static final Set<String> FIELDS = Set.of("grant_type", "client_id", "redirect_uri", "code", "code_verifier");
        private static final Set<String> DEVICE_FIELDS = Set.of("grant_type", "client_id", "device_code");
        private static final Set<String> REFRESH_FIELDS = Set.of("grant_type", "client_id", "refresh_token",
                "resource", "scope");
        private static final Set<String> REVOCATION_FIELDS = Set.of("client_id", "token", "token_type_hint");
        private final RequestMatcher endpoint;
        private final RequestMatcher revoke;
        private final InteractiveClients clients;

        Client(RequestMatcher endpoint, RequestMatcher revoke, InteractiveClients clients) {
            this.revoke = revoke;
            this.endpoint = endpoint;
            this.clients = clients;
        }

        @Override
        public Authentication convert(HttpServletRequest request) {
            if (request.getHeader("Authorization") != null || request.getParameter("client_secret") != null) {
                return null;
            }
            String grant = request.getParameter("grant_type");
            boolean code = endpoint.matches(request) && AUTHORIZATION_CODE.getValue().equals(grant);
            boolean refresh = endpoint.matches(request) && REFRESH_TOKEN.getValue().equals(grant);
            boolean device = endpoint.matches(request) && DEVICE_CODE.getValue().equals(grant);
            if (!code && !device && !refresh && !revoke.matches(request)) {
                return null;
            }
            var fields = request.getParameterMap().keySet();
            boolean valid = code ? FIELDS.equals(fields)
                    : device ? DEVICE_FIELDS.equals(fields)
                    : refresh ? REFRESH_FIELDS.containsAll(fields) && fields.contains("refresh_token")
                    : REVOCATION_FIELDS.containsAll(fields) && fields.contains("token");
            if (request.getQueryString() != null || !valid || !fields.contains("client_id")
                    || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1
                    || values[0].isBlank())) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
            }
            return new PublicId(request.getParameter("client_id"), code ? AUTHORIZATION_CODE : device ? DEVICE_CODE : REFRESH_TOKEN);
        }

        @Override
        public boolean supports(Class<?> type) {
            return PublicId.class.equals(type);
        }

        @Override
        public Authentication authenticate(Authentication authentication) {
            String realm = RealmContext.current().name();
            String id = authentication.getName();
            var grant = ((PublicId) authentication).grant;
            var client = clients.find(realm, id).filter(c -> c.getAuthorizationGrantTypes().contains(grant)
                            && (!AUTHORIZATION_CODE.equals(grant) || !clients.builtIn(realm, id)))
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT));
            return new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null);
        }
    }
}
