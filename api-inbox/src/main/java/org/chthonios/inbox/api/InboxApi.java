package org.chthonios.inbox.api;

import org.chthonios.core.model.inbox.Notification;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.InboxPage;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Hidden;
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
@Tag(name = "Inbox Service", description = "Messages kept for a person or a named inbox until they are read, dismissed or acknowledged.")
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from a realm that is not trusted",
        content = @Content)
@ApiResponse(responseCode = "403", description = "The token is for another service, or lacks the scope that this needs",
        content = @Content)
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
    @Operation(summary = "Delivers a message to an inbox",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "The inbox and the message, of at most 64 KiB",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = DeliverBody.class))))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = InboxReceipt.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid", content = @Content)
    @ApiResponse(responseCode = "415", description = "The body is not JSON", content = @Content)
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
    @Operation(operationId = "listMessages", summary = "Lists the messages of an inbox, newest first",
            description = "Dismissed messages are left out. A page may be short: continue while nextBefore is set")
    @Parameter(name = "limit", in = ParameterIn.QUERY, description = "The most messages to return", schema = @Schema(type = "integer", minimum = "1", maximum = "500", defaultValue = "50"))
    @Parameter(name = "before", in = ParameterIn.QUERY, description = "The nextBefore value of the previous page", schema = @Schema(type = "integer", format = "int64", minimum = "1"))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = InboxPage.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is invalid", content = @Content)
    @GetMapping({ME, NAMED})
    public void list(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                     @Parameter(description = "The inbox's name") @PathVariable(name = "name", required = false) String name) throws IOException {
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
    @Operation(operationId = "getMessage", summary = "Gets a message")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = InboxView.class)))
    @ApiResponse(responseCode = "400", description = "The ID is invalid", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such message in this inbox", content = @Content)
    @GetMapping({ME + "/{id}", NAMED + "/{id}"})
    public void get(HttpServletResponse response, Authentication principal,
                    @Parameter(description = "The inbox's name") @PathVariable(name = "name", required = false) String name,
                    @Parameter(description = "The message's ID", schema = @Schema(type = "string", format = "uuid")) @PathVariable("id") String id) throws IOException {
        item(response, principal, name, id, "get");
    }

    /** Marks a message as seen, dismissed, restored or acknowledged. */
    @Operation(operationId = "actOnMessage", summary = "Marks a message as seen, dismissed, restored or acknowledged",
            description = "Seen and dismissed are private to the caller. The first acknowledgment stands for everyone. There is no body")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = InboxView.class)))
    @ApiResponse(responseCode = "400", description = "The ID is invalid", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such message in this inbox", content = @Content)
    @PostMapping({ME + ACTION, NAMED + ACTION})
    public void act(HttpServletResponse response, Authentication principal,
                    @Parameter(description = "The inbox's name") @PathVariable(name = "name", required = false) String name,
                    @Parameter(description = "The message's ID", schema = @Schema(type = "string", format = "uuid")) @PathVariable("id") String id, @Parameter(description = "What to do", schema = @Schema(type = "string",
                            allowableValues = {"seen", "dismiss", "restore", "acknowledge"})) @PathVariable("action") String action) throws IOException {
        item(response, principal, name, id, action);
    }

    private void item(HttpServletResponse response, Authentication principal, String name, String id, String operation)
            throws IOException {
        var command = JSON.createObjectNode().put("target", target(name)).put("id", id);
        write(response, routes.execute(caller(principal), operation, JSON.writeValueAsBytes(command)), false);
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @Hidden // For cluster peers only.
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

    /** The body that delivers a message, for the API description. */
    @Schema(requiredProperties = {"target", "message"})
    private record DeliverBody(@Schema(description = "me, or named: and the name of an inbox", example = "named:ops") String target,
                               Notification message) {}
}
