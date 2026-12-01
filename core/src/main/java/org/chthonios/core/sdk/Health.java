package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.HealthRoutes;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.HEALTH_QUEUE_URI_SDK;

/**
 * Client side SDK class for the {@link HealthRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Health extends AbstractClient {
    @Value(HEALTH_QUEUE_URI_SDK) private String uri;

    /**
     * Sends a health check request to the default category.
     *
     * @return A {@link RemoteExchange} containing the health response (typically {@code "Ok"})
     * @throws Exception If the health check request fails
     */
    public RemoteExchange<String> health () throws Exception {
        return this.request(new RemoteExchange<>(), new RemoteExchange<String>(), new TypeReference<String>(){});
    }

    /**
     * Sends a health check request to the specified category, falling back to
     * the default category if the provided value is empty.
     *
     * @param category The health check category to target
     * @return A {@link RemoteExchange} containing the health response (typically {@code "Ok"})
     * @throws Exception If the health check request fails
     */
    public RemoteExchange<String> health (String category) throws Exception {
        return this.request(this.uri, new RemoteExchange<>(), new RemoteExchange<String>(), new TypeReference<String>(){});
    }

    /**
     * {@inheritDoc}
     *
     * @return The health check queue URI with the category suffix appended
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }
}

