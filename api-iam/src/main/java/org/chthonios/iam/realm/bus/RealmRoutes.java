package org.chthonios.iam.realm.bus;

import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.Processor;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.support.DefaultMessage;
import org.chthonios.iam.realm.oauth.LimitedBody;
import org.chthonios.iam.realm.oauth.LogText;
import org.chthonios.iam.realm.oauth.OAuthErrors;
import org.chthonios.iam.realm.oauth.RealmSecurity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_AUTHORIZATION;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_REALM;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.chthonios.core.conf.Components.CORRELATION_PROCESSOR;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_ID_REALMS;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS;

/**
 * Answers the operations of the realms over the bus, as IAM answers them over HTTP. A message names a
 * {@link RealmOperation} and, optionally, a realm and the caller's credentials. Its body is one JSON object, or empty
 * for none of the operation's fields. No other header counts.
 *
 * <p>The reply is the JSON that HTTP would return, empty where HTTP has no body, with only the HTTP status and the
 * correlation ID as headers. It is never a bus exception. The shared error handling and log step are not used, because
 * they can show what a message holds.</p>
 *
 * @since 1.0.0
 */
@Component
public class RealmRoutes extends RouteBuilder implements Processor {

    private static final Logger LOG = LoggerFactory.getLogger(RealmRoutes.class);

    private static final String DEFAULT_REALM = "default";
    private static final int MAX_CAUSES = 20;
    /** Keeps every value as it was sent, so the reader behind the operation decides what to refuse. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private final RealmDispatcher dispatcher;
    private final String root;
    private final String id;
    private final String uri;

    /**
     * @param dispatcher what runs the requests
     * @param apiPath    the path IAM's API is served under, or blank
     * @param id         the route's ID
     * @param uri        where the messages come from
     */
    RealmRoutes(RealmDispatcher dispatcher, @Value(IAM_API_PATH) String apiPath, @Value(IAM_QUEUE_ID_REALMS) String id,
                @Value(IAM_QUEUE_URI_REALMS) String uri) {
        this.dispatcher = dispatcher;
        this.root = RealmSecurity.root(apiPath);
        this.id = id;
        this.uri = uri;
    }

    /**
     * Defines the one route, which replies to every message even when the route itself fails. Camel does not keep a copy
     * of the body, because it would read it before the route runs, and one it cannot read would get no reply.
     */
    @Override
    public void configure() {
        onException(Throwable.class).handled(true).process(this::failed);

        from(uri)
                .id(id)
                .noStreamCaching()
                .description("Chthonios IAM Service - Realms")
                .process(CORRELATION_PROCESSOR)
                .process(this);
    }

    /**
     * Answers one message.
     *
     * @param exchange the message, which the reply replaces
     */
    @Override
    public void process(Exchange exchange) {
        Message message = exchange.getMessage();
        RealmOperation operation = operation(message);
        String realm = realm(message);
        try {
            reply(exchange, operation, realm, answer(message, operation, realm));
        } catch (Throwable e) {
            // An Error too: otherwise the caller waits until it times out.
            fault(exchange, operation, e);
            reply(exchange, operation, realm, refusal(OAuthErrors.refused(OAuth2ErrorCodes.SERVER_ERROR)));
        }
    }

