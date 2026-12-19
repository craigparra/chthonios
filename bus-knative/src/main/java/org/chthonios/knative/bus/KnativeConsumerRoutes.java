package org.chthonios.knative.bus;

import org.apache.camel.ExchangePattern;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;

/** Passes received events from the queue to their topic. */
@Component
@EnableConfigurationProperties(KnativeProperties.class)
public class KnativeConsumerRoutes extends RouteBuilder {
    private static final String QUEUE = "seda:knative-consumer?size=1000&failIfNoConsumers=true"
            + "&waitForTaskToComplete=Never&blockWhenFull=false&purgeWhenStopping=true";
    private final KnativeProperties.Receiver receiver;

    /** Creates the route with the receiver's settings. */
    public KnativeConsumerRoutes(KnativeProperties properties) {
        receiver = properties.receiver();
    }

    /** Queues a received event. */
    public static void enqueue(ProducerTemplate producer, Publication event, String json) {
        var headers = new HashMap<String, Object>(BinaryCloudEvents.logicalHeaders(event));
        producer.sendBodyAndHeaders(QUEUE, ExchangePattern.InOnly, json, headers);
    }

    @Override
    public void configure() {
        if (!receiver.enabled()) return;
        errorHandler(noErrorHandler());
        from(QUEUE).routeId("knative-consumer").to(receiver.topic());
    }
}
