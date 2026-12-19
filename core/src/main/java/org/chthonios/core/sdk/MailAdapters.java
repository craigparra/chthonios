package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;

/** Named mail requests over the canonical JSON transport. No local adapter declaration is required. */
@Component
public final class MailAdapters {
    private static final Set<String> MAIL_FIELDS = Set.of("to", "cc", "bcc", "from", "subject", "content", "html",
            "reply-to", "replyto", "attachments-id", "attachmentsid");
    private final MailAddresses addresses;
    private final ObjectMapper objectMapper;
    private final AbstractClient transport;

    /** Creates the client over the configured addresses. */
    public MailAdapters(MailAddresses addresses, ProducerTemplate producer, ObjectMapper objectMapper,
                        ClusterPassphrases passphrases) {
        this.addresses = addresses;
        this.objectMapper = objectMapper;
        transport = new AbstractClient() {
            @Override protected String getRemoteUri() {
                throw new UnsupportedOperationException("Named mail destination required");
            }

            @Override protected String requestEndpoint(String uri) {
                return passphrases.outboundEndpoint(uri);
            }
        };
        transport.setProducer(producer);
    }

    /** Returns the client of one adapter. */
    public MailAdapter get(String name) {
        var endpoint = addresses.resolve(name);
        return new MailAdapter(this, endpoint.name());
    }

    /** Sends mail through a named adapter, taking the addresses from headers. */
    public RemoteExchange<MailResult> send(String name, String body, Map<String, String> headers) throws Exception {
        return submit(addresses.resolve(name), body, headers);
    }

    /** Sends a mail request through a named adapter. Headers override its fields. */
    public RemoteExchange<MailResult> send(String name, MailRequest body, Map<String, String> headers) throws Exception {
        return submit(addresses.resolve(name), body, headers);
    }

    private RemoteExchange<MailResult> submit(MailAddresses.Endpoint endpoint, Object body, Map<String, String> headers)
            throws Exception {
        var outbound = outboundHeaders(endpoint.name(), headers);
        var result = new RemoteExchange<MailResult>();
        String reply;
        try {
            reply = transport.requestRaw(endpoint.uri(), outbound, objectMapper.writeValueAsString(body), response ->
                    response.forEach((key, value) -> {
                        if (MAIL_STATUS.equalsIgnoreCase(key)) result.setHeader(MAIL_STATUS, String.valueOf(value));
                        if (CORRELATION_ID.equalsIgnoreCase(key)) result.setHeader(CORRELATION_ID, String.valueOf(value));
                    }));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("Mail submission interrupted");
        } catch (Exception ignored) {
            throw new IOException("Mail exchange failed");
        }
        String status = result.getHeader(MAIL_STATUS);
        if (status == null || !status.matches("[1-5][0-9]{2}") || reply == null
                || !outbound.get(CORRELATION_ID).equals(result.getHeader(CORRELATION_ID))) {
            throw new IllegalStateException("Invalid mail reply headers");
        }
        try {
            result.setBody(objectMapper.readValue(reply, MailResult.class));
        } catch (JacksonException ignored) {
            throw new IllegalStateException("Invalid mail reply");
        }
        if (result.getBody() == null) throw new IllegalStateException("Missing mail result");
        return result;
    }

    private static Map<String, String> outboundHeaders(String adapter, Map<String, String> headers) {
        var outbound = new HashMap<String, String>();
        if (headers != null) headers.forEach((key, value) -> {
            if (key == null) throw new IllegalArgumentException("Missing mail header name");
            String name = key.toLowerCase(Locale.ROOT);
            if (name.startsWith(MESSAGE_PREFIX)) {
                String prefix = name.startsWith(MESSAGE_MAIL_PREFIX) ? MESSAGE_MAIL_PREFIX : MESSAGE_PREFIX;
                if (!MAIL_FIELDS.contains(name.substring(prefix.length()))) {
                    throw new IllegalArgumentException("Unknown mail request header");
                }
            } else if (!CORRELATION_ID.equals(name) && !ATTACHMENTS_ID.equals(name)) {
                return;
            }
            if (value == null || value.chars().anyMatch(Character::isISOControl)
                    || outbound.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("Invalid mail request header");
            }
        });
        outbound.put(MAIL_ADAPTER, adapter);
        if (!outbound.containsKey(CORRELATION_ID)) {
            outbound.put(CORRELATION_ID, ThreadLocalState.hasCorrelationId()
                    ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString());
        }
        String correlation = outbound.get(CORRELATION_ID);
        if (correlation.isBlank() || correlation.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid mail correlation");
        }
        return outbound;
    }
}
