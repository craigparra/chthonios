package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.notify.NotifyReport;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.TypeDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.NOTIFY_QUEUE;
import static org.chthonios.core.conf.Properties.NOTIFY_QUEUE_URI_SDK;

/**
 * Sends notifications through api-notify and administers the caller's realm's notification types. Every call takes
 * optional caller headers as its last argument: a raw IAM token or Bearer authorization, and a correlation ID.
 * Refusals have a status and no body. One request per invocation, never retried.
 * <p>
 * A lost reply, a reply for another correlation, a reply that cannot be read and, for a notification, a server error
 * other than 503 all throw an {@link IOException} with the message {@value #OUTCOME_UNKNOWN}: the notification (or type change) may or may not have happened, and
 * asking again may notify people twice.
 */
@Component
public final class Notifications {
    public static final String OUTCOME_UNKNOWN = "Notification outcome unknown";
    private static final TypeReference<Map<String, TypeDefinition>> TYPES = new TypeReference<>() {};
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            // A newer api-notify may add fields during a rolling upgrade; this SDK reads the ones it knows.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final AbstractClient transport;

    Notifications(@Value(NOTIFY_QUEUE_URI_SDK) String configured, HttpAddresses addresses,
                  Environment environment, ProducerTemplate producer) {
        int wait = environment.getProperty("chthonios.service.notify.reply-timeout-ms", Integer.class, 900_000);
        if (wait < 1) throw new IllegalArgumentException("Invalid notify reply timeout");
        String queue = addresses.httpMode() ? null : queueEndpoint(configured, addresses, wait);
        transport = new AbstractClient() {
            @Override protected String getRemoteUri() {
                return queue != null ? queue : httpEndpoint(
                        environment.resolveRequiredPlaceholders(NOTIFY_QUEUE_URI_SDK), addresses, wait);
            }
        };
        transport.setProducer(producer);
    }

    /**
     * Sends a notification. Needs {@code user:notify}. The reply's report says, per recipient, what was delivered,
     * skipped and whether the floor was met. A 400 means nothing was sent; a 503 means the recipients could not be
     * resolved and nothing was sent.
     */
    public RemoteExchange<NotifyReport> notify(NotifyRequest request, Map<String, String> headers) throws Exception {
        if (request == null) throw new IllegalArgumentException("Invalid notification");
        return call("notify", JSON.valueToTree(request), headers, READ_REPORT);
    }

    /** The caller's realm's effective types: configured ones with the realm's overrides applied. Needs {@code user:notify:admin}. */
    public RemoteExchange<Map<String, TypeDefinition>> types(Map<String, String> headers) throws Exception {
        return call("types", JSON.createObjectNode(), headers, READ_TYPES);
    }

    /**
     * Replaces the type ({@code <service>/<event>}) for the caller's realm only. Needs {@code user:notify:admin}. The
     * reply is the realm's effective types after the change.
     */
    public RemoteExchange<Map<String, TypeDefinition>> overrideType(String type, TypeDefinition definition,
                                                                    Map<String, String> headers) throws Exception {
        if (definition == null) throw new IllegalArgumentException("Invalid type definition");
        var request = type(type);
        request.set("definition", JSON.valueToTree(definition));
        return call("overrideType", request, headers, READ_TYPES);
    }

    /**
     * Removes the caller's realm's override of the type, returning it to configuration. Needs
     * {@code user:notify:admin}; a type with no override gives 404. The reply is the realm's effective types.
     */
    public RemoteExchange<Map<String, TypeDefinition>> clearType(String type, Map<String, String> headers)
            throws Exception {
        return call("clearType", type(type), headers, READ_TYPES);
    }

    @FunctionalInterface
    private interface Reader<T> {
        /** Reads a reply's body. */
        T read(String reply);
    }

    private static final Reader<NotifyReport> READ_REPORT = reply -> JSON.readValue(reply, NotifyReport.class);
    private static final Reader<Map<String, TypeDefinition>> READ_TYPES = reply -> JSON.readValue(reply, TYPES);

