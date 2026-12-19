package org.chthonios.inbox.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.inbox.bus.InboxRoutes;
import org.chthonios.inbox.bus.InboxRoutes.Reply;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Serves inboxes over HTTP, and the HTTP form of the inbox queue. */
@RestController
public final class InboxApi {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String ME = "/inbox/me/messages";
    private static final String NAMED = "/inbox/inboxes/{name}/messages";
    private static final String ACTION = "/{id}/{action:seen|dismiss|restore|acknowledge}";
    private final InboxRoutes routes;
    private final ProducerTemplate producer;
    private final ClusterPassphrases keys;
    private final boolean http;

    /** Creates the API over the same operations as the queue. */
    public InboxApi(InboxRoutes routes, ProducerTemplate producer, ClusterPassphrases keys, HttpAddresses addresses) {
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

    /** Returns the target for an inbox name, or the caller's own inbox. */
    static String target(String name) { return name == null ? "me" : "named:" + name; }

    /** Delivers a notification to inboxes. */
    @PostMapping("/inbox/deliver")
    public void deliver(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
        } else if (request.getContentType() == null
                || !"application/json".equalsIgnoreCase(request.getContentType().split(";", 2)[0].strip())) {
            write(response, Reply.refused(415), false);
        } else {
            write(response, routes.execute(caller, "deliver",
                    request.getInputStream().readNBytes(InboxRoutes.MAX_BYTES + 1)), false);
        }
    }

    /** Lists one page of an inbox. */
    @GetMapping({ME, NAMED})
    public void list(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                     @PathVariable(name = "name", required = false) String name) throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("target", target(name));
        try {
            for (String parameter : new String[]{"limit", "before"}) {
                var values = request.getParameterValues(parameter);
                if (values == null) continue;
                if (values.length != 1) throw new IllegalArgumentException();
                command.put(parameter, Long.parseLong(values[0]));
            }
        } catch (IllegalArgumentException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "list", JSON.writeValueAsBytes(command)), false);
    }

    /** Returns one message. */
    @GetMapping({ME + "/{id}", NAMED + "/{id}"})
    public void get(HttpServletResponse response, Authentication principal,
                    @PathVariable(name = "name", required = false) String name,
                    @PathVariable("id") String id) throws IOException {
        item(response, principal, name, id, "get");
    }

    /** Marks a message as seen, dismissed, restored or acknowledged. */
    @PostMapping({ME + ACTION, NAMED + ACTION})
    public void act(HttpServletResponse response, Authentication principal,
                    @PathVariable(name = "name", required = false) String name,
                    @PathVariable("id") String id, @PathVariable("action") String action) throws IOException {
        item(response, principal, name, id, action);
    }

    private void item(HttpServletResponse response, Authentication principal, String name, String id, String operation)
            throws IOException {
        var command = JSON.createObjectNode().put("target", target(name)).put("id", id);
        write(response, routes.execute(caller(principal), operation, JSON.writeValueAsBytes(command)), false);
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @PostMapping("/inbox/exchange/inbox")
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
        var bytes = request.getInputStream().readNBytes(InboxRoutes.MAX_BYTES + 1);
        var exchange = producer.request(routes.consumerUri(), input -> {
            var message = input.getMessage();
            message.setHeader(CORRELATION_ID, correlation);
            message.setHeader(IAM_TOKEN, headers.getFirst(IAM_TOKEN));
            message.setHeader(INBOX_OPERATION, headers.getFirst(INBOX_OPERATION));
            message.setBody(bytes);
        });
        var message = exchange.getMessage();
        if (exchange.isFailed() || !correlation.equals(message.getHeader(CORRELATION_ID))
                || !(message.getHeader(INBOX_STATUS) instanceof String status) || !status.matches("200|[45][0-9]{2}")
                || !(message.getBody() instanceof String body)) throw new IllegalStateException();
        return new Reply(Integer.parseInt(status), body);
    }

    private static void write(HttpServletResponse response, Reply reply, boolean peer) throws IOException {
        if (!peer && reply.status() == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setHeader(INBOX_STATUS, Integer.toString(reply.status()));
        response.setStatus(peer ? 200 : reply.status());
        response.setContentType("application/json");
        response.getOutputStream().write(reply.json().getBytes(UTF_8));
    }
}
