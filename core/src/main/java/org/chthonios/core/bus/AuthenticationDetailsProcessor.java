package org.chthonios.core.bus;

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
 * Restores an already checked identity from a trusted queue or topic. Events carry the grants of
 * the original request and can arrive after its token has expired.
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
     * Runs synchronous processors in a fresh thread context and restores the calling context on exit.
     * A direct endpoint can share its thread with a caller that has a different identity. A JMS producer
     * can resume on another thread, so a scope must end before forwarding the exchange.
     *
     * @param steps processors that share this request's state
     * @return the processor to install on the route
     */
    public static Processor isolated(Processor... steps) {
        return exchange -> {
            var outer = ThreadLocalState.headers.get();
            ThreadLocalState.headers.remove();
            try {
                for (var step : steps) step.process(exchange);
            } finally {
                ThreadLocalState.headers.set(outer);
            }
        };
    }

    /** Restores the trusted subject, details and optional passphrase for this operation. */
    @Override
    public void process(Exchange exchange) {
        var state = ThreadLocalState.headers.get();
        state.remove(IAM_AUTH_DETAILS);
        state.remove(IAM_AUTH_SUBJECT);
        state.remove(IAM_PASSPHRASE);
        exchange.removeProperty(EXCHANGE_PROPERTY_AUTH_DETAILS);

        var message = exchange.getMessage();
        String auth = message.getHeader(IAM_AUTH_DETAILS, String.class);
        if (StringUtils.isNotEmpty(auth)) {
            var details = objectMapper.readValue(auth, AuthenticationDetails.class);
            if (details != null) {
                // Preserve the signed evidence reference for later lookup, even after token expiry.
                // Reserialising also upgrades old events, whose roles now limit group lookups.
                exchange.setProperty(EXCHANGE_PROPERTY_AUTH_DETAILS, details);
                state.put(IAM_AUTH_DETAILS, objectMapper.writeValueAsString(details));
                state.put(IAM_AUTH_SUBJECT, details.name());
            }
        }
        String passphrase = message.getHeader(IAM_PASSPHRASE, String.class);
        // An explicit empty credential must not be mistaken for an anonymous navigation.
        if (passphrase != null) state.put(IAM_PASSPHRASE, passphrase);
    }
}
