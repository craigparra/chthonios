package org.chthonios.cli.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.*;

/**
 * Apache Camel route builder for the Chthonios CLI service.
 *
 * <p>Consumes messages from the configured CLI JMS queue and routes them
 * through correlation and CLI processing beans.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
class CliRoute extends AbstractProcessor {

    @Value(CLI_QUEUE_ID)
    private String id;
    @Value(CLI_QUEUE_URI)
    private String uri;

    @Override
    /**
     * {@inheritDoc}
     *
     * <p>Declares the onException handler and defines the route from the CLI queue
     * through {@code CorrelationProcessor} and {@code CliProcessor}.
     *
     * @throws Exception if route configuration fails
     */
    public void configure() throws Exception {
        onException(Exception.class)
                .bean("ExceptionProcessor")
                .continued(true);

        from(this.uri)
                .id(this.id)
                .description("Chthonios CLI Service")
                .bean("CorrelationProcessor")
                .bean("CliProcessor");
    }


    @Override
    /**
     * {@inheritDoc}
     *
     * <p>No-op implementation; processing is handled by the {@code CliProcessor} bean.
     *
     * @param exchange the Camel exchange
     * @throws Exception if processing fails
     */
    public void process(Exchange exchange) throws Exception {

    }
}
