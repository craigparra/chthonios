package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_SDK;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_TRUSTED_SDK;

/**
 * <p>Client side SDK class for the IAM API /auth/details operation.</p>
 *
 * <p>This decouples the policy gateway bus module from the IAM API module.</p>
 * @since 1.0.0
 */
@Component
public class Authentication extends AbstractClient {

    @Value(IAM_QUEUE_URI_SDK)
    private String uri;
    @Value(IAM_QUEUE_URI_TRUSTED_SDK)
    private String trustedUri;

    /**
     * Populates the IAM login headers. Explicit username or password values take precedence. When both
     * are absent, Basic credentials are decoded as UTF-8 and split at the first colon.
     *
     * @param request request to populate
     * @param authorization optional Basic authorization header
     * @param username explicit username
     * @param password explicit password
     * @throws IllegalArgumentException if the Basic credential contains invalid Base64
     */
    public static void setLoginCredentials(RemoteExchange<?> request, String authorization, String username, String password) {
        if ((username == null || username.isEmpty()) && (password == null || password.isEmpty())
                && authorization != null && authorization.startsWith("Basic ")) {
            String credentials = new String(Base64.getDecoder().decode(authorization.substring(6)), StandardCharsets.UTF_8);
            String[] parts = credentials.split(":", 2);
            username = parts[0];
            password = parts.length == 2 ? parts[1] : "";
        }
        request.setHeader(IAM_USERNAME, username);
        request.setHeader(IAM_PASSWORD, password);
    }

    /**
     * {@inheritDoc}
     *
     * @return The IAM service queue URI
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Retrieves the authentication details for the given IAM token.
     *
     * @param token The IAM authentication token to look up
     * @return A {@link RemoteExchange} containing the {@link AuthenticationDetails} for the token
     * @throws Exception If the request fails or the token is invalid
     */
    public RemoteExchange<AuthenticationDetails> getAuthenticationDetails(String token) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(IAM_TOKEN, token);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_DETAILS);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Issues a trusted authentication token for the given user handle, bypassing
     * the standard authentication flow.
     *
     * @param handle The user handle to issue a trusted token for
     * @return A {@link RemoteExchange} containing the issued token as a string
     * @throws Exception If the request fails or the user handle is invalid
     */
    public RemoteExchange<String> getTrustedUserToken(String handle) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(IAM_USER_HANDLE, handle);
        return request(trustedUri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

}
