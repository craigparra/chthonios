package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_SDK;

/**
 * <p>Client side SDK class for issuing use once JWT tokens via the IAM service.</p>
 *
 * @since 1.0.0
 */
@Component
public class UseOnceToken extends AbstractClient {

    @Value(IAM_QUEUE_URI_SDK) private String uri;

    /**
     * {@inheritDoc}
     *
     * @return the IAM queue URI for use-once token requests
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Exchanges a Basic {@code Authorization} header for a short-lived use-once JWT.
     *
     * <p>The resulting token has a 10-second TTL and is returned in the exchange body.</p>
     *
     * @param authorization the {@code Authorization} header value (e.g. {@code Basic base64...})
     * @return a {@link RemoteExchange} whose body contains the issued JWT string
     * @throws Exception if the IAM bus request fails or a remote exception is raised
     */
    public RemoteExchange<String> getAuthenticatedToken(String authorization) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(HttpHeaders.AUTHORIZATION, authorization);
        remoteExchange.setHeader(IAM_TOKEN_TYPE, IAM_TOKEN_TYPE_JWT);
        remoteExchange.setHeader(IAM_TOKEN_TTL, "10000");

        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_AUTH);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

}