    private static ObjectNode type(String type) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Invalid type name");
        return JSON.createObjectNode().put("type", type);
    }

    private <T> RemoteExchange<T> call(String operation, ObjectNode request, Map<String, String> headers,
                                       Reader<T> reader) throws Exception {
        var outbound = outboundHeaders(operation, headers);
        // Configuration and serialisation errors surface as themselves: nothing has been sent yet.
        String uri = transport.getRemoteUri();
        String body = JSON.writeValueAsString(request);
        var result = new RemoteExchange<T>();
        String reply;
        try {
            reply = transport.requestRaw(uri, outbound, body, response ->
                    response.forEach((key, value) -> {
                        if (NOTIFY_STATUS.equalsIgnoreCase(key)) result.setHeader(NOTIFY_STATUS, String.valueOf(value));
                        if (CORRELATION_ID.equalsIgnoreCase(key)) result.setHeader(CORRELATION_ID, String.valueOf(value));
                    }));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("Notify request interrupted");
        } catch (Exception lost) {
            throw new IOException(OUTCOME_UNKNOWN);
        }
        String status = result.getHeader(NOTIFY_STATUS);
        if (status == null || !status.matches("200|[45][0-9]{2}")
                || !outbound.get(CORRELATION_ID).equals(result.getHeader(CORRELATION_ID))) {
            throw new IOException(OUTCOME_UNKNOWN);
        }
        // A server error may follow sending; only 503 means nothing was sent.
        if ("notify".equals(operation) && status.startsWith("5") && !"503".equals(status)) {
            throw new IOException(OUTCOME_UNKNOWN);
        }
        if ("200".equals(status)) {
            try {
                var read = reply == null ? null : reader.read(reply);
                if (read == null) throw new IOException(OUTCOME_UNKNOWN);
                result.setBody(read);
            } catch (JacksonException | IllegalArgumentException | NullPointerException unreadable) {
                throw new IOException(OUTCOME_UNKNOWN);
            }
        }
        return result;
    }

    private static Map<String, String> outboundHeaders(String operation, Map<String, String> headers) {
        var outbound = new HashMap<String, String>();
        outbound.put(NOTIFY_OPERATION, operation);
        if (headers != null) headers.forEach((key, value) -> {
            String name;
            if ("Authorization".equalsIgnoreCase(key)) {
                if (value == null || !value.regionMatches(true, 0, "Bearer ", 0, 7))
                    throw new IllegalArgumentException("Expected bearer credential");
                name = IAM_TOKEN;
                value = value.substring(7);
            } else if (IAM_TOKEN.equalsIgnoreCase(key)) name = IAM_TOKEN;
            else if (CORRELATION_ID.equalsIgnoreCase(key)) name = CORRELATION_ID;
            else return;
            if (value == null || value.isBlank() || value.chars().anyMatch(Character::isISOControl)
                    || outbound.putIfAbsent(name, value) != null) throw new IllegalArgumentException("Invalid notify header");
        });
        outbound.computeIfAbsent(CORRELATION_ID, ignored -> ThreadLocalState.hasCorrelationId()
                ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString());
        String correlation = outbound.get(CORRELATION_ID);
        if (correlation.isBlank() || correlation.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid notify correlation");
        return outbound;
    }

    private static String httpEndpoint(String configured, HttpAddresses addresses, int wait) {
        var target = URI.create(HttpAddresses.base(configured));
        if (!target.getPath().endsWith("/notify/exchange/notify") || !target.normalize().equals(target)
                || target.getPort() == 0) throw new IllegalArgumentException("Invalid notify target");
        var options = HttpAddresses.options(addresses.http(configured));
        if (!options.containsKey("httpClient.responseTimeout")
                && !HttpAddresses.options(configured).containsKey("responseTimeout")) {
            options.put("responseTimeout", Integer.toString(wait));
        }
        options.put("httpClientConfigurer", "#bean:notifyClusterPassphrases");
        return HttpAddresses.endpoint(target.toString(), options);
    }

    private static String queueEndpoint(String configured, HttpAddresses addresses, int wait) {
        String prefix = configured.startsWith(HttpAddresses.DIRECT) ? HttpAddresses.DIRECT : addresses.queuePrefix();
        String uri = configured.isEmpty() ? prefix + NOTIFY_QUEUE : configured;
        String queue = HttpAddresses.queue(uri, prefix);
        var options = HttpAddresses.options(uri);
        String reply = addresses.replyInstance() == null ? null : "PRIVILEGED.QUEUE.SERVICE.NOTIFY.REP.V1";
        addresses.configureReply(options, reply, prefix);
        if (HttpAddresses.JMS.equals(prefix)) {
            options.putIfAbsent("requestTimeout", Integer.toString(wait));
        }
        return addresses.registerServiceQueue(NOTIFY_QUEUE, HttpAddresses.endpoint(queue, options));
    }
}
