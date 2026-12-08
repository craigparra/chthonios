package org.chthonios.core.api;

import org.chthonios.core.sdk.Health;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.HEALTH_QUEUE_URI;

/**
 * Accepts cluster messages at {@code /exchange/health} over the HTTP transport.
 *
 * @since 1.0.0
 */
@Profile("http")
@RestController
@RequestMapping("/exchange/health")
public class HealthMessageApi extends AbstractMessageApi {

    private final Health sdk;
    private final String consumerUri;

    /**
     * Binds incoming POST requests to the local health route.
     *
     * @param sdk Health client that dispatches to the local consumer
     * @param consumerUri Camel endpoint consumed by the local health route
     */
    public HealthMessageApi(Health sdk, @Value(HEALTH_QUEUE_URI) String consumerUri) {
        this.sdk = sdk;
        this.consumerUri = consumerUri;
    }

    @Override
    protected Health getSdk() {
        return sdk;
    }

    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    @Override
    protected String getAudience() {
        return null;
    }
}
