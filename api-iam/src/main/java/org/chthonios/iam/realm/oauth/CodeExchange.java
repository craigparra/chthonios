package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE;

/** Public identification is confined to a single grant at the token endpoint. PKCE proves possession. */
final class CodeExchange implements AuthenticationProvider {

    private final CodeGrant codes;
    private final InteractiveTokens tokens;

    CodeExchange(CodeGrant codes, InteractiveTokens tokens) {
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
        return new OAuth2AccessTokenAuthenticationToken(client.getRegisteredClient(), client, tokens.issue(grant),
                null, extra);
    }

    private static final class PublicId extends AbstractAuthenticationToken {
        private final String id;

        PublicId(String id) {
            super(List.of());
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

    static final class Client implements AuthenticationConverter, AuthenticationProvider {
        private static final Set<String> FIELDS = Set.of("grant_type", "client_id", "redirect_uri", "code", "code_verifier");
        private final RequestMatcher endpoint;
        private final InteractiveClients clients;

        Client(RequestMatcher endpoint, InteractiveClients clients) {
            this.endpoint = endpoint;
            this.clients = clients;
        }

        @Override
        public Authentication convert(HttpServletRequest request) {
            if (!endpoint.matches(request) || !AUTHORIZATION_CODE.getValue().equals(request.getParameter("grant_type"))
                    || request.getHeader("Authorization") != null || request.getParameter("client_secret") != null) {
                return null;
            }
            if (request.getQueryString() != null || !FIELDS.equals(request.getParameterMap().keySet())
                    || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
            }
            return new PublicId(request.getParameter("client_id"));
        }

        @Override
        public boolean supports(Class<?> type) {
            return PublicId.class.equals(type);
        }

        @Override
        public Authentication authenticate(Authentication authentication) {
            String realm = RealmContext.current().name();
            String id = authentication.getName();
            var client = clients.find(realm, id).filter(c -> !clients.builtIn(realm, id)
                            && c.getAuthorizationGrantTypes().contains(AUTHORIZATION_CODE))
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT));
            return new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null);
        }
    }
}
