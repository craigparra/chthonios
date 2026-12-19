package org.chthonios.message.bus;

import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.trait.message.MessageTrait;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.model.message.MessageInput;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.message.conf.MessageSecurity;
import org.chthonios.message.resolve.HeaderIndex;
import org.chthonios.message.resolve.MessageResolver;
import org.chthonios.message.service.DeliveryExecutor;
import org.chthonios.message.service.DeliveryPlanner;
import org.chthonios.message.service.MessageService;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.MESSAGE_QUEUE;

/** Handles message requests from the queue and from HTTP. */
@Component
public final class MessageRoutes extends RouteBuilder {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.shared();
    private final String consumer;
    private final MessageSecurity security;
    private final MessageService service;

    /** Creates the routes and the queue address they consume. */
    public MessageRoutes(Environment environment, HttpAddresses addresses, MessageSecurity security,
                         MessageService service) {
        this.security = security;
        this.service = service;
        String uri = environment.getProperty("chthonios.service.message.queue.uri",
                addresses.queuePrefix() + MESSAGE_QUEUE);
        if (!uri.matches("(direct:|jms:queue:)[A-Za-z0-9_.-]+([?].+)?")
                || addresses.httpMode() && !uri.startsWith("direct:")) {
            throw new IllegalArgumentException("Invalid message consumer");
        }
        consumer = addresses.registerServiceQueue(MESSAGE_QUEUE, uri);
    }

    @Override public void configure() {
        errorHandler(noErrorHandler());
        from(consumer).routeId("Message - Send").process(this::receive);
    }

    /** Returns the address that the routes consume. */
    public String consumerUri() { return consumer; }

    /** The status and JSON body of a reply. */
    public record Reply(int status, String json) {
        /** Returns a refusal with an empty body. */
        public static Reply refused(int status) { return new Reply(status, "{}"); }
        /** Returns a 400 reply that lists the invalid fields. */
        public static Reply invalid(List<String> errors) {
            return new Reply(400, JSON.writeValueAsString(Map.of("errors", errors)));
        }
        /** Returns a 400 reply for a message that cannot be read. */
        public static Reply invalid() { return invalid(List.of("message: invalid value")); }
    }

    private void receive(Exchange exchange) {
        var message = exchange.getMessage();
        var previous = ThreadLocalState.headers.get();
        ThreadLocalState.headers.remove();
        String correlation = UUID.randomUUID().toString();
        Reply reply;
        try {
            if (message.getHeader(CORRELATION_ID) != null) correlation = required(message, CORRELATION_ID);
            ThreadLocalState.putCorrelationId(correlation);
            var caller = security.check(message.getHeader(IAM_TOKEN) instanceof String token ? token : null);
            if (!MESSAGE_OPERATION_SEND.equals(required(message, MESSAGE_OPERATION))) throw new IllegalArgumentException();
            var headers = new HashMap<String, List<String>>();
            for (var key : message.getHeaders().keySet()) {
                var name = key.toLowerCase(Locale.ROOT);
                if (name.equals(MESSAGE_OPERATION)) continue;
                if (name.startsWith(MESSAGE_PREFIX) || name.equals(ATTACHMENTS_ID)) {
                    if (!(message.getHeader(key) instanceof String value)) throw new IllegalArgumentException();
                    headers.put(key, List.of(value));
                }
            }
            var bytes = switch (message.getBody()) {
                case byte[] raw -> raw;
                case String text when text.length() <= MAX_BYTES -> text.getBytes(UTF_8);
                default -> throw new IllegalArgumentException();
            };
            reply = send(caller, correlation, bytes, "application/json", headers.entrySet());
        } catch (InvalidCredentialException invalid) {
            reply = Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            reply = Reply.refused(403);
        } catch (ServiceUnavailableException unavailable) {
            reply = Reply.refused(503);
        } catch (IllegalArgumentException invalid) {
            reply = Reply.invalid();
        } catch (RuntimeException failure) {
            reply = Reply.refused(500);
        } finally {
            ThreadLocalState.headers.set(previous);
        }
        exchange.getProperties().clear();
        exchange.removeProperty(Exchange.EXCEPTION_CAUGHT);
        message.setPayloadForTrait(MessageTrait.ATTACHMENTS, null);
        message.setHeaders(Map.of(CORRELATION_ID, correlation, MESSAGE_STATUS, Integer.toString(reply.status())));
        message.setBody(reply.json());
    }

    private static String required(Message message, String name) {
        if (message.getHeader(name) instanceof String text && !text.isBlank()
                && text.chars().noneMatch(Character::isISOControl)) return text;
        throw new IllegalArgumentException();
    }

    /** Shared after bearer checks. Consume only message metadata, never caller identity headers. */
    public Reply send(AuthenticationDetails caller, String correlation, byte[] body, String type,
                      Iterable<? extends Map.Entry<String, ? extends List<String>>> headers) {
        try {
            security.authorize(caller, correlation);
            if (body.length > MAX_BYTES) return Reply.invalid();
            var metadata = HeaderIndex.capture(headers);
            var report = service.send(MessageInput.decode(body, type), metadata, correlation);
            return new Reply(200, JSON.writeValueAsString(report));
        } catch (InvalidCredentialException missing) {
            return Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            return Reply.refused(403);
        } catch (MessageResolver.Invalid invalid) {
            return Reply.invalid(invalid.errors());
        } catch (DeliveryPlanner.Invalid invalid) {
            return Reply.invalid(invalid.errors());
        } catch (IllegalArgumentException invalid) {
            return Reply.invalid();
        } catch (DeliveryExecutor.Refused busy) {
            return Reply.refused(503);
        } catch (RuntimeException failure) {
            return Reply.refused(500);
        }
    }
}
