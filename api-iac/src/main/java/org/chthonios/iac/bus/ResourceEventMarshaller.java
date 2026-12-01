package org.chthonios.iac.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;

/**
 * Camel processor that marshals an IAC resource event body to JSON.
 *
 * <p>Reads the IAC event headers (apiVersion, kind, name, verb) for
 * logging, then serialises the exchange body to a JSON string and sets
 * it back on the message.</p>
 *
 * @since 1.0.0
 */
@Component(value = "ResourceEventMarshaller")
public class ResourceEventMarshaller extends AbstractProcessor implements Processor {

    private final Logger logger = LoggerFactory.getLogger(ResourceEventMarshaller.class);

    /**
     * Marshals the exchange body to JSON for downstream processing.
     *
     * @param exchange the Camel exchange carrying the IAC event headers and body
     * @throws Exception if JSON serialisation fails
     */
    public void process(Exchange exchange) throws Exception {
        var event = String.format("%s/%s/%s/%s",
                exchange.getIn().getHeader(IAC_EVENT_API_VERSION, String.class),
                exchange.getIn().getHeader(IAC_EVENT_KIND, String.class),
                exchange.getIn().getHeader(IAC_EVENT_NAME, String.class),
                exchange.getIn().getHeader(IAC_EVENT_VERB, String.class));

        logger.info("Marshalling x-chth-correlation-id {} resource event \"{}\".", exchange.getMessage().getHeader(CORRELATION_ID), event);
        exchange.getIn().setBody(toJSON(exchange.getMessage().getBody(Object.class)));
        logger.info("Completed x-chth-correlation-id {} verb \"{}\".", exchange.getMessage().getHeader(CORRELATION_ID), event);
    }
}
