package org.chthonios.core.bus;

import org.chthonios.core.lang.ThreadLocalState;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.CORRELATION_PROCESSOR;

/**
 * <p>Processor that {@link ThreadLocalState} to avoid the bus-wide passing of
 * correlation identifier headers (x-alt-soa-correlation-id) defined in {@link Headers}.</p>
 *
 * <p>The processor is added to most service routes, to enable the logging and tracking of requests (messages) across
 * the bus.</p>
 *
 * @since 1.0.0
 */
@Component(value = CORRELATION_PROCESSOR)
public class CorrelationProcessor implements Processor {

    Logger logger = LoggerFactory.getLogger(CorrelationProcessor.class);

    /**
     * Processes an exchange by ensuring a correlation identifier is present. If the exchange
     * does not carry a correlation ID header, a new UUID is generated and assigned. The
     * correlation ID is stored in {@link ThreadLocalState} for propagation across the bus.
     *
     * @param exchange The Camel {@link Exchange} to process
     * @throws Exception If processing fails
     */
    public void process(Exchange exchange) throws Exception {
        if (StringUtils.isEmpty((String) exchange.getMessage().getHeader(CORRELATION_ID))) {
            exchange.getMessage().setHeader(CORRELATION_ID, UUID.randomUUID().toString());
            ThreadLocalState.headers.get().put(CORRELATION_ID, (String) exchange.getMessage().getHeader(CORRELATION_ID));
            logger.info("Created {} as {} at route {}",CORRELATION_ID, exchange.getMessage().getHeader(CORRELATION_ID), exchange.getFromRouteId());
        } else {
            logger.info("Passed {} {} at route {}", CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID), exchange.getFromRouteId());
            ThreadLocalState.headers.get().put(CORRELATION_ID, (String) exchange.getMessage().getHeader(CORRELATION_ID));
        }
    }
}
