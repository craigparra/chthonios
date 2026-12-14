package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The username and password of an account that wants to swap them for a token. It is deliberately not one of Spring's
 * client tokens: another provider would check those too, and turn "directory unavailable" into "wrong password".
 *
 * @since 1.0.0
 */
class DirectoryCredentials extends AbstractAuthenticationToken {

    private final transient SentCredentials sent;

    DirectoryCredentials(SentCredentials sent) {
        super(List.of());
        this.sent = sent;
    }

    /**
     * @return the username and password as they were sent
     */
    SentCredentials sent() {
        return sent;
    }

    @Override
    public Object getPrincipal() {
        return sent.ids().getFirst();
    }

    /** Nothing: the passwords are only in {@link #sent()}. */
    @Override
    public Object getCredentials() {
        return null;
    }

    /**
     * Decides whose credentials a request carries. A registered client's are always treated as the client's. Anyone
     * else's count only when swapping a password for a token.
     */
    static class Converter implements AuthenticationConverter {

        private final RealmClients clients;
        private final RequestMatcher tokenEndpoint;

        Converter(RealmClients clients, RequestMatcher tokenEndpoint) {
            this.clients = clients;
            this.tokenEndpoint = tokenEndpoint;
        }

        @Override
        public Authentication convert(HttpServletRequest request) {
            SentCredentials sent = SentCredentials.read(request).orElse(null);
            if (sent == null) {
                return null;
            }
            // Public IDs must never fall through to a same-named account or a late database entry.
            if (sent.ids().stream().anyMatch(clients::isPublic)) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
            }
            Optional<RealmClient> client = sent.ids().stream().map(clients::find).flatMap(Optional::stream)
                    .findFirst();
            if (client.isPresent()) {
                return new OAuth2ClientAuthenticationToken(client.get().clientId(), sent.method(), sent,
                        Map.of(ClientSecretProvider.CLIENT, client.get()));
            }
            if (tokenEndpoint.matches(request) && asksForClientCredentials(request)) {
                return new DirectoryCredentials(sent);
            }
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
        }

        private static boolean asksForClientCredentials(HttpServletRequest request) {
            return Arrays.equals(request.getParameterValues(OAuth2ParameterNames.GRANT_TYPE),
                    new String[]{AuthorizationGrantType.CLIENT_CREDENTIALS.getValue()});
        }
    }
}
