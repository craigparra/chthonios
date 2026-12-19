package org.chthonios.mail.conf;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.chthonios.core.sdk.MailAddresses;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;

/** Validated, deployment-owned SMTP and consumer configuration for one adapter. */
public record MailProperties(String name, String serviceName, String routeId, String consumerUri,
                             String host, int port, boolean starttls, String username, String password, String from) {
    /** The settings of a mail adapter as they are configured. */
    record Input(String serviceName, String routeId, String consumerUri, String host, @DefaultValue("25") int port,
                 boolean starttls, String username, String password, String from) {
        /** Fills in the adapter's address and defaults. */
        MailProperties resolve(String name, MailAddresses addresses) {
            var endpoint = addresses.server(name, serviceName, consumerUri);
            return new MailProperties(name, endpoint.service(), routeId == null ? name : routeId, endpoint.uri(),
                    host, port, starttls, username, password, from);
        }

        @Override public String toString() { return "MailProperties.Input[redacted]"; }
    }

    /** Reads the configured adapters. Refuses unknown settings without revealing values. */
    static Map<String, Input> bind(Environment environment) {
        try {
            return Binder.get(environment).bind("chthonios.adapter.mail.adapters", Bindable.mapOf(String.class, Input.class),
                    new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).orElse(Map.of());
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Cannot bind mail adapter declarations");
        }
    }

    /** Checks the route ID, SMTP server, credentials and sender. */
    public MailProperties {
        if (!routeId.matches("[a-zA-Z0-9_.-]+")) throw new IllegalArgumentException("Invalid mail route ID");
        if (host == null || host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid SMTP endpoint");
        }
        try {
            var endpoint = new URI("smtp", null, host, port, null, null, null).parseServerAuthority();
            if (endpoint.getPort() != port || endpoint.getUserInfo() != null || !endpoint.getPath().isEmpty()) {
                throw new IllegalArgumentException("Invalid SMTP host");
            }
        } catch (URISyntaxException ignored) {
            throw new IllegalArgumentException("Invalid SMTP host");
        }
        if ((username != null || password != null) && (invalid(username) || invalid(password))) {
            throw new IllegalArgumentException("Invalid SMTP credentials");
        }
        try {
            if (from != null && (invalid(from) || new InternetAddress(from, true).isGroup())) {
                throw new IllegalArgumentException("Invalid default sender");
            }
        } catch (AddressException ignored) {
            throw new IllegalArgumentException("Invalid default sender");
        }
    }

    private static boolean invalid(String value) {
        return value == null || value.isBlank() || value.contains("${") || value.chars().anyMatch(Character::isISOControl);
    }

    @Override public String toString() { return "MailProperties[redacted]"; }
}
