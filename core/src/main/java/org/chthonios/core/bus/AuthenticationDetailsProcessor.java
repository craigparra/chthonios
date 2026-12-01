package org.chthonios.core.bus;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.AUTHENTICATION_DETAILS_PROCESSOR;
import static org.chthonios.core.conf.Properties.EXCHANGE_PROPERTY_AUTH_DETAILS;

/**
 * <p>Processor that {@link ThreadLocalState} to avoid the bus-wide passing of
 * authentication headers (x-chth-iam-auth-subject and x-chth-iam-auth-details) defined in {@link Headers}.</p>
 *
 * <p>The processor is added to authenticated service routes, to enable the unmarshalling of authentication details where required for policy
 * logic beyond the features of the policy gateway.</p>
 *
 * @since 1.0.0
 */
@Component(value = AUTHENTICATION_DETAILS_PROCESSOR)
public class AuthenticationDetailsProcessor implements Processor {

    ObjectMapper objectMapper;

    /**
     * Returns the {@link ObjectMapper} used for deserialising authentication details.
     *
     * @return The configured Jackson {@link ObjectMapper} instance
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    /**
     * Sets the {@link ObjectMapper} used for deserialising authentication details.
     *
     * @param objectMapper The Jackson {@link ObjectMapper} to inject
     */
    @Autowired
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Processes an exchange by extracting authentication details from the IAM auth headers,
     * deserialising them into an {@link AuthenticationDetails} object, and storing the subject
     * and details in both the exchange properties and {@link ThreadLocalState}.
     *
     * @param exchange The Camel {@link Exchange} containing IAM authentication headers
     * @throws Exception If the authentication details cannot be deserialised
     */
    public void process(Exchange exchange) throws Exception {
        String auth = exchange.getMessage().getHeader(IAM_AUTH_DETAILS, String.class);
        String passphrase = exchange.getMessage().getHeader(IAM_PASSPHRASE, String.class);

        ThreadLocalState.headers.get().remove(IAM_AUTH_DETAILS);
        ThreadLocalState.headers.get().remove(IAM_AUTH_SUBJECT);
        ThreadLocalState.headers.get().remove(IAM_PASSPHRASE);

        if (StringUtils.isNotEmpty(auth)) {
            var authenticationDetails = objectMapper.readValue(auth, new TypeReference<AuthenticationDetails>(){});
            exchange.setProperty(EXCHANGE_PROPERTY_AUTH_DETAILS, authenticationDetails);

            String subject = exchange.getMessage().getHeader(IAM_AUTH_SUBJECT, String.class);
            ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, subject);
            ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, auth);
        }
        if (StringUtils.isNotEmpty(passphrase)) ThreadLocalState.headers.get().put(IAM_PASSPHRASE, passphrase);
    }
}

