package org.chthonios.user.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.user.bus.UserRoutes;
import org.chthonios.user.bus.UserRoutes.Reply;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Serves the directory, profiles and links over HTTP, and the HTTP form of the user queue. */
@RestController
public final class UserApi {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");
    private static final String[] FACETS = {"department", "division", "company", "location"};
    private final UserRoutes routes;
    private final ProducerTemplate producer;
    private final ClusterPassphrases keys;
    private final boolean http;

    /** Creates the API over the same operations as the queue. */
    public UserApi(UserRoutes routes, ProducerTemplate producer, ClusterPassphrases keys, HttpAddresses addresses) {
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

    /** Searches the directory by text and facets. */
    @GetMapping("/user/directory")
    public void search(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode();
        try {
            String text = parameter(request, "q");
            if (text != null) command.put("q", text);
            for (String facet : FACETS) {
                String value = parameter(request, facet);
                if (value != null) command.withObjectProperty("facets").put(facet, value);
            }
            for (String number : new String[]{"page", "size"}) {
                String value = parameter(request, number);
                if (value != null) command.put(number, Integer.parseInt(value));
            }
        } catch (IllegalArgumentException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "search", JSON.writeValueAsBytes(command)), false);
    }

    /** Returns the values that a search can filter by. */
    @GetMapping("/user/directory/facets")
    public void facets(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "facets", JSON.createObjectNode());
    }

    /** Returns the reporting tree under a person. */
    @GetMapping("/user/directory/tree")
    public void tree(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode();
        try {
            String root = parameter(request, "root");
            if (root != null) command.put("root", root);
        } catch (IllegalArgumentException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "tree", JSON.writeValueAsBytes(command)), false);
    }

    /** Returns one person's card. */
    @GetMapping("/user/directory/cards/{subject}")
    public void card(HttpServletResponse response, Authentication principal, @PathVariable("subject") String subject)
            throws IOException {
        read(response, principal, "card", JSON.createObjectNode().put("subject", subject));
    }

    /** Returns one person's profile. */
    @GetMapping("/user/profiles/{subject}")
    public void profile(HttpServletResponse response, Authentication principal,
                        @PathVariable("subject") String subject) throws IOException {
        read(response, principal, "profile", JSON.createObjectNode().put("subject", subject));
    }

    /** Returns the caller's own profile. */
    @GetMapping("/user/me")
    public void me(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "me", JSON.createObjectNode());
    }

    /** Returns the caller's linked accounts. */
    @GetMapping("/user/me/links")
    public void links(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "links", JSON.createObjectNode());
    }

    /** Links the caller's own account that the identity provider vouches for. There is no body. */
    @PostMapping("/user/me/links/{instance}/attribute")
    public void linkAttribute(HttpServletResponse response, Authentication principal,
                              @PathVariable("instance") String instance) throws IOException {
        read(response, principal, "linkAttribute", JSON.createObjectNode().put("instance", instance));
    }

    /** The preferences and their version as the {@code ETag}: {@code "0"} when none are stored. */
    @GetMapping("/user/me/preferences")
    public void preferences(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "preferences", JSON.createObjectNode());
    }

    /** Replaces the preferences. {@code If-Match} must be exactly one quoted version: none is 428, any other 412. */
    @PutMapping("/user/me/preferences")
    public void savePreferences(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
        var tags = Collections.list(request.getHeaders(HttpHeaders.IF_MATCH));
        String version = tags.isEmpty() ? null
                : tags.size() == 1 && ETAG.matcher(tags.getFirst()).matches()
                ? tags.getFirst().substring(1, tags.getFirst().length() - 1) : "invalid";
        write(response, routes.execute(caller, "savePreferences", bytes, version), false);
    }

    /** Resets the preferences to the defaults; the {@code ETag} is the new version, never one used before. */
    @DeleteMapping("/user/me/preferences")
    public void resetPreferences(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "resetPreferences", JSON.createObjectNode());
    }

    /**
     * Resolves users and groups into addresses. Only a client with {@code user:resolve} may; the body may be up to
     * 256 KiB and is never echoed.
     */
    @PostMapping("/user/resolve")
    public void resolve(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_RESOLVE_BYTES + 1);
        write(response, routes.execute(caller, "resolve", bytes), false);
    }

    /** The body is {@code {"externalId": "..."}} and nothing else. */
    @PutMapping("/user/links/{subject}/{instance}")
    public void assertLink(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                           @PathVariable("subject") String subject, @PathVariable("instance") String instance)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("subject", subject).put("instance", instance);
        try {
            var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
            if (bytes.length > UserRoutes.MAX_BYTES) throw new IllegalArgumentException();
            var body = STRICT.readTree(bytes);
            if (body == null || !body.isObject() || body.size() != 1 || !body.path("externalId").isString())
                throw new IllegalArgumentException();
            command.put("externalId", body.get("externalId").stringValue());
        } catch (IllegalArgumentException | JacksonException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "assertLink", JSON.writeValueAsBytes(command)), false);
    }

    /** Suspends a person's link. */
    @PostMapping("/user/links/{subject}/{instance}/suspend")
    public void suspendLink(HttpServletResponse response, Authentication principal,
                            @PathVariable("subject") String subject, @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "suspendLink", JSON.createObjectNode().put("subject", subject)
                .put("instance", instance));
    }

    /** Removes a person's link. */
    @DeleteMapping("/user/links/{subject}/{instance}")
    public void revokeLink(HttpServletResponse response, Authentication principal,
                           @PathVariable("subject") String subject, @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "revokeLink", JSON.createObjectNode().put("subject", subject)
                .put("instance", instance));
    }

    /** The body is {@code {"target": "..."}} and nothing else. The target is never echoed. */
    @PutMapping("/user/groups/{name}/links/{instance}")
    public void assertGroupLink(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                                @PathVariable("name") String name, @PathVariable("instance") String instance)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("group", name).put("instance", instance);
        try {
            var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
            if (bytes.length > UserRoutes.MAX_BYTES) throw new IllegalArgumentException();
            var body = STRICT.readTree(bytes);
            if (body == null || !body.isObject() || body.size() != 1 || !body.path("target").isString())
                throw new IllegalArgumentException();
            command.put("target", body.get("target").stringValue());
        } catch (IllegalArgumentException | JacksonException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "assertGroupLink", JSON.writeValueAsBytes(command)), false);
    }

    /** Removes a group's channel. */
    @DeleteMapping("/user/groups/{name}/links/{instance}")
    public void removeGroupLink(HttpServletResponse response, Authentication principal,
                                @PathVariable("name") String name, @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "removeGroupLink", JSON.createObjectNode().put("group", name)
                .put("instance", instance));
    }

    private void read(HttpServletResponse response, Authentication principal, String operation, ObjectNode command)
            throws IOException {
        write(response, routes.execute(caller(principal), operation, JSON.writeValueAsBytes(command)), false);
    }

    /** One value at most. A blank value counts as absent, as an empty form field would. */
    private static String parameter(HttpServletRequest request, String name) {
        var values = request.getParameterValues(name);
        if (values == null) return null;
        if (values.length != 1) throw new IllegalArgumentException();
        return values[0].isBlank() ? null : values[0];
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @PostMapping("/user/exchange/user")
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
        var bytes = request.getInputStream().readNBytes(UserRoutes.limit(headers.getFirst(USER_OPERATION)) + 1);
        var exchange = producer.request(routes.consumerUri(), input -> {
            var message = input.getMessage();
            message.setHeader(CORRELATION_ID, correlation);
            message.setHeader(IAM_TOKEN, headers.getFirst(IAM_TOKEN));
            message.setHeader(USER_OPERATION, headers.getFirst(USER_OPERATION));
            if (headers.getFirst(USER_VERSION) != null) message.setHeader(USER_VERSION, headers.getFirst(USER_VERSION));
            message.setBody(bytes);
        });
        var message = exchange.getMessage();
        if (exchange.isFailed() || !correlation.equals(message.getHeader(CORRELATION_ID))
                || !(message.getHeader(USER_STATUS) instanceof String status) || !status.matches("200|[45][0-9]{2}")
                || !(message.getBody() instanceof String body)) throw new IllegalStateException();
        return new Reply(Integer.parseInt(status), body, message.getHeader(USER_VERSION) instanceof String version
                && version.matches("0|[1-9][0-9]{0,17}") ? Long.parseLong(version) : null);
    }

    private static void write(HttpServletResponse response, Reply reply, boolean peer) throws IOException {
        if (!peer && reply.status() == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setHeader(USER_STATUS, Integer.toString(reply.status()));
        if (reply.version() != null) {
            if (peer) response.setHeader(USER_VERSION, Long.toString(reply.version()));
            else response.setHeader(HttpHeaders.ETAG, "\"" + reply.version() + "\"");
        }
        response.setStatus(peer ? 200 : reply.status());
        response.setContentType("application/json");
        response.getOutputStream().write(reply.json().getBytes(UTF_8));
    }
}
