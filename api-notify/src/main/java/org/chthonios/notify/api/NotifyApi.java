package org.chthonios.notify.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.notify.bus.NotifyRoutes;
import org.chthonios.notify.bus.NotifyRoutes.Reply;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/**
 * HTTP entry to notifications and type administration. Each route hands the checked caller and the request's
 * correlation ID to {@link NotifyRoutes}; the peer exchange relays a cluster peer's bus request to the local consumer.
 */
@RestController
public final class NotifyApi {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final NotifyRoutes routes;
    private final ProducerTemplate producer;
    private final ClusterPassphrases keys;
    private final boolean http;

    /** Creates the API over the same operations as the queue. */
    public NotifyApi(NotifyRoutes routes, ProducerTemplate producer, ClusterPassphrases keys, HttpAddresses addresses) {
        this.routes = routes;
        this.producer = producer;
        this.keys = keys;
        http = addresses.httpMode();
    }

    /** Returns the authenticated caller, or null. */
    static AuthenticationDetails caller(Authentication principal) {
        return principal != null && principal.isAuthenticated()
                && principal.getPrincipal() instanceof AuthenticationDetails caller ? caller : null;
    }

    /** Sends a notification. Needs {@code user:notify}; the body may be up to 256 KiB and is never echoed. */
    @PostMapping("/notify")
    public void notify(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var bytes = request.getInputStream().readNBytes(NotifyRoutes.MAX_NOTIFY_BYTES + 1);
        write(response, routes.execute(caller, "notify", bytes, correlation(request)), false);
    }

    /** The caller's realm's effective types. Needs {@code user:notify:admin}. */
    @GetMapping("/notify/types")
    public void types(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        write(response, routes.execute(caller(principal), "types", JSON.writeValueAsBytes(JSON.createObjectNode()),
                correlation(request)), false);
    }

    /** Replaces {@code <service>/<event>} for the caller's realm. The body is a type definition and nothing else. */
    @PutMapping("/notify/types/{service}/{event}")
    public void overrideType(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                             @PathVariable("service") String service, @PathVariable("event") String event)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("type", service + "/" + event);
        try {
            var bytes = request.getInputStream().readNBytes(NotifyRoutes.MAX_BYTES + 1);
            if (bytes.length > NotifyRoutes.MAX_BYTES) throw new IllegalArgumentException();
            var body = STRICT.readTree(bytes);
            if (body == null || !body.isObject()) throw new IllegalArgumentException();
            command.set("definition", body);
        } catch (IllegalArgumentException | JacksonException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "overrideType", JSON.writeValueAsBytes(command), correlation(request)),
                false);
    }

    /** Returns {@code <service>/<event>} to configuration for the caller's realm; 404 when it had no override. */
    @DeleteMapping("/notify/types/{service}/{event}")
    public void clearType(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                          @PathVariable("service") String service, @PathVariable("event") String event)
            throws IOException {
        var command = JSON.createObjectNode().put("type", service + "/" + event);
        write(response, routes.execute(caller(principal), "clearType", JSON.writeValueAsBytes(command),
                correlation(request)), false);
    }

    /** The ID the security chain gave this request: the caller's, or a new one. */
    private static String correlation(HttpServletRequest request) {
        return request.getAttribute(CORRELATION_ID) instanceof String id ? id : UUID.randomUUID().toString();
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @PostMapping("/notify/exchange/notify")
    public void exchange(HttpServletRequest request, HttpServletResponse response, @RequestHeader HttpHeaders headers)
            throws IOException {
        if (!http) {
            response.setStatus(404);
            return;
        }
        if (headers.getOrEmpty(CLUSTER_PASSPHRASE).size() != 1 || !keys.accepts(headers.getFirst(CLUSTER_PASSPHRASE))) {
            response.setStatus(401);
            return;
        }
        String correlation = headers.getFirst(CORRELATION_ID);
        if (correlation == null || correlation.isBlank()) correlation = UUID.randomUUID().toString();
        response.setHeader(CORRELATION_ID, correlation);
        try {
            write(response, relay(headers, correlation, request), true);
        } catch (RuntimeException failed) {
            response.setStatus(502);
        }
    }

    private Reply relay(HttpHeaders headers, String correlation, HttpServletRequest request) throws IOException {
        var bytes = request.getInputStream().readNBytes(NotifyRoutes.limit(headers.getFirst(NOTIFY_OPERATION)) + 1);
        var exchange = producer.request(routes.consumerUri(), input -> {
            var message = input.getMessage();
            message.setHeader(CORRELATION_ID, correlation);
            message.setHeader(IAM_TOKEN, headers.getFirst(IAM_TOKEN));
            message.setHeader(NOTIFY_OPERATION, headers.getFirst(NOTIFY_OPERATION));
            message.setBody(bytes);
        });
        var message = exchange.getMessage();
        if (exchange.isFailed() || !correlation.equals(message.getHeader(CORRELATION_ID))
                || !(message.getHeader(NOTIFY_STATUS) instanceof String status) || !status.matches("200|[45][0-9]{2}")
                || !(message.getBody() instanceof String body)) throw new IllegalStateException();
        return new Reply(Integer.parseInt(status), body);
    }

    private static void write(HttpServletResponse response, Reply reply, boolean peer) throws IOException {
        if (!peer && reply.status() == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setHeader(NOTIFY_STATUS, Integer.toString(reply.status()));
        response.setStatus(peer ? 200 : reply.status());
        response.setContentType("application/json");
        response.getOutputStream().write(reply.json().getBytes(UTF_8));
    }
}
