package org.chthonios.iac.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRegistry;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;

/**
 * Camel processor that unmarshals an IAC resource event body from JSON to a typed {@link Resource}.
 *
 * <p>Deserialises the incoming JSON body into a {@link Resource} instance,
 * converts it to its specific subtype via {@link ResourceRegistry#convertResourceType},
 * and stamps the resource identifier from the IAC event header.</p>
 *
 * @since 1.0.0
 */
@Component(value = "ResourceEventUnmarshaller")
public class ResourceEventUnmarshaller extends AbstractProcessor implements Processor {

    @Autowired
    private ResourceRegistry resourceRegistry;

    private final Logger logger = LoggerFactory.getLogger(ResourceEventUnmarshaller.class);

    /**
     * Unmarshals the exchange body from JSON to a typed {@link Resource} and sets
     * the resource ID from the exchange header.
     *
     * @param exchange the Camel exchange carrying the serialised IAC event and headers
     * @throws Exception if deserialisation or type conversion fails
     */
    public void process(Exchange exchange) throws Exception {
        var event = String.format("%s/%s/%s/%s",
                exchange.getIn().getHeader(IAC_EVENT_API_VERSION, String.class),
                exchange.getIn().getHeader(IAC_EVENT_KIND, String.class),
                exchange.getIn().getHeader(IAC_EVENT_NAME, String.class),
                exchange.getIn().getHeader(IAC_EVENT_VERB, String.class));

        logger.info("Unmarshalling x-chth-correlation-id {} resource event \"{}\".", exchange.getMessage().getHeader(CORRELATION_ID), event);
        var body = getBody(exchange, new TypeReference<Resource>(){});
        body = resourceRegistry.convertResourceType(body);
        body.setId(exchange.getMessage().getHeader(IAC_EVENT_RESOURCE_ID, String.class));
        exchange.getIn().setBody(body);
        logger.info("Completed x-chth-correlation-id {} verb \"{}\".", exchange.getMessage().getHeader(CORRELATION_ID), event);
    }
}
