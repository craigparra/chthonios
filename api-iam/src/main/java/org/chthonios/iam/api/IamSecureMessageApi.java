package org.chthonios.iam.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.iam.sdk.Iam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_SECURE;

/**
 * Binds the IAM secure exchange path to the IAM consumer that forwards operations through the policy
 * gateway.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(IAM_API_PATH + "/exchange/iam-secure")
public class IamSecureMessageApi extends AbstractMessageApi {

    private final Iam sdk;

    @Value(IAM_QUEUE_URI_SECURE)
    private String consumerUri;

    @Value(AUDIENCE_IAM)
    private String audience;

    /**
     * Creates the HTTP binding for the secure IAM consumer.
     *
     * @param sdk client used to dispatch messages to the secure IAM consumer
     */
    public IamSecureMessageApi(Iam sdk) {
        this.sdk = sdk;
    }

    /** {@inheritDoc} */
    @Override
    protected Iam getSdk() {
        return sdk;
    }

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }
}
