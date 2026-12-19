package org.chthonios.notify.bus;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.trait.message.MessageTrait;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.model.notify.GroupTarget;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.notify.conf.NotifySecurity;
import org.chthonios.notify.service.NotifyAccess;
import org.chthonios.notify.service.NotifyService;
import org.chthonios.notify.types.TypeCatalog;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.NOTIFY_QUEUE;
import static org.chthonios.notify.service.NotifyAccess.Operation.ADMIN;
import static org.chthonios.notify.service.NotifyAccess.Operation.SEND;

/**
 * Notifications and type administration over the bus and HTTP. The caller's identity comes only from its token, never
 * from identity headers, and the realm only from that identity. A request that is malformed, names an unknown type or
 * severity, or names no one is 400 with a fixed reply that never echoes the body. Recipients that cannot be resolved
 * are 503, and then nothing was sent. Clearing a type that has no override is 404. A reply that cannot be written is
 * 500: by then a notification may have been sent.
 */
@Component
public final class NotifyRoutes extends RouteBuilder {
    public static final int MAX_BYTES = 64 * 1024;
    /** A notification names up to 2000 users and groups and carries its content: more than {@link #MAX_BYTES}. */
    public static final int MAX_NOTIFY_BYTES = 256 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final String consumer;
    private final NotifySecurity security;
    private final NotifyAccess access;
    private final NotifyService notifications;
    private final TypeCatalog catalog;

    /** Creates the routes and the queue address they consume. */
    public NotifyRoutes(Environment environment, HttpAddresses addresses, NotifySecurity security, NotifyAccess access,
                        NotifyService notifications, TypeCatalog catalog) {
        this.security = security;
        this.access = access;
        this.notifications = notifications;
        this.catalog = catalog;
        String uri = environment.getProperty("chthonios.service.notify.queue.uri", addresses.queuePrefix() + NOTIFY_QUEUE);
        if (!uri.matches("(direct:|jms:queue:)[A-Za-z0-9_.-]+([?].+)?")
                || addresses.httpMode() && !uri.startsWith("direct:"))
            throw new IllegalArgumentException("Invalid notify consumer");
        consumer = addresses.registerServiceQueue(NOTIFY_QUEUE, uri);
    }

    @Override public void configure() {
        errorHandler(noErrorHandler());
        from(consumer).routeId("Notify - Notifications").process(this::receive);
    }

    /** The most a request body for the operation may hold, in bytes. Only a notification may exceed 64 KiB. */
    public static int limit(Object operation) {
        return "notify".equals(operation) ? MAX_NOTIFY_BYTES : MAX_BYTES;
    }

    /** Returns the address that the routes consume. */
    public String consumerUri() { return consumer; }

    /** A reply: its status and JSON body. A refusal's body is always {@code {}}. */
    public record Reply(int status, String json) {
        /** Returns a refusal with an empty body. */
        public static Reply refused(int status) { return new Reply(status, "{}"); }
        @Override public String toString() { return "Notify reply " + status; }
    }

    private void receive(Exchange exchange) {
        var message = exchange.getMessage();
        var previous = ThreadLocalState.headers.get();
        ThreadLocalState.headers.remove();
        String correlation = UUID.randomUUID().toString();
        Reply reply;
        try {
            if (message.getHeader(CORRELATION_ID) != null) {
                if (!(message.getHeader(CORRELATION_ID) instanceof String id) || id.isBlank()
                        || id.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
                correlation = id;
            }
            ThreadLocalState.putCorrelationId(correlation);
            // Only the token identifies the caller: identity, realm and scope headers are ignored.
            var caller = security.check(message.getHeader(IAM_TOKEN) instanceof String token ? token : null);
            if (!(message.getHeader(NOTIFY_OPERATION) instanceof String operation)) throw new IllegalArgumentException();
            var bytes = switch (message.getBody()) {
                case byte[] raw -> raw;
                case String text when text.length() <= limit(operation) -> text.getBytes(UTF_8);
                default -> throw new IllegalArgumentException();
            };
            reply = execute(caller, operation, bytes, correlation);
        } catch (InvalidCredentialException invalid) {
            reply = Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            reply = Reply.refused(403);
        } catch (ServiceUnavailableException unavailable) {
            reply = Reply.refused(503);
        } catch (IllegalArgumentException invalid) {
            reply = Reply.refused(400);
        } catch (RuntimeException failure) {
            reply = Reply.refused(500);
        } finally {
            ThreadLocalState.headers.set(previous);
        }
        exchange.getProperties().clear();
        exchange.removeProperty(Exchange.EXCEPTION_CAUGHT);
        message.setPayloadForTrait(MessageTrait.ATTACHMENTS, null);
        message.setHeaders(new LinkedHashMap<>(Map.of(CORRELATION_ID, correlation,
                NOTIFY_STATUS, Integer.toString(reply.status()))));
        message.setBody(reply.json());
    }

    /**
     * Both public HTTP and the bus enter here with a service-checked principal.
     *
     * @param correlation the request's correlation ID, which every resolve and send for a notification carries
     */
    public Reply execute(AuthenticationDetails caller, String operation, byte[] body, String correlation) {
        if (caller == null) return Reply.refused(401);
        if (body.length > limit(operation)) return Reply.refused(400);
        JsonNode request;
        try {
            request = JSON.readTree(body);
        } catch (JacksonException unreadable) {
            return Reply.refused(400);
        }
        try {
            Object result = dispatch(caller, operation, request, correlation);
            // After dispatch a notification may have been sent: a reply that cannot be written is 500, not 400.
            return new Reply(200, JSON.writeValueAsString(result));
        } catch (InvalidCredentialException invalid) {
            return Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            return Reply.refused(403);
        } catch (NoSuchElementException missing) {
            return Reply.refused(404);
        } catch (ServiceUnavailableException unavailable) {
            return Reply.refused(503);
        } catch (IllegalArgumentException invalid) {
            return Reply.refused(400);
        } catch (RuntimeException failure) {
            return Reply.refused(500);
        }
    }

    private Object dispatch(AuthenticationDetails caller, String operation, JsonNode request, String correlation)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        if (request == null || !request.isObject()) throw new IllegalArgumentException();
        switch (operation) {
            case "notify" -> {
                String realm = access.require(caller, SEND);
                return notifications.notify(realm, notification(request), correlation);
            }
            case "types" -> {
                String realm = access.require(caller, ADMIN);
                fields(request);
                return catalog.list(realm);
            }
            case "overrideType" -> {
                String realm = access.require(caller, ADMIN);
                fields(request, "type", "definition");
                catalog.override(realm, text(request, "type"), definition(request.get("definition")), caller.subject());
                return catalog.list(realm);
            }
            case "clearType" -> {
                String realm = access.require(caller, ADMIN);
                fields(request, "type");
                if (!catalog.clear(realm, text(request, "type"))) throw new NoSuchElementException();
                return catalog.list(realm);
            }
            default -> throw new IllegalArgumentException();
        }
    }

