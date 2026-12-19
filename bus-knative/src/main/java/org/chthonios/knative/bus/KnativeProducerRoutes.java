package org.chthonios.knative.bus;

import jakarta.annotation.PreDestroy;
import org.apache.camel.ExchangePattern;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Sends queued events to their Knative connections. */
@Component
@EnableConfigurationProperties(KnativeProperties.class)
public class KnativeProducerRoutes extends RouteBuilder {
    private static final Logger LOG = LoggerFactory.getLogger(KnativeProducerRoutes.class);
    private static final String QUEUE = "seda:knative-producer?size=1000&failIfNoConsumers=true"
            + "&waitForTaskToComplete=Never&blockWhenFull=false&purgeWhenStopping=true";
    private final AtomicLong failures = new AtomicLong();
    private final KnativeProperties properties;
    private HttpClient client;

    /** Creates the route with the configured connections. */
    public KnativeProducerRoutes(KnativeProperties properties) {
        this.properties = properties;
    }

    private record Delivery(String connection, Map<String, String> headers, HttpRequest.BodyPublisher body) {
        @Override
        public String toString() {
            return "Delivery[redacted]";
        }
    }

    /** Queues an event for a connection. Fails when the queue refuses it. */
    public static void enqueue(ProducerTemplate producer, String connection, Publication event) {
        var delivery = new Delivery(connection, BinaryCloudEvents.headers(event), BinaryCloudEvents.encode(event));
        try {
            producer.sendBody(QUEUE, ExchangePattern.InOnly, delivery);
        } catch (RuntimeException rejected) {
            throw new IllegalStateException("Knative producer queue rejected publication");
        }
    }

    @Override
    public void configure() {
        if (properties.connections().isEmpty()) return;
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build();
        errorHandler(noErrorHandler());
        from(QUEUE).routeId("knative-producer")
                .process(exchange -> post(exchange.getMessage().getBody(Delivery.class)));
    }

    private void post(Delivery delivery) {
        try {
            var connection = properties.connections().get(delivery.connection());
            var request = HttpRequest.newBuilder(connection.url()).timeout(Duration.ofSeconds(15))
                    .POST(delivery.body());
            delivery.headers().forEach(request::header);
            if (connection.authorization() != null) request.header("Authorization", connection.authorization());
            int status = client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status >= 200 && status < 300) return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failed) {
            // Exceptions may contain deployment URLs or header values.
        }
        LOG.warn("Knative HTTP delivery failed");
        failures.incrementAndGet();
    }

    /** Returns how many events could not be sent. */
    public long failureCount() {
        return failures.get();
    }

    /** Stops the HTTP client. */
    @PreDestroy
    public void close() {
        if (client != null) client.shutdownNow();
    }
}
