package org.chthonios.core.sdk;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.chthonios.core.sdk.HttpAddresses.*;

/** Mail endpoints share the HTTP SDK's transport profile, reply suffix and destination checks. */
@Component
public final class MailAddresses {
    private static final String EXCHANGE = "/mail/exchange/mail";
    private static final String WAIT_MS = "180000";

    /** The bus address of a mail adapter. */
    public record Endpoint(String name, String service, String uri) {}
    /** The address that a client is configured to use. */
    record Client(String serviceName, String sdkUri) {}

    private final HttpAddresses transport;
    private final String exchange;
    private final Map<String, Endpoint> clients;
    private final Set<URI> targets;

    /** Creates the addresses with their own view of the HTTP adapters. */
    public MailAddresses(Environment environment) {
        this(environment, new HttpAddresses(environment));
    }

    /** Creates the addresses, sharing queue checks with the HTTP adapters. */
    @Autowired
    public MailAddresses(Environment environment, HttpAddresses transport) {
        this.transport = transport;
        var urls = new HashSet<URI>();
        if (transport.httpMode()) {
            String url = environment.getProperty("chthonios.service.http.url", "http://localhost:8080");
            if (url.contains("?")) throw new IllegalArgumentException("Invalid mail cluster URL");
            // A random-port application can construct unrelated SDKs before its web server binds.
            // Keep that placeholder out of both the credential allowlist and producer endpoints.
            if (URI.create(url).getPort() == 0 && "0".equals(environment.getProperty("server.port"))
                    && !environment.containsProperty("local.server.port")) {
                exchange = null;
            } else {
                exchange = peer(url.replaceFirst("/+$", "") + EXCHANGE);
                urls.add(URI.create(base(exchange)));
            }
        } else {
            exchange = null;
        }
        var resolved = new HashMap<String, Endpoint>();
        bind(environment).forEach((name, client) -> {
            var endpoint = resolve(name, client.serviceName(), client.sdkUri(), true);
            resolved.put(name, endpoint);
            if (transport.httpMode()) urls.add(URI.create(base(endpoint.uri())));
        });
        targets = Set.copyOf(urls);
        clients = Map.copyOf(resolved);
        validateLocalQueues(List.of());
    }

    private static Map<String, Client> bind(Environment environment) {
        try {
            return Binder.get(environment).bind("chthonios.adapter.mail.clients",
                    Bindable.mapOf(String.class, Client.class),
                    new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).orElse(Map.of());
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Cannot bind mail clients");
        }
    }

    /** Returns the HTTP addresses that receive the cluster passphrase. */
    public Set<URI> clusterTargets() { return targets; }

    /** Returns the address that a client uses for an adapter. */
    public Endpoint resolve(String name) {
        checkName(name);
        var configured = clients.get(name);
        if (configured != null) return configured;
        var endpoint = resolve(name, null, null, true);
        if (!transport.httpMode()) transport.checkMail(endpoint);
        return endpoint;
    }

    /** Returns the address that an adapter listens on. */
    public Endpoint server(String name, String service, String uri) {
        return resolve(name, service, uri, false);
    }

    /** Checks that the local adapters do not share a queue. */
    public void validateLocalQueues(Collection<Endpoint> local) {
        transport.validateMailQueues(transport.httpMode() ? local
                : Stream.concat(clients.values().stream(), local.stream()).toList());
    }

    private Endpoint resolve(String name, String service, String uri, boolean producer) {
        checkName(name);
        if (service == null) service = "adapter-mail-" + name;
        if (!service.matches("[a-z][a-z0-9-]*")) throw new IllegalArgumentException("Invalid mail service name");
        if (producer && transport.httpMode()) {
            if (uri == null && exchange == null) throw new IllegalArgumentException("Mail cluster target unavailable");
            return new Endpoint(name, service, uri == null ? exchange : peer(uri));
        }

        String prefix = transport.queuePrefix();
        String root = "PRIVILEGED.QUEUE.ADAPTER.MAIL." + name.toUpperCase(Locale.ROOT);
        if (uri == null) uri = prefix + root + ".REQ.V1";
        String address = queue(uri, prefix);
        if (address.startsWith("direct:bus-http.")) throw new IllegalArgumentException("Reserved HTTP address");
        var options = options(uri);
        String reply = producer && transport.replyInstance() != null ? root + ".REP.V1" : null;
        transport.configureReply(options, reply, prefix);
        if (options.containsKey("replyTo") && address.equals(JMS + options.get("replyTo"))) {
            throw new IllegalArgumentException("Mail reply overlaps a request destination");
        }
        if (producer && JMS.equals(prefix)) options.putIfAbsent("requestTimeout", WAIT_MS);
        validateWaits(options);
        return new Endpoint(name, service, endpoint(address, options));
    }

    private String peer(String uri) {
        try {
            String address = base(uri);
            URI target = URI.create(address);
            URI peer = withEffectivePort(target);
            if (!target.getRawPath().endsWith(EXCHANGE) || !target.normalize().equals(target)
                    || target.getPort() == 0 || target.getRawAuthority().endsWith(":")
                    || transport.clusterTargets().stream().map(MailAddresses::withEffectivePort).anyMatch(peer::equals)) {
                throw new IllegalArgumentException();
            }
            var options = options(transport.http(uri));
            validateWaits(options);
            options.put("httpClientConfigurer", "#bean:mailClusterPassphrases");
            return endpoint(address, options);
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Invalid mail cluster target");
        }
    }

    // Compare effective ports only for isolation. Credential matching keeps the exact configured URI.
    private static URI withEffectivePort(URI target) {
        if (target.getPort() != -1) return target;
        int port = "https".equalsIgnoreCase(target.getScheme()) ? 443 : 80;
        return URI.create(target.getScheme() + "://" + target.getHost() + ":" + port + target.getRawPath());
    }

    private static void validateWaits(Map<String, String> options) {
        options.forEach((key, value) -> {
            if (key.toLowerCase(Locale.ROOT).endsWith("timeout")
                    && (!value.matches("[0-9]{1,10}") || Long.parseLong(value) == 0
                    || Long.parseLong(value) > Integer.MAX_VALUE)) {
                throw new IllegalArgumentException("Invalid mail timeout");
            }
        });
    }
}
