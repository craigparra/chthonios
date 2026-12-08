package org.chthonios.ldap.api;

import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.ldap.sdk.Ldap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.LDAP_API_PATH;
import static org.chthonios.core.conf.Properties.LDAP_QUEUE_URI;

/** Relays authenticated cluster messages to the LDAP adapter. */
@RestController
@RequestMapping(LDAP_API_PATH + "/exchange/ldap")
public class LdapMessageApi extends AbstractMessageApi {

    private final Ldap sdk;
    private final String consumerUri;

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
