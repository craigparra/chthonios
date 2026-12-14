package org.chthonios.iam.realm.oauth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2DeviceCodeAuthenticationToken;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import static org.springframework.security.oauth2.core.AuthorizationGrantType.DEVICE_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.REFRESH_TOKEN;

/** Exchanges only the public registration's original device credential. */
final class DeviceExchange implements AuthenticationProvider {

    private final DeviceGrant devices;
    private final InteractiveTokens tokens;
    private final RefreshFamilies families;

    DeviceExchange(DeviceGrant devices, InteractiveTokens tokens, RefreshFamilies families) {
        this.devices = devices;
        this.tokens = tokens;
        this.families = families;
    }

    @Override
    public boolean supports(Class<?> type) {
        return OAuth2DeviceCodeAuthenticationToken.class.isAssignableFrom(type);
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        var request = (OAuth2DeviceCodeAuthenticationToken) authentication;
        if (!(request.getPrincipal() instanceof OAuth2ClientAuthenticationToken client)
                || !client.isAuthenticated() || !ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE);
        }
        var registration = client.getRegisteredClient();
        var saved = devices.redeem(registration.getClientId(), request.getDeviceCode());
        var grant = saved.grant();
        var access = tokens.issue(grant, DEVICE_CODE);
        var refresh = registration.getAuthorizationGrantTypes().contains(REFRESH_TOKEN)
                ? new OAuth2RefreshToken(families.start(grant, saved.request().remember()), access.getIssuedAt()) : null;
        return new OAuth2AccessTokenAuthenticationToken(registration, client, access, refresh,
                Map.of("subject", grant.subject()));
    }

    /** Handle this public endpoint before Spring's default device flow on both transports. */
    static final class Begin extends OncePerRequestFilter {
        private static final Set<String> FIELDS = Set.of("client_id", "resource", "scope", "remember");
        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final RequestMatcher endpoint;
        private final DeviceGrant devices;

        Begin(RequestMatcher endpoint, DeviceGrant devices) {
            this.endpoint = endpoint;
            this.devices = devices;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (!endpoint.matches(request)) {
                chain.doFilter(request, response);
                return;
            }
            try {
                String remember = SentCredentials.field(request, "remember");
                String scopes = SentCredentials.field(request, "scope");
                if (request.getQueryString() != null || request.getHeader("Authorization") != null
                        || request.getContentType() == null || !MediaType.APPLICATION_FORM_URLENCODED_VALUE
                        .equalsIgnoreCase(request.getContentType().split(";", 2)[0].strip())
                        || !FIELDS.containsAll(request.getParameterMap().keySet())
                        || scopes == null || scopes.isBlank()
                        || remember != null && !"true".equals(remember) && !"false".equals(remember)) {
                    throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
                }
                var codes = devices.begin(SentCredentials.field(request, "client_id"),
                        SentCredentials.field(request, "resource"), Set.copyOf(Arrays.asList(scopes.split(" "))),
                        Boolean.parseBoolean(remember));
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getOutputStream().write(JSON.writeValueAsBytes(Map.of("device_code", codes.deviceCode(),
                        "user_code", codes.userCode(), "verification_uri", RealmContext.current().issuer() + "/device",
                        "expires_in", DeviceGrant.LIFETIME, "interval", DeviceGrant.INTERVAL)));
            } catch (OAuth2AuthenticationException ex) {
                OAuthErrors.write(request, response, ex);
            }
        }
    }
}
