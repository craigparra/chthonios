package org.chthonios.inbox.bus;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.trait.message.MessageTrait;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.inbox.conf.InboxSecurity;
import org.chthonios.inbox.service.InboxAccess;
import org.chthonios.inbox.service.InboxService;
import org.chthonios.inbox.service.InboxService.Action;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.INBOX_QUEUE;

/** Handles inbox requests from the queue and from HTTP. */
@Component
public final class InboxRoutes extends RouteBuilder {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final String consumer;
    private final InboxSecurity security;
    private final InboxAccess access;
    private final InboxService service;

    /** Creates the routes and the queue address they consume. */
    public InboxRoutes(Environment environment, HttpAddresses addresses, InboxSecurity security,
                       InboxAccess access, InboxService service) {
        this.security = security;
        this.access = access;
        this.service = service;
        String uri = environment.getProperty("chthonios.service.inbox.queue.uri", addresses.queuePrefix() + INBOX_QUEUE);
        if (!uri.matches("(direct:|jms:queue:)[A-Za-z0-9_.-]+([?].+)?")
                || addresses.httpMode() && !uri.startsWith("direct:"))
            throw new IllegalArgumentException("Invalid inbox consumer");
        consumer = addresses.registerServiceQueue(INBOX_QUEUE, uri);
    }

    @Override public void configure() {
        errorHandler(noErrorHandler());
        from(consumer).routeId("Inbox - Commands").process(this::receive);
    }

    /** Returns the address that the routes consume. */
    public String consumerUri() { return consumer; }

    /** The status and JSON body of a reply. */
    public record Reply(int status, String json) {
        /** Returns a refusal with an empty body. */
        public static Reply refused(int status) { return new Reply(status, "{}"); }
        @Override public String toString() { return "Inbox reply " + status; }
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
            var caller = security.check(message.getHeader(IAM_TOKEN) instanceof String token ? token : null);
            if (!(message.getHeader(INBOX_OPERATION) instanceof String operation)) throw new IllegalArgumentException();
            var bytes = switch (message.getBody()) {
                case byte[] raw -> raw;
                case String text when text.length() <= MAX_BYTES -> text.getBytes(UTF_8);
                default -> throw new IllegalArgumentException();
            };
            reply = execute(caller, operation, bytes);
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
        message.setHeaders(Map.of(CORRELATION_ID, correlation, INBOX_STATUS, Integer.toString(reply.status())));
        message.setBody(reply.json());
    }

    /** Both public HTTP and the bus enter here with a service-checked principal. */
    public Reply execute(AuthenticationDetails caller, String operation, byte[] body) {
        if (caller == null) return Reply.refused(401);
        if (body.length > MAX_BYTES) return Reply.refused(400);
        try {
            var result = dispatch(caller, operation, JSON.readTree(body));
            return new Reply(200, JSON.writeValueAsString(result));
        } catch (InvalidCredentialException invalid) {
            return Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            return Reply.refused(403);
        } catch (NoSuchElementException missing) {
            return Reply.refused(404);
        } catch (IllegalArgumentException | JacksonException invalid) {
            return Reply.refused(400);
        } catch (RuntimeException failure) {
            return Reply.refused(500);
        }
    }

    private Object dispatch(AuthenticationDetails caller, String operation, JsonNode request)
            throws InvalidCredentialException, UnauthorisedAccessException {
        var action = switch (operation) {
            case "deliver" -> Action.DELIVER;
            case "list", "get" -> Action.READ;
            case "seen" -> Action.SEEN;
            case "dismiss" -> Action.DISMISS;
            case "restore" -> Action.RESTORE;
            case "acknowledge" -> Action.ACKNOWLEDGE;
            default -> throw new IllegalArgumentException();
        };
        var key = access.require(caller, text(request, "target"), action);
        var subject = caller.subject();
        if (action == Action.DELIVER) {
            fields(request, "target", "message");
            var note = request.path("message");
            text(note, "content");
            if (note.hasNonNull("subject")) text(note, "subject");
            return service.deliver(key, JSON.treeToValue(note, Notification.class), subject);
        }
        if (operation.equals("list")) {
            fields(request, "target", "before", "limit");
            Long before = request.hasNonNull("before") ? number(request.get("before")) : null;
            long limit = request.has("limit") ? number(request.get("limit")) : 50;
            if (limit > 500) throw new IllegalArgumentException();
            return service.list(key, subject, before, (int) limit);
        }
        fields(request, "target", "id");
        String raw = text(request, "id");
        UUID id = UUID.fromString(raw);
        if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException();
        return action == Action.READ ? service.get(key, subject, id).orElseThrow()
                : service.act(key, subject, id, action);
    }

    private static void fields(JsonNode request, String... allowed) {
        if (!Set.of(allowed).containsAll(request.propertyNames())) throw new IllegalArgumentException();
    }

    private static String text(JsonNode node, String field) {
        if (!node.path(field).isString()) throw new IllegalArgumentException();
        return node.get(field).stringValue();
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException();
        return value.longValue();
    }
}
