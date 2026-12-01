package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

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
