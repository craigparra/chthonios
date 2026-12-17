package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.Notification;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.INBOX_QUEUE;
import static org.chthonios.core.conf.Properties.INBOX_QUEUE_URI_SDK;

/** One request per invocation. A lost reply leaves the outcome unknown. */
@Component
public final class Inbox {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final Set<String> OPERATIONS = Set.of("deliver", "list", "get", "seen", "dismiss", "restore", "acknowledge");
    private final AbstractClient transport;

    Inbox(@Value(INBOX_QUEUE_URI_SDK) String configured, HttpAddresses addresses,
          Environment environment, ProducerTemplate producer) {
        int wait = environment.getProperty("chthonios.service.inbox.reply-timeout-ms", Integer.class, 30_000);
        if (wait < 1) throw new IllegalArgumentException("Invalid inbox reply timeout");
        String queue = addresses.httpMode() ? null : queueEndpoint(configured, addresses, wait);
        transport = new AbstractClient() {
            @Override protected String getRemoteUri() {
                return queue != null ? queue : httpEndpoint(
                        environment.resolveRequiredPlaceholders(INBOX_QUEUE_URI_SDK), addresses, wait);
            }
        };
        transport.setProducer(producer);
    }

    /** Deliver to a bare named inbox or user:subject. Refusals have status and no body. */
    public RemoteExchange<InboxReceipt> deliver(String target, Notification message, Map<String, String> headers)
            throws Exception {
        if (target == null || target.isBlank() || message == null) throw new IllegalArgumentException("Invalid delivery");
        var request = JSON.createObjectNode().put("target", target);
        request.set("message", JSON.valueToTree(message));
        var response = call("deliver", request, headers);
        var receipt = new RemoteExchange<InboxReceipt>();
        receipt.setHeaders(response.getHeaders());
        if (response.getBody() != null) {
            try {
                receipt.setBody(JSON.treeToValue(response.getBody(), InboxReceipt.class));
            } catch (JacksonException invalid) {
                throw new IllegalStateException("Invalid inbox receipt");
            }
            if (receipt.getBody().id() == null) throw new IllegalStateException("Missing inbox receipt");
        }
        return receipt;
    }

    /** Address reads and actions to me or named:name. Send a raw IAM token or Bearer authorization. */
    public RemoteExchange<JsonNode> call(String operation, JsonNode request, Map<String, String> headers)
            throws Exception {
        if (operation == null || !OPERATIONS.contains(operation) || request == null || !request.isObject())
            throw new IllegalArgumentException("Invalid inbox command");
        var outbound = outboundHeaders(operation, headers);
        var result = new RemoteExchange<JsonNode>();
        String reply;
        try {
            reply = transport.requestRaw(transport.getRemoteUri(), outbound, JSON.writeValueAsString(request), response ->
                    response.forEach((key, value) -> {
                        if (INBOX_STATUS.equalsIgnoreCase(key)) result.setHeader(INBOX_STATUS, String.valueOf(value));
                        if (CORRELATION_ID.equalsIgnoreCase(key)) result.setHeader(CORRELATION_ID, String.valueOf(value));
                    }));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("Inbox request interrupted");
        } catch (Exception ignored) {
            throw new IOException("Inbox exchange failed");
        }
        String status = result.getHeader(INBOX_STATUS);
        if (status == null || !status.matches("200|[45][0-9]{2}")
                || !outbound.get(CORRELATION_ID).equals(result.getHeader(CORRELATION_ID))) {
            throw new IllegalStateException("Invalid inbox reply headers");
        }
        if ("200".equals(status)) {
            try {
                var payload = reply == null ? null : JSON.readTree(reply);
                if (payload == null || !payload.isObject()) throw new IllegalStateException("Invalid inbox reply");
                result.setBody(payload);
            } catch (JacksonException invalid) {
                throw new IllegalStateException("Invalid inbox reply");
            }
        }
        return result;
    }

    private static Map<String, String> outboundHeaders(String operation, Map<String, String> headers) {
        var outbound = new HashMap<String, String>();
        outbound.put(INBOX_OPERATION, operation);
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
                    || outbound.putIfAbsent(name, value) != null) throw new IllegalArgumentException("Invalid inbox header");
        });
        outbound.computeIfAbsent(CORRELATION_ID, ignored -> ThreadLocalState.hasCorrelationId()
                ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString());
        String correlation = outbound.get(CORRELATION_ID);
        if (correlation.isBlank() || correlation.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid inbox correlation");
        return outbound;
    }

    private static String httpEndpoint(String configured, HttpAddresses addresses, int wait) {
        var target = URI.create(HttpAddresses.base(configured));
        if (!target.getPath().endsWith("/inbox/exchange/inbox") || !target.normalize().equals(target)
                || target.getPort() == 0) throw new IllegalArgumentException("Invalid inbox target");
        var options = HttpAddresses.options(addresses.http(configured));
        if (!options.containsKey("httpClient.responseTimeout")
                && !HttpAddresses.options(configured).containsKey("responseTimeout")) {
            options.put("responseTimeout", Integer.toString(wait));
        }
        options.put("httpClientConfigurer", "#bean:inboxClusterPassphrases");
        return HttpAddresses.endpoint(target.toString(), options);
    }

    private static String queueEndpoint(String configured, HttpAddresses addresses, int wait) {
        String prefix = configured.startsWith(HttpAddresses.DIRECT) ? HttpAddresses.DIRECT : addresses.queuePrefix();
        String uri = configured.isEmpty() ? prefix + INBOX_QUEUE : configured;
        String queue = HttpAddresses.queue(uri, prefix);
        var options = HttpAddresses.options(uri);
        String reply = addresses.replyInstance() == null ? null : "PRIVILEGED.QUEUE.SERVICE.INBOX.REP.V1";
        addresses.configureReply(options, reply, prefix);
        if (HttpAddresses.JMS.equals(prefix)) {
            if (options.containsKey("replyTo") && queue.equals(prefix + options.get("replyTo"))) {
                throw new IllegalArgumentException("Inbox reply overlaps the request destination");
            }
            options.putIfAbsent("requestTimeout", Integer.toString(wait));
        }
        return HttpAddresses.endpoint(queue, options);
    }
}
