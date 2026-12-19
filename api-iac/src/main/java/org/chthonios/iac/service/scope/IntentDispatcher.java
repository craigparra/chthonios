package org.chthonios.iac.service.scope;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.chthonios.knative.bus.BinaryCloudEvents;
import org.chthonios.knative.conf.KnativeProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** A 2xx acknowledges a send. Crashes/timeouts can repeat it. Recipients must
 * deduplicate by CloudEvent source and ID to avoid repeated external effects. */
@Component
final class IntentDispatcher implements AutoCloseable {
    /** Sends committed intents to their destinations. */
    @FunctionalInterface interface Receiver extends AutoCloseable {
        /** Sends one intent. Throws when the destination does not accept it. */
        void send(ScopeIntent intent) throws Exception;
        /** Releases the receiver's resources. */
        default void close() {}
    }
    private final IntentStore store;
    private final int maximum;
    private final long lease;
    private final long retry;
    private final Receiver receiver;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("iac-intents").inheritInheritableThreadLocals(false).factory());

    @Autowired
    IntentDispatcher(IntentStore store, KnativeProperties properties,
                     @Value("${chthonios.service.iac.scope.delivery.attempts:5}") int maximum,
                     @Value("${chthonios.service.iac.scope.delivery.lease-ms:30000}") long lease,
                     @Value("${chthonios.service.iac.scope.delivery.retry-ms:5000}") long retry) {
        this(store, new HttpReceiver(properties),maximum,lease,retry);
    }

    IntentDispatcher(IntentStore store, Receiver receiver, int maximum, long lease, long retry) {
        this.store = store;
        this.receiver = receiver;
        if (maximum < 1 || lease <= 15000 || retry < 1) throw new IllegalArgumentException("Invalid delivery settings");
        this.maximum = maximum;
        this.lease = lease;
        this.retry = retry;
    }

    /** Starts looking for due intents every second. */
    @EventListener(ApplicationReadyEvent.class)
    void start() {
        worker.scheduleWithFixedDelay(() -> {
            try { dispatchNext(); }
            catch (RuntimeException failure) {
                // Keep polling after a transient database error. Never log payloads or endpoints.
                org.slf4j.LoggerFactory.getLogger(IntentDispatcher.class).warn("IAC intent dispatch unavailable");
            }
        },0,1000,TimeUnit.MILLISECONDS);
    }

    /** Sends the next due intent and records the result. Returns false when none is due. */
    boolean dispatchNext() {
        var claim = store.claim(maximum,lease);
        if (claim == null) return false;
        boolean delivered = false;
        try {
            receiver.send(claim.intent());
            delivered = true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failed) {
            // The recipient may have accepted the event before losing the response.
        }
        store.finish(claim,delivered ? "delivered" : claim.attempt() >= maximum ? "failed" : "pending",retry);
        return true;
    }

    /** Stops the dispatcher and closes its receiver. */
    @PreDestroy public void close() {
        worker.shutdownNow();
        receiver.close();
    }

    private static final class HttpReceiver implements Receiver {
        final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        final KnativeProperties properties;
        HttpReceiver(KnativeProperties properties) { this.properties = properties; }

        /** Stops the HTTP client. */
        public void close() { client.shutdownNow(); }

        /**
         * Sends an intent as a binary CloudEvent. Refuses to send if the connection's address changed after the intent
         * was stored.
         */
        public void send(ScopeIntent intent) throws Exception {
            var connection = properties.connections().get(intent.connection());
            if (connection == null || !intent.endpointDigest().equals(DigestUtils.sha256Hex(connection.url().toString())))
                throw new IOException("Destination changed");
            var request = HttpRequest.newBuilder(connection.url()).timeout(Duration.ofSeconds(15))
                    .POST(BinaryCloudEvents.encode(intent.event()));
            BinaryCloudEvents.headers(intent.event()).forEach(request::header);
            if (connection.authorization()!=null) request.header("Authorization",connection.authorization());
            int status = client.send(request.build(),HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status < 200 || status >= 300) throw new IOException("Delivery not acknowledged");
        }
    }
}