    private InMemoryResponse answer(Message message, RealmOperation operation, String realm) throws Exception {
        InMemoryRequest request;
        try {
            if (operation == null) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
            }
            request = InMemoryRequest.of(root, realm, operation, text(message, IAM_AUTHORIZATION), fields(message),
                    dispatcher.servletContext());
        } catch (OAuth2AuthenticationException e) {
            return refusal(e);
        }
        return dispatcher.send(request);
    }

    private static ObjectNode fields(Message message) {
        Object body = body(message);
        LimitedBody.require(body instanceof String text ? text.getBytes(StandardCharsets.UTF_8).length
                : ((byte[]) body).length);
        JsonNode fields;
        try {
            if (body instanceof String text) {
                fields = text.isEmpty() ? JSON.createObjectNode() : JSON.readTree(text);
            } else {
                byte[] bytes = (byte[]) body;
                fields = bytes.length == 0 ? JSON.createObjectNode() : JSON.readTree(bytes);
            }
        } catch (JacksonException e) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (fields instanceof ObjectNode object) {
            return object;
        }
        throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
    }

    /** Returns the body as text or bytes. JMS also has messages that hold a map or a Java object. */
    private static Object body(Message message) {
        Object body;
        try {
            body = switch (message.getBody()) {
                case null -> "";
                case String text -> text;
                case Map<?, ?> map -> null;
                default -> message.getBody(byte[].class);
            };
        } catch (RuntimeException e) {
            // Camel reads the body only when asked, and refuses a Java object then.
            body = null;
        }
        if (body == null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return body;
    }

    private static RealmOperation operation(Message message) {
        return RealmOperation.find(text(message, IAM_OPERATION)).orElse(null);
    }

    private static String realm(Message message) {
        return message.getHeader(IAM_REALM) == null ? DEFAULT_REALM : text(message, IAM_REALM);
    }

    private static String correlationId(Message message) {
        String id = text(message, CORRELATION_ID);
        if (id == null) {
            id = UUID.randomUUID().toString();
            message.setHeader(CORRELATION_ID, id);
        }
        return id;
    }

    // Camel's own conversion would quote a value it cannot convert.
    private static String text(Message message, String header) {
        return Objects.toString(message.getHeader(header), null);
    }

    private static InMemoryResponse refusal(OAuth2AuthenticationException refused) {
        InMemoryResponse response = new InMemoryResponse();
        try {
            OAuthErrors.write(response, refused);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return response;
    }

    private void failed(Exchange exchange) {
        RealmOperation operation = operation(exchange.getMessage());
        fault(exchange, operation, exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class));
        reply(exchange, operation, realm(exchange.getMessage()),
                refusal(OAuthErrors.refused(OAuth2ErrorCodes.SERVER_ERROR)));
    }

    // Camel sends a message's headers back, so the reply is a new message rather than the request with a new body.
    private static void reply(Exchange exchange, RealmOperation operation, String realm, InMemoryResponse response) {
        String correlationId = correlationId(exchange.getMessage());
        Message reply = new DefaultMessage(exchange);
        reply.setHeader(IAM_STATUS, String.valueOf(response.getStatus()));
        reply.setHeader(CORRELATION_ID, correlationId);
        reply.setBody(response.body());
        exchange.setMessage(reply);
        LOG.debug("Answered {} to {} in realm {}, {} {}", response.getStatus(), name(operation),
                name(realm), CORRELATION_ID, LogText.printable(correlationId));
    }

    // What was sent instead of an operation or a realm may be anything, also a secret.
    private static String name(RealmOperation operation) {
        return operation == null ? "(no such operation)" : operation.operation;
    }

    private static String name(String realm) {
        return InMemoryRequest.isRealm(realm) ? realm : "(not valid)";
    }

    // The messages of these exceptions are left out, because they may quote the request.
    private static void fault(Exchange exchange, RealmOperation operation, Throwable fault) {
        Message message = exchange.getMessage();
        LOG.error("Answered {} to {} in realm {}, {} {}: {}", HttpStatus.INTERNAL_SERVER_ERROR.value(),
                name(operation), name(realm(message)), CORRELATION_ID, LogText.printable(correlationId(message)),
                Stream.iterate(fault, Objects::nonNull, Throwable::getCause).limit(MAX_CAUSES)
                        .map(cause -> cause.getClass().getName() + Stream.of(cause.getStackTrace())
                                .map(frame -> "\n\tat " + frame).collect(Collectors.joining()))
                        .collect(Collectors.joining("\nCaused by: ")));
    }
}
