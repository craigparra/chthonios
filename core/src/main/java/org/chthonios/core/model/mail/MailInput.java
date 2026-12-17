package org.chthonios.core.model.mail;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.chthonios.core.bus.Headers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.StringNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Shared, side-effect-free mail binding for the gateway and direct adapter calls. */
public final class MailInput {
    private List<String> to = List.of();
    private List<String> cc = List.of();
    private List<String> bcc = List.of();
    private String from;
    private String replyTo;
    private String subject;
    private String content;
    private boolean html;
    private String attachmentsId;

    private MailInput() {}

    /** Bind one decoded JSON string or object, then common headers, then mail headers. */
    public static MailRequest resolve(JsonNode body, Map<String, String> headers, String defaultFrom) {
        var input = new MailInput();
        if (body != null && body.isString()) {
            input.content = body.stringValue();
        } else if (body != null && body.isObject()) {
            body.properties().forEach(entry -> input.bind(entry.getKey(), entry.getValue()));
        } else {
            throw new IllegalArgumentException("Expected a mail string or object");
        }
        if (headers != null) input.bindHeaders(headers);
        if (input.from == null && defaultFrom != null) input.from = address(defaultFrom);
        if (input.to.isEmpty() && input.cc.isEmpty() && input.bcc.isEmpty()) {
            throw new IllegalArgumentException("Missing mail recipients");
        }
        if (input.content == null) throw new IllegalArgumentException("Missing mail content");
        return new MailRequest(input.to, input.cc, input.bcc, input.from, input.replyTo,
                input.subject, input.content, input.html, input.attachmentsId);
    }

    private void bindHeaders(Map<String, String> headers) {
        var common = new HashMap<String, String>();
        var mail = new HashMap<String, String>();
        headers.forEach((name, value) -> {
            if (name == null) throw new IllegalArgumentException("Missing header name");
            String key = name.toLowerCase(Locale.ROOT);
            if (key.equals(Headers.ATTACHMENTS_ID)) key = Headers.MESSAGE_MAIL_PREFIX + "attachments-id";
            if (!key.startsWith(Headers.MESSAGE_PREFIX)) return;
            boolean scoped = key.startsWith(Headers.MESSAGE_MAIL_PREFIX);
            String field = key.substring((scoped ? Headers.MESSAGE_MAIL_PREFIX : Headers.MESSAGE_PREFIX).length());
            field = switch (field) {
                case "reply-to", "replyto" -> "replyTo";
                case "attachments-id", "attachmentsid" -> "attachmentsId";
                default -> field;
            };
            String previous = (scoped ? mail : common).putIfAbsent(field, header(value));
            if (previous != null && !previous.equals(value)) {
                throw new IllegalArgumentException("Conflicting mail headers");
            }
        });
        common.forEach(this::bindHeader);
        mail.forEach(this::bindHeader);
    }

    private void bindHeader(String field, String value) {
        switch (field) {
            case "to", "cc", "bcc" -> {
                var addresses = JsonNodeFactory.instance.arrayNode();
                for (String item : value.split(",", -1)) addresses.add(item.strip());
                bind(field, addresses);
            }
            case "html" -> {
                if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                    throw new IllegalArgumentException("Invalid mail html flag");
                }
                html = Boolean.parseBoolean(value);
            }
            default -> bind(field, StringNode.valueOf(value));
        }
    }

    private void bind(String field, JsonNode value) {
        switch (field) {
            case "to" -> to = recipients(value);
            case "cc" -> cc = recipients(value);
            case "bcc" -> bcc = recipients(value);
            case "from" -> from = address(text(value));
            case "replyTo" -> replyTo = address(text(value));
            case "subject" -> subject = header(text(value));
            case "content" -> content = text(value);
            case "html" -> {
                if (!value.isBoolean()) throw new IllegalArgumentException("Invalid mail html flag");
                html = value.booleanValue();
            }
            case "attachmentsId" -> {
                attachmentsId = header(text(value));
                if (attachmentsId.isBlank()) throw new IllegalArgumentException("Empty attachment reference");
            }
            default -> throw new IllegalArgumentException("Unknown mail field");
        }
    }

    private static String text(JsonNode value) {
        if (!value.isString()) throw new IllegalArgumentException("Expected a mail string");
        return value.stringValue();
    }

    private static String header(String value) {
        if (value == null || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid mail header value");
        }
        return value;
    }

    private static List<String> recipients(JsonNode value) {
        if (!value.isArray()) throw new IllegalArgumentException("Expected a mail recipient list");
        var recipients = new ArrayList<String>();
        for (var item : value) recipients.add(address(text(item)));
        return recipients;
    }

    private static String address(String value) {
        try {
            var address = new InternetAddress(header(value), true);
            // Encoded display names can hide controls until Jakarta Mail decodes the personal name.
            String personal = address.getPersonal();
            if (personal != null) header(personal);
            if (!address.isGroup()) return value;
        } catch (AddressException ignored) {
            // Jakarta Mail includes the original address in its exception.
        }
        throw new IllegalArgumentException("Invalid mail address");
    }
}
