package org.chthonios.iam.realm.bus;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.core.sdk.Realms;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS;

/**
 * Binds the realms exchange path to the consumer of realm operations. Only a cluster peer, which knows the cluster
 * passphrase, may post here. The passphrase lets the message in and says nothing about its caller.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(IAM_API_PATH + "/exchange/realms")
public class RealmMessageApi extends AbstractMessageApi {

    private final Realms sdk;

    @Value(IAM_QUEUE_URI_REALMS)
    private String consumerUri;

    @Value(AUDIENCE_IAM)
    private String audience;

    /**
     * @param sdk the client used to dispatch messages to the consumer
     */
    public RealmMessageApi(Realms sdk) {
        this.sdk = sdk;
    }

    /** {@inheritDoc} */
    @Override
    protected Realms getSdk() {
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
