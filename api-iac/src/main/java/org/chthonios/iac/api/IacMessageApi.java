package org.chthonios.iac.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.iac.sdk.Resources;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.IAC_API_PATH;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_URI;

/**
 * Binds the IAC base-path POST to the internal resource consumer through the {@link Resources} SDK.
 * The resource and document REST controllers share the same service prefix.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(IAC_API_PATH)
@CrossOrigin
public class IacMessageApi extends AbstractMessageApi {

    private final Resources sdk;

    @Value(IAC_QUEUE_URI)
    private String consumerUri;

    @Value(AUDIENCE_IAC)
    private String audience;

    /**
     * Creates the HTTP binding for the internal IAC consumer.
     *
     * @param sdk client used to dispatch messages to the internal IAC consumer
     */
    public IacMessageApi(Resources sdk) {
        this.sdk = sdk;
    }

    /** {@inheritDoc} */
    @Override
    protected Resources getSdk() {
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
