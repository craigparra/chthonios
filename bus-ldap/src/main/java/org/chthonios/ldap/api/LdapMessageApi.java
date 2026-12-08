package org.chthonios.ldap.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.ldap.sdk.Ldap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.LDAP_API_PATH;
import static org.chthonios.core.conf.Properties.LDAP_QUEUE_URI;

/**
 * Accepts cluster messages at {@code /exchange/ldap} under the configured LDAP API path.
 * The LDAP operation header selects a directory search or an attribute update.
 *
 * @since 1.0.0
 */
@RestController
@RequestMapping(LDAP_API_PATH + "/exchange/ldap")
public class LdapMessageApi extends AbstractMessageApi {

    private final Ldap sdk;
    private final String consumerUri;

    /**
     * Binds incoming POST requests to the LDAP adapter.
     *
     * @param sdk LDAP client that sends the message to the adapter
     * @param consumerUri Camel endpoint consumed by the LDAP adapter
     */
    public LdapMessageApi(Ldap sdk, @Value(LDAP_QUEUE_URI) String consumerUri) {
        this.sdk = sdk;
        this.consumerUri = consumerUri;
    }

    @Override
    protected Ldap getSdk() {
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
