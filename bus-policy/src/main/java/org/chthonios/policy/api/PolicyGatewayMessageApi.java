package org.chthonios.policy.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.core.sdk.Policy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.POLICY_API_PATH;
import static org.chthonios.core.conf.Properties.POLICY_QUEUE_URI;

/**
 * Accepts cluster messages at {@code /exchange/policy} under the configured policy API path.
 * The gateway checks the token and operation before forwarding the request to its destination.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(POLICY_API_PATH + "/exchange/policy")
public class PolicyGatewayMessageApi extends AbstractMessageApi {

    private final String consumerUri;

    /**
     * Binds incoming POST requests to the policy gateway.
     *
     * @param consumerUri Camel endpoint consumed by the policy gateway
     */
    public PolicyGatewayMessageApi(@Value(POLICY_QUEUE_URI) String consumerUri) {
        this.consumerUri = consumerUri;
    }

    @Override
    protected Policy getSdk() {
        return getPolicy();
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
