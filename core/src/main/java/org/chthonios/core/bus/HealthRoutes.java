package org.chthonios.core.bus;
import org.apache.camel.builder.RouteBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.EXCEPTION_PROCESSOR;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Route definitions for the Health service, including:</p>
 *
 * <p>  PUBLIC.QUEUE.SERVICE.HEALTH.V1.{@literal <}CATEGORY{@literal >}</p>
 *
 * <p>The Health service returns an "Ok", indicating the scoped deployment context
 * (such as an individual microservice, deployment-bundle or complete monolith)
 * is able to receive and process requests across the service bus.</p>
 *
 * <p>Health requests are scoped to the receiving deployment context with a service "category",
 * appended as a suffix to the queue address, segregating requests to the individual
 * calling context - any load-balanced deployment replicas in a cohort may respond.</p>
 *
 * @since 1.0.0
 */
@Component
public class HealthRoutes extends RouteBuilder {

    @Value(HEALTH_QUEUE_ID) private String queueId;
    @Value(HEALTH_QUEUE_URI) private String queueUri;


    /**
     * Configures the health check route that listens on a category-scoped queue and
     * responds with a constant {@code "Ok"} body, indicating the deployment context
     * is ready to receive requests.
     *
     * @throws Exception If route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .process(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.queueUri)
                .id(this.queueId)
                .description("Health Check")
                .setBody().constant("\"Ok\"");

    }
}
