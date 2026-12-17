package org.chthonios.mail.bus;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.trait.message.MessageTrait;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.model.mail.MailInput;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;
import org.chthonios.mail.conf.MailProperties;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.UnsupportedEncodingException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Only the resolved mail fields cross into SMTP. The reply contains no inherited metadata. */
final class MailEnvelope {
    private static final JsonMapper JSON = new JacksonConf().objectMapper().rebuild()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    final MailRequest request;
    final InternetAddress from;
    final InternetAddress replyTo;
    final LinkedHashSet<InternetAddress> recipients = new LinkedHashSet<>();
    final InternetAddress[] to;
    final InternetAddress[] cc;
    boolean utf8;

    MailEnvelope(MailRequest request) throws MessagingException, UnsupportedEncodingException {
        this.request = request;
        if (request.from() == null) throw new IllegalArgumentException("Missing mail sender");
        from = parse(request.from());
        replyTo = request.replyTo() == null ? null : parse(request.replyTo());
        to = include(request.to());
        cc = include(request.cc());
        for (String value : request.bcc()) recipients.add(parse(value));
        if (recipients.isEmpty()) throw new IllegalArgumentException("Missing mail recipients");
    }

    private InternetAddress[] include(List<String> values) throws MessagingException, UnsupportedEncodingException {
        var visible = new ArrayList<InternetAddress>();
        for (String value : values) {
            var address = parse(value);
            if (recipients.add(address)) visible.add(address);
        }
        return visible.toArray(InternetAddress[]::new);
    }

    private InternetAddress parse(String value) throws MessagingException, UnsupportedEncodingException {
        var address = new InternetAddress(value, true);
        String personal = address.getPersonal();
        if (personal != null) {
            // RFC 2047 encoded words may hide controls from the initial JSON/header validation.
            if (personal.chars().anyMatch(Character::isISOControl)) {
                throw new MessagingException("Invalid display name");
            }
            address.setPersonal(personal, UTF_8.name());
        }
        // Angus narrows SMTP command characters to bytes without SMTPUTF8.
        utf8 |= address.getAddress().chars().anyMatch(ch -> ch > 127);
        return address;
    }

    static String correlation(Message message) {
        Object header = message.getHeader(CORRELATION_ID);
        if (!(header instanceof String id) || id.isBlank() || id.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid mail correlation");
        }
        return id;
    }

    static MailEnvelope read(Message message, MailProperties adapter)
            throws CharacterCodingException, MessagingException, UnsupportedEncodingException {
        var headers = new HashMap<String, String>();
        message.getHeaders().forEach((key, value) -> {
            String name = key.toLowerCase(Locale.ROOT);
            if (name.equals(MAIL_ADAPTER) && !adapter.name().equals(value)) {
                throw new IllegalArgumentException("Invalid mail selector");
            }
            if (name.startsWith(MESSAGE_PREFIX) || name.equals(ATTACHMENTS_ID)) {
                if (!(value instanceof String text) || headers.putIfAbsent(name, text) != null) {
                    throw new IllegalArgumentException("Invalid mail header");
                }
            }
        });
        String wire = switch (message.getBody()) {
            case String text -> text;
            case byte[] bytes -> UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            case null, default -> throw new IllegalArgumentException("Expected JSON mail body");
        };
        return new MailEnvelope(MailInput.resolve(JSON.readTree(wire), headers, adapter.from()));
    }

    static void write(Exchange exchange, String correlation, int status, MailResult result) {
        var message = exchange.getMessage();
        exchange.getProperties().clear();
        exchange.removeProperty(Exchange.EXCEPTION_CAUGHT);
        message.setPayloadForTrait(MessageTrait.ATTACHMENTS, null);
        message.setHeaders(Map.of(CORRELATION_ID, correlation, MAIL_STATUS, Integer.toString(status)));
        message.setBody(JSON.writeValueAsString(result));
    }
}
