package org.chthonios.message.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.message.bus.MessageRoutes;
import org.chthonios.message.bus.MessageRoutes.Reply;
import org.chthonios.message.resolve.HeaderIndex;
import org.chthonios.message.resolve.MessageResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Sends messages over HTTP, and serves the HTTP form of the message queue. */
@RestController
public final class MessageApi {
    private final MessageRoutes routes;
    private final ProducerTemplate producer;
    private final ClusterPassphrases keys;
    private final boolean http;

    /** Creates the API over the same operations as the queue. */
    public MessageApi(MessageRoutes routes, ProducerTemplate producer, ClusterPassphrases keys, HttpAddresses addresses) {
        this.routes = routes;
        this.producer = producer;
        this.keys = keys;
        http = addresses.httpMode();
    }

    /** Sends a message for an authenticated caller. */
    @PostMapping("/message/send")
    public void send(HttpServletRequest request, HttpServletResponse response, @RequestHeader HttpHeaders headers,
                     Authentication principal) throws IOException {
        if (principal == null || !principal.isAuthenticated()
                || !(principal.getPrincipal() instanceof AuthenticationDetails caller)) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            write(response, Reply.refused(401), false);
            return;
        }
        var correlation = (String) request.getAttribute(CORRELATION_ID);
        write(response, routes.send(caller, correlation, request.getInputStream().readNBytes(MessageRoutes.MAX_BYTES + 1),
                request.getContentType(), headers.headerSet()), false);
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @PostMapping("/message/exchange/message")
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
        Reply reply;
        try {
            reply = relay(headers, correlation, request);
        } catch (MessageResolver.Invalid invalid) {
            reply = Reply.invalid(invalid.errors());
        } catch (RuntimeException failed) {
            response.setStatus(502);
            return;
        }
        write(response, reply, true);
    }

    private Reply relay(HttpHeaders headers, String correlation, HttpServletRequest request) throws IOException {
        var metadata = HeaderIndex.capture(headers.headerSet());
        var bytes = request.getInputStream().readNBytes(MessageRoutes.MAX_BYTES + 1);
        var exchange = producer.request(routes.consumerUri(), input -> {
            var message = input.getMessage();
            metadata.forEach(message::setHeader);
            message.setHeader(CORRELATION_ID, correlation);
            message.setHeader(IAM_TOKEN, headers.getFirst(IAM_TOKEN));
            message.setBody(bytes);
        });
        var message = exchange.getMessage();
        if (exchange.isFailed() || !correlation.equals(message.getHeader(CORRELATION_ID))
                || !(message.getHeader(MESSAGE_STATUS) instanceof String status) || !status.matches("200|[45][0-9]{2}")
                || !(message.getBody() instanceof String body)) throw new IllegalStateException();
        return new Reply(Integer.parseInt(status), body);
    }

    private static void write(HttpServletResponse response, Reply reply, boolean peer) throws IOException {
        response.setHeader(MESSAGE_STATUS, Integer.toString(reply.status()));
        response.setStatus(peer ? 200 : reply.status());
        response.setContentType("application/json");
        response.getOutputStream().write(reply.json().getBytes(UTF_8));
    }
}
