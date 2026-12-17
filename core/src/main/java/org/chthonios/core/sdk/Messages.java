package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.MessageRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.MESSAGE_QUEUE;
import static org.chthonios.core.conf.Properties.MESSAGE_QUEUE_URI_SDK;

/** Send once through the configured gateway. A lost reply leaves the delivery outcome unknown. */
@Component
public final class Messages {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final Pattern FIELD_ERROR = Pattern.compile(
            "[a-zA-Z][a-zA-Z0-9-]{0,62}(?:\\.[a-zA-Z][a-zA-Z0-9-]{0,62}){0,4}: "
                    + "(?:invalid value|invalid type|required|unknown field|unknown selector|conflicting aliases)");
    private final AbstractClient transport;

    Messages(@Value(MESSAGE_QUEUE_URI_SDK) String configured, HttpAddresses addresses,
             Environment environment, ProducerTemplate producer) {
        // Validate queues before creating a producer. A random HTTP port may be assigned later.
        // 13 waves at 30s plus a minute for authentication, planning and transport.
        int wait = environment.getProperty("chthonios.service.message.reply-timeout-ms", Integer.class, 450_000);
        if (wait < 1) throw new IllegalArgumentException("Invalid gateway reply timeout");
        String queue = addresses.httpMode() ? null : queueEndpoint(configured, addresses, wait);
        transport = new AbstractClient() {
            @Override protected String getRemoteUri() {
                return queue != null ? queue : httpEndpoint(
                        environment.resolveRequiredPlaceholders(MESSAGE_QUEUE_URI_SDK), addresses, wait);
            }
        };
        transport.setProducer(producer);
    }

    /** Send literal text. Pass a raw IAM token or a Bearer Authorization header for this hop only. */
    public RemoteExchange<DeliveryReport> send(String body, Map<String, String> headers) throws Exception {
        return submit(body, headers);
    }

    /** Send structured attributes at the root of the JSON request. */
    public RemoteExchange<DeliveryReport> send(MessageRequest body, Map<String, String> headers) throws Exception {
        return submit(body, headers);
    }

    private RemoteExchange<DeliveryReport> submit(Object body, Map<String, String> headers) throws Exception {
        if (body == null) throw new IllegalArgumentException("Missing message body");
        var outbound = outboundHeaders(headers);
        var result = new RemoteExchange<DeliveryReport>();
        String reply;
        try {
            reply = transport.requestRaw(transport.getRemoteUri(), outbound, JSON.writeValueAsString(body), response ->
                    response.forEach((key, value) -> {
                        if (MESSAGE_STATUS.equalsIgnoreCase(key)) result.setHeader(MESSAGE_STATUS, String.valueOf(value));
                        if (CORRELATION_ID.equalsIgnoreCase(key)) result.setHeader(CORRELATION_ID, String.valueOf(value));
                    }));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("Message send interrupted");
        } catch (Exception ignored) {
            throw new IOException("Message exchange failed");
        }
        String status = result.getHeader(MESSAGE_STATUS);
        if (status == null || !status.matches("200|[45][0-9]{2}")
                || !outbound.get(CORRELATION_ID).equals(result.getHeader(CORRELATION_ID))) {
            throw new IllegalStateException("Invalid message reply headers");
        }
        if (!"200".equals(status)) {
            result.setBody(new DeliveryReport(false, List.of()));
            if ("400".equals(status)) result.setHeader(MESSAGE_ERRORS, validationErrors(reply));
            return result;
        }
        try {
            var report = reply == null ? null : JSON.readValue(reply, DeliveryReport.class);
            if (report == null || report.deliveries().isEmpty()) throw new IllegalStateException("Missing deliveries");
            result.setBody(report);
            return result;
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Invalid delivery report");
        }
    }

    // Do not relay arbitrary server diagnostics, exception text or request headers.
    private static String validationErrors(String reply) {
        var descriptors = new ArrayList<String>();
        try {
            var errors = reply == null ? null : JSON.readTree(reply).get("errors");
            if (errors != null && errors.isArray()) {
                for (var error : errors) {
                    if (error.isString() && FIELD_ERROR.matcher(error.stringValue()).matches()) {
                        descriptors.add(error.stringValue());
                        if (descriptors.size() == 16) break;
                    }
                }
            }
        } catch (JacksonException ignored) {
            // A malformed diagnostic still represents a refusal.
        }
        if (descriptors.isEmpty()) descriptors.add("message: invalid value");
        return JSON.writeValueAsString(descriptors);
    }

    private static Map<String, String> outboundHeaders(Map<String, String> headers) {
        var outbound = new HashMap<String, String>();
        outbound.put(MESSAGE_OPERATION, MESSAGE_OPERATION_SEND);
        if (headers != null) headers.forEach((key, value) -> {
            if (key == null) throw new IllegalArgumentException("Missing message header name");
            String name = key.toLowerCase(Locale.ROOT);
            if ("authorization".equals(name)) {
                if (value == null || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    throw new IllegalArgumentException("Expected bearer credential");
                }
                name = IAM_TOKEN;
                value = value.substring(7);
            } else if (!name.startsWith(MESSAGE_PREFIX) && !ATTACHMENTS_ID.equals(name)
                    && !IAM_TOKEN.equals(name) && !CORRELATION_ID.equals(name)) {
                return;
            }
            if (MESSAGE_STATUS.equals(name) || MESSAGE_ERRORS.equals(name) || !name.matches("[a-z0-9-]+")
                    || value == null || value.chars().anyMatch(Character::isISOControl)
                    || outbound.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("Invalid message header");
            }
        });
        outbound.computeIfAbsent(CORRELATION_ID, ignored -> ThreadLocalState.hasCorrelationId()
                ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString());
        String correlation = outbound.get(CORRELATION_ID);
        if (correlation.isBlank() || correlation.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid message correlation");
        }
        return outbound;
    }

    private static String httpEndpoint(String configured, HttpAddresses addresses, int wait) {
        var target = URI.create(HttpAddresses.base(configured));
        if (!target.getPath().endsWith("/message/exchange/message") || !target.normalize().equals(target)
                || target.getPort() == 0) throw new IllegalArgumentException("Invalid gateway target");
        var options = HttpAddresses.options(addresses.http(configured));
        if (!options.containsKey("httpClient.responseTimeout")
                && !HttpAddresses.options(configured).containsKey("responseTimeout")) {
            options.put("responseTimeout", Integer.toString(wait));
        }
        options.put("httpClientConfigurer", "#bean:messageClusterPassphrases");
        return HttpAddresses.endpoint(target.toString(), options);
    }

    private static String queueEndpoint(String configured, HttpAddresses addresses, int wait) {
        String prefix = configured.startsWith(HttpAddresses.DIRECT) ? HttpAddresses.DIRECT : addresses.queuePrefix();
        String uri = configured.isEmpty() ? prefix + MESSAGE_QUEUE : configured;
        String queue = HttpAddresses.queue(uri, prefix);
        var options = HttpAddresses.options(uri);
        String reply = addresses.replyInstance() == null ? null : "PRIVILEGED.QUEUE.SERVICE.MESSAGE.REP.V1";
        addresses.configureReply(options, reply, prefix);
        if (HttpAddresses.JMS.equals(prefix)) {
            if (options.containsKey("replyTo") && queue.equals(prefix + options.get("replyTo"))) {
                throw new IllegalArgumentException("Message reply overlaps the request destination");
            }
            options.putIfAbsent("requestTimeout", Integer.toString(wait));
        }
        return HttpAddresses.endpoint(queue, options);
    }
}
