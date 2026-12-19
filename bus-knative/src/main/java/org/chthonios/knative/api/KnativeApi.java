package org.chthonios.knative.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.camel.ProducerTemplate;
import org.chthonios.knative.bus.BinaryCloudEvents;
import org.chthonios.knative.bus.KnativeConsumerRoutes;
import org.chthonios.knative.conf.KnativeIngress;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.knative.conf.KnativeProperties.DEFAULT_PATH;
import static org.chthonios.knative.conf.KnativeProperties.RECEIVER;

/** Receives CloudEvents from Knative. */
@Hidden
@RestController
@ConditionalOnProperty(prefix = RECEIVER, name = "enabled", havingValue = "true")
public class KnativeApi {
    private final KnativeIngress ingress;
    private final ProducerTemplate producer;
    private final int maxBytes;

    /** Creates the receiver with its size limit. */
    public KnativeApi(KnativeProperties properties, KnativeIngress ingress, ProducerTemplate producer) {
        this.ingress = ingress;
        this.producer = producer;
        maxBytes = properties.receiver().maxBytes();
    }

    /** Checks an event's credentials, size and content, and queues it. */
    @PostMapping("${" + RECEIVER + ".path:" + DEFAULT_PATH + "}")
    public ResponseEntity<Void> receive(HttpServletRequest request) {
        var credentials = Collections.list(request.getHeaders("Authorization"));
        if (credentials.size() != 1) return ResponseEntity.status(403).build();
        if (request.getHeader("Content-Encoding") != null) return ResponseEntity.status(415).build();
        if (request.getContentLengthLong() > maxBytes) return ResponseEntity.status(413).build();

        byte[] body;
        Publication event;
        try {
            var headers = new HashMap<String, List<String>>();
            request.getHeaderNames().asIterator().forEachRemaining(name ->
                    headers.put(name, Collections.list(request.getHeaders(name))));
            var incoming = BinaryCloudEvents.parseHeaders(headers);
            if (!ingress.verify(credentials.getFirst(), incoming.source())) return ResponseEntity.status(403).build();
            body = request.getInputStream().readNBytes(maxBytes + 1);
            if (body.length > maxBytes) return ResponseEntity.status(413).build();
            event = incoming.decode(body);
        } catch (IOException | IllegalArgumentException malformed) {
            return ResponseEntity.badRequest().build();
        }
        try {
            KnativeConsumerRoutes.enqueue(producer, event, new String(body, UTF_8));
            return ResponseEntity.accepted().build();
        } catch (RuntimeException rejected) {
            return ResponseEntity.status(503).build();
        }
    }
}
