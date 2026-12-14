package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.Access;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.web.LogText;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.token.DefaultOAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A service's request for a token of one of its users. It is an OAuth token exchange (RFC 8693) whose subject token is
 * a plain username: the service has already checked who the user is, and the realm trusts it to say so.
 *
 * @since 1.0.0
 */
class ActForUser extends OAuth2AuthorizationGrantAuthenticationToken {

    private static final String USERNAME = "urn:chthonios:params:oauth:token-type:username";
    private static final String ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token";

    private final String username;
    private final transient Set<String> scopes;
    private final transient Set<String> audiences;

    private ActForUser(Authentication client, String username, Set<String> scopes, Set<String> audiences,
                       Map<String, Object> parameters) {
        super(AuthorizationGrantType.TOKEN_EXCHANGE, client, parameters);
        this.username = username;
        this.scopes = scopes;
        this.audiences = audiences;
    }

    private ActForUser with(Access given) {
        return new ActForUser((Authentication) getPrincipal(), username, scopes, audiences,
                Map.of(AccessTokenClaims.ACCESS, given));
    }

    /**
     * @return the subject the service itself has in its own tokens
     */
    String actor() {
        return Objects.requireNonNull(((OAuth2ClientAuthenticationToken) getPrincipal()).getRegisteredClient()).getId();
    }

    /**
     * Reads the request. Spring's converter refuses any subject token type it does not know. Whatever else RFC 8693
     * offers is refused too, because ignoring it could give a token other than the one asked for.
     */
    static class Converter implements AuthenticationConverter {

        @Override
        public Authentication convert(HttpServletRequest request) {
            if (!AuthorizationGrantType.TOKEN_EXCHANGE.getValue()
                    .equals(request.getParameter(OAuth2ParameterNames.GRANT_TYPE))) {
                return null;
            }
            String username = SentCredentials.field(request, OAuth2ParameterNames.SUBJECT_TOKEN);
            String wanted = SentCredentials.field(request, OAuth2ParameterNames.REQUESTED_TOKEN_TYPE);
            if (!USERNAME.equals(SentCredentials.field(request, OAuth2ParameterNames.SUBJECT_TOKEN_TYPE))
                    || !StringUtils.hasText(username)
                    || StringUtils.hasText(wanted) && !wanted.equals(ACCESS_TOKEN)
                    || request.getParameter(ClientCredentialsProvider.TOKEN_LIFETIME) != null
                    || request.getParameter(OAuth2ParameterNames.ACTOR_TOKEN) != null
                    || request.getParameter(OAuth2ParameterNames.ACTOR_TOKEN_TYPE) != null
                    || request.getParameter(OAuth2ParameterNames.AUDIENCE) != null) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
            }
            String scope = SentCredentials.field(request, OAuth2ParameterNames.SCOPE);
            return new ActForUser(SecurityContextHolder.getContext().getAuthentication(), username,
                    values(StringUtils.tokenizeToStringArray(scope, " ")),
                    values(request.getParameterValues(OAuth2ParameterNames.RESOURCE)), Map.of());
        }

        private static Set<String> values(String[] sent) {
            return sent == null ? Set.of() : Arrays.stream(sent).collect(Collectors.toUnmodifiableSet());
        }
    }

    /**
     * Gives the token to a registered client that may act for users. It holds what the user is granted, cut to what the
     * client may ask for. Each token is logged, because the user had no part in it.
     */
    static class Provider implements AuthenticationProvider {

        private static final Logger LOG = LoggerFactory.getLogger(ActForUser.class);

        private final AccessService access;
        private final RealmClients clients;
        private final JwtGenerator tokens;

        Provider(AccessService access, RealmClients clients, JwtGenerator tokens) {
            this.access = access;
            this.clients = clients;
            this.tokens = tokens;
        }

        @Override
        public Authentication authenticate(Authentication authentication) {
            ActForUser request = (ActForUser) authentication;
            if (!(request.getPrincipal() instanceof OAuth2ClientAuthenticationToken service)
                    || !service.isAuthenticated()) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
            }
            RealmClient client = RealmClients.registration(service.getRegisteredClient())
                    .filter(RealmClient::actsForUsers)
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT));
            Realm realm = RealmContext.current();
            RealmUser user = realm.users().find(request.username)
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_GRANT));
            Access given = access.forUserThrough(realm, user.username(), client, request.scopes, request.audiences);
            RegisteredClient acting = clients.actingFor(client, user);
            Jwt jwt = jwt(request.with(given), service, acting, given.scopes());
            LOG.info("Issued a token to client '{}' that acts for user '{}' in realm '{}', jti {}",
                    LogText.printable(client.clientId()), LogText.printable(user.username()), realm.name(),
                    jwt.getId());
            return reply(jwt, service, acting, given.scopes());
        }

        private Jwt jwt(ActForUser grant, Authentication service, RegisteredClient acting, Set<String> scopes) {
            return Objects.requireNonNull(tokens.generate(DefaultOAuth2TokenContext.builder()
                    .registeredClient(acting).principal(service)
                    .authorizationServerContext(AuthorizationServerContextHolder.getContext())
                    .authorizedScopes(scopes).tokenType(OAuth2TokenType.ACCESS_TOKEN)
                    .authorizationGrantType(grant.getGrantType()).authorizationGrant(grant).build()));
        }

        private static Authentication reply(Jwt jwt, Authentication service, RegisteredClient acting,
                                            Set<String> scopes) {
            OAuth2AccessToken token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, jwt.getTokenValue(),
                    jwt.getIssuedAt(), jwt.getExpiresAt(), scopes);
            return new OAuth2AccessTokenAuthenticationToken(acting, service, token, null,
                    Map.of(OAuth2ParameterNames.ISSUED_TOKEN_TYPE, ACCESS_TOKEN));
        }

        @Override
        public boolean supports(Class<?> authentication) {
            return ActForUser.class.isAssignableFrom(authentication);
        }
    }
}