    /** Every field must be of its exact type: a null, a number for a name or an extra field is invalid. */
    private static NotifyRequest notification(JsonNode request) {
        fields(request, "type", "severity", "content", "users", "groups");
        var content = request.get("content");
        if (content == null || !content.isObject()) throw new IllegalArgumentException();
        fields(content, "text", "extensions");
        var extensions = new LinkedHashMap<String, JsonNode>();
        if (content.has("extensions")) {
            if (!content.get("extensions").isObject()) throw new IllegalArgumentException();
            for (var entry : content.get("extensions").properties()) extensions.put(entry.getKey(), entry.getValue());
        }
        var users = new ArrayList<String>();
        for (var user : array(request, "users")) {
            if (!user.isString()) throw new IllegalArgumentException();
            users.add(user.stringValue());
        }
        var groups = new ArrayList<GroupTarget>();
        for (var group : array(request, "groups")) {
            if (!group.isObject()) throw new IllegalArgumentException();
            fields(group, "name", "expand");
            if (!group.path("name").isString() || !group.path("expand").isBoolean()) throw new IllegalArgumentException();
            groups.add(new GroupTarget(group.get("name").stringValue(), group.get("expand").booleanValue()));
        }
        return new NotifyRequest(text(request, "type"), text(request, "severity"),
                new NotifyContent(text(content, "text"), extensions), users, groups);
    }

    /** {@code defaults} and {@code floors}, each a map from severity to a list of strings; the catalog checks values. */
    private static TypeDefinition definition(JsonNode node) {
        if (node == null || !node.isObject()) throw new IllegalArgumentException();
        fields(node, "defaults", "floors");
        var defaults = new LinkedHashMap<String, List<String>>();
        severities(node, "defaults").forEach(defaults::put);
        var floors = new LinkedHashMap<String, Set<String>>();
        severities(node, "floors").forEach((severity, transports) -> {
            var ordered = new LinkedHashSet<>(transports);
            if (ordered.size() != transports.size()) throw new IllegalArgumentException();
            floors.put(severity, ordered);
        });
        return new TypeDefinition(defaults, floors);
    }

    private static Map<String, List<String>> severities(JsonNode node, String field) {
        var result = new LinkedHashMap<String, List<String>>();
        if (!node.has(field)) return result;
        if (!node.get(field).isObject()) throw new IllegalArgumentException();
        for (var entry : node.get(field).properties()) {
            if (!entry.getValue().isArray()) throw new IllegalArgumentException();
            var values = new ArrayList<String>();
            for (var value : entry.getValue()) {
                if (!value.isString()) throw new IllegalArgumentException();
                values.add(value.stringValue());
            }
            result.put(entry.getKey(), values);
        }
        return result;
    }

    private static Iterable<JsonNode> array(JsonNode request, String field) {
        if (!request.has(field)) return List.of();
        if (!request.get(field).isArray()) throw new IllegalArgumentException();
        return request.get(field);
    }

    private static void fields(JsonNode request, String... allowed) {
        if (!Set.of(allowed).containsAll(request.propertyNames())) throw new IllegalArgumentException();
    }

    private static String text(JsonNode node, String field) {
        if (!node.path(field).isString() || node.get(field).stringValue().isBlank()) throw new IllegalArgumentException();
        return node.get(field).stringValue();
    }
}
