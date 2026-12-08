package org.chthonios.policy.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.core.sdk.Policy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.POLICY_API_PATH;
import static org.chthonios.core.conf.Properties.POLICY_QUEUE_URI_SERVICE;

/**
 * Accepts cluster messages at {@code /exchange/policy-service} under the configured policy API path.
 * The service checks the token and operation and returns the authenticated identity in reply headers.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(POLICY_API_PATH + "/exchange/policy-service")
public class PolicyServiceMessageApi extends AbstractMessageApi {

    private final String consumerUri;

    /**
     * Binds incoming POST requests to the policy claim-check service.
     *
     * @param consumerUri Camel endpoint consumed by the policy claim-check service
     */
    public PolicyServiceMessageApi(@Value(POLICY_QUEUE_URI_SERVICE) String consumerUri) {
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
