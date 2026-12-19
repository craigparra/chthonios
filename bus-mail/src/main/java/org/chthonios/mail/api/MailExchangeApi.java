package org.chthonios.mail.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.mail.conf.MailCatalog;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.Ordered;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Peer-only binding. Resolve a local Camel consumer without consulting any SDK client overrides. */
@Hidden
@RestController
@Conditional(MailExchangeApi.Enabled.class)
public final class MailExchangeApi {
    private static final String PATH = "/mail/exchange/mail";
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Set<String> FIELDS = Set.of("to", "cc", "bcc", "from", "subject", "html", "content",
            "reply-to", "replyto", "attachments-id", "attachmentsid");
    private final ClusterPassphrases keys;
    private final MailCatalog catalog;
    private final ProducerTemplate producer;

    /** Enables the endpoint only where HTTP is the bus. */
    static final class Enabled implements Condition {
        @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var env = context.getEnvironment();
            return HttpAddresses.httpMode(env) && Binder.get(env).bind("chthonios.adapter.mail.adapters", Map.class)
                    .map(map -> !map.isEmpty()).orElse(false);
        }
    }

    MailExchangeApi(ClusterPassphrases keys, MailCatalog catalog, ProducerTemplate producer) {
        this.keys = keys;
        this.catalog = catalog;
        this.producer = producer;
    }

    // A multipart resolver or parameter lookup could consume a form before the controller authenticates it.
    /** Refuses form content types on the mail endpoint. */
    @Bean
    static FilterRegistrationBean<Filter> mailBodyFilter() {
        var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
            String type = request.getContentType();
            if (type != null) {
                String media = type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
                if (media.startsWith("multipart/") || media.equals("application/x-www-form-urlencoded")) {
                    ((HttpServletResponse) response).setStatus(415);
                    return;
                }
            }
            chain.doFilter(request, response);
        });
        registration.addUrlPatterns(PATH);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** Accepts a mail request over HTTP from another service in the cluster. */
    @PostMapping(PATH)
    public void post(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            if (!keys.accepts(single(request, CLUSTER_PASSPHRASE))) {
                response.setStatus(401);
                return;
            }
            String consumer;
            Map<String, String> headers;
            try {
                String name = required(request, MAIL_ADAPTER);
                consumer = catalog.require(name).consumerUri();
                headers = headers(request, name);
            } catch (IllegalArgumentException invalid) {
                response.setStatus(400);
                return;
            }
            if (request.getContentLengthLong() > MAX_BYTES) {
                response.setStatus(413);
                return;
            }
            byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                response.setStatus(413);
                return;
            }
            String body = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            var reply = producer.request(consumer, exchange -> {
                headers.forEach(exchange.getMessage()::setHeader);
                exchange.getMessage().setBody(body);
            });
            var message = reply.getMessage();
            String status = message.getHeader(MAIL_STATUS, String.class);
            if (reply.isFailed() || !headers.get(CORRELATION_ID).equals(message.getHeader(CORRELATION_ID))
                    || status == null || !status.matches("[1-5][0-9]{2}") || !(message.getBody() instanceof String json)) {
                response.setStatus(502);
                return;
            }
            response.setHeader(CORRELATION_ID, headers.get(CORRELATION_ID));
            response.setHeader(MAIL_STATUS, status);
            response.setContentType("application/json");
            response.getOutputStream().write(json.getBytes(UTF_8));
        } catch (CharacterCodingException malformed) {
            response.setStatus(400);
        } catch (RuntimeException failed) {
            response.setStatus(500);
        } finally {
            ThreadLocalState.clear();
        }
    }

    private static String single(HttpServletRequest request, String name) {
        var values = request.getHeaders(name);
        if (!values.hasMoreElements()) return null;
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }

    private static String required(HttpServletRequest request, String name) {
        String value = single(request, name);
        if (value == null || value.isBlank() || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static Map<String, String> headers(HttpServletRequest request, String name) {
        var headers = new HashMap<String, String>();
        headers.put(MAIL_ADAPTER, name);
        headers.put(CORRELATION_ID, required(request, CORRELATION_ID));
        var names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String key = names.nextElement().toLowerCase(Locale.ROOT);
            if (key.startsWith(MESSAGE_PREFIX)) {
                String prefix = key.startsWith(MESSAGE_MAIL_PREFIX) ? MESSAGE_MAIL_PREFIX : MESSAGE_PREFIX;
                if (!FIELDS.contains(key.substring(prefix.length()))) throw new IllegalArgumentException();
            } else if (!ATTACHMENTS_ID.equals(key)) {
                continue;
            }
            String value = single(request, key);
            if (value == null || headers.putIfAbsent(key, value) != null) throw new IllegalArgumentException();
        }
        return headers;
    }
}
