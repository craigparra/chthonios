package org.chthonios.core.sdk;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanExpressionContext;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Properties.HTTP_PARALLEL_QUEUE_SUFFIX;

/** Startup snapshot of transport conventions and client-only address overrides. */
@Component
public final class HttpAddresses {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,62}");
    private static final Pattern DESTINATION = Pattern.compile("[A-Za-z0-9_.-]+");
    static final String JMS = "jms:queue:";
    static final String DIRECT = "direct:";
    // Allow 13 waves of 8 calls at 10 seconds per backend, plus transport and dispatch.
    private static final long BATCH_WAIT_MS = 180_000;
    private static final String HTTP_OPTIONS = "httpMethod=POST&skipControlHeaders=true&bridgeEndpoint=true"
            + "&httpClientConfigurer=#bean:clusterPassphrases";

    /** The bus addresses of an adapter, for one request and for a batch. */
    public record Endpoints(String name, String service, String single, String batch) {
        /** Returns the header that selects an operation. */
        public String operationHeader() {
            return "x-chth-" + service + "-operation";
        }
    }

    /** The addresses that a client is configured to use. */
    record Client(String serviceName, String sdkUri, String batchSdkUri) {}

    private final String profile;
    private final String suffix;
    private final String instance;
    private final String exchange;
    private final String httpOptions;
    private final long httpResponseTimeout;
    private final Map<String, Endpoints> clients;
    private final Set<URI> targets;
    private Collection<Endpoints> localHttp = List.of();
    private Collection<MailAddresses.Endpoint> mail = List.of();
    private List<Queue> services = List.of();
    private volatile Queues queues;

    /** Creates the addresses without a fixed reply queue. */
    public HttpAddresses(Environment environment) {
        this(environment, null);
    }

    @Autowired
    HttpAddresses(Environment environment, ConfigurableBeanFactory factory) {
        profile = transportProfile(environment);
        suffix = destination(environment.resolveRequiredPlaceholders(HTTP_PARALLEL_QUEUE_SUFFIX));
        instance = profile.equals("amq-exclusive-reply-to")
                ? replySuffix(environment, factory) : null;
        exchange = httpMode() ? environment.getProperty("chthonios.service.http.url", "http://localhost:8080")
                .replaceFirst("/+$", "") + "/http/exchange/http" : null;
        httpOptions = httpMode() ? environment.getProperty("chthonios.cluster.http.options", HTTP_OPTIONS) : null;
        httpResponseTimeout = httpMode()
                ? environment.getProperty("camel.component.http.response-timeout", Long.class, BATCH_WAIT_MS) : 0;

        var configured = Binder.get(environment).bind("chthonios.adapter.http.clients",
                Bindable.mapOf(String.class, Client.class)).orElse(Map.of());
        var resolved = new HashMap<String, Endpoints>();
        var urls = new HashSet<URI>();
        if (httpMode()) {
            if (exchange.contains("?")) throw new IllegalArgumentException("Invalid cluster service URL");
            urls.add(URI.create(base(http(exchange))));
        }
        configured.forEach((name, client) -> {
            Endpoints pair = resolve(name, client.serviceName(), client.sdkUri(), client.batchSdkUri(), true);
            resolved.put(name, pair);
            if (httpMode()) {
                urls.add(URI.create(base(pair.single())));
                urls.add(URI.create(base(pair.batch())));
            }
        });
        clients = Map.copyOf(resolved);
        targets = Set.copyOf(urls);
        queues = new Queues(clients.values().stream(), mail, services);
    }

    // Existing deployment properties compose this trusted setting from Spring expressions.
    private static String replySuffix(Environment environment, ConfigurableBeanFactory factory) {
        String value = environment.getProperty("chthonios.service.replyto.suffix");
        if (value != null && factory != null && factory.getBeanExpressionResolver() != null) {
            Object resolved = factory.getBeanExpressionResolver().evaluate(value, new BeanExpressionContext(factory, null));
            value = resolved == null ? null : resolved.toString();
        }
        return destination(value);
    }

    /** Returns the HTTP addresses that receive the cluster passphrase. */
    public Set<URI> clusterTargets() {
        return targets;
    }

    private static String transportProfile(Environment environment) {
        String active = "amq";
        String[] profiles = environment.getActiveProfiles();
        for (String candidate : profiles.length == 0 ? environment.getDefaultProfiles() : profiles) {
            if (Set.of("amq", "amq-exclusive-reply-to", "standalone", "http").contains(candidate)) {
                active = candidate;
            }
        }
        return active;
    }

    /** For conditional registration before the managed addresses are available. */
    public static boolean httpMode(Environment environment) {
        return transportProfile(environment).equals("http");
    }

    /** Returns whether HTTP is the bus. */
    public boolean httpMode() {
        return profile.equals("http");
    }

    /** Returns the addresses that a client uses for an adapter. */
    public Endpoints client(String name) {
        checkName(name);
        Endpoints configured = clients.get(name);
        if (configured != null) return configured;
        var pair = resolve(name, null, null, null, true);
        queues.check(pair);
        return pair;
    }

    // A bean can obtain a client before the local catalog has published its queues.
    /** Returns an adapter's addresses, checking them again if the queues have changed. */
    Supplier<Endpoints> handle(String name) {
        var snapshot = queues;
        var pair = client(name);
        return () -> {
            var current = queues;
            if (current != snapshot) current.check(pair);
            return pair;
        };
    }

    /** Returns the addresses that an adapter listens on. */
    public Endpoints server(String name, String service, String single, String batch) {
        var pair = resolve(name, service, single, batch, false);
        queues.check(pair);
        return pair;
    }

    /** Publish the complete local catalog at startup, only after all queue checks pass. */
    public synchronized void validateLocalQueues(Collection<Endpoints> local) {
        var snapshot = List.copyOf(local);
        queues = new Queues(Stream.concat(clients.values().stream(), snapshot.stream()), mail, services);
        localHttp = snapshot;
    }

    /** Checks that mail and HTTP adapters do not share a queue. */
    synchronized void validateMailQueues(Collection<MailAddresses.Endpoint> endpoints) {
        var snapshot = List.copyOf(endpoints);
        queues = new Queues(Stream.concat(clients.values().stream(), localHttp.stream()), snapshot, services);
        mail = snapshot;
    }

    /** Register each known JMS producer or consumer independently, including explicit reply queues. */
    public synchronized String registerServiceQueue(String service, String uri) {
        if (!uri.startsWith(JMS)) return uri;
        configureReply(options(uri), null, JMS);
        var queue = Queue.from(service, uri, Kind.SERVICE);
        var snapshot = Stream.concat(services.stream(), Stream.of(queue)).toList();
        queues = new Queues(Stream.concat(clients.values().stream(), localHttp.stream()), mail, snapshot);
        services = snapshot;
        return uri;
    }

    /** Checks that a mail adapter does not use another adapter's queue. */
    void checkMail(MailAddresses.Endpoint endpoint) {
        queues.check(Queue.from(endpoint.name(), endpoint.uri(), Kind.MAIL));
    }

    private enum Kind { HTTP, MAIL, SERVICE }

    private record Queue(String name, String request, String reply, boolean exclusive, Kind kind) {
        /** Reads a queue and its reply queue from an address. */
        static Queue from(String name, String uri, Kind kind) {
            var options = options(uri);
            return new Queue(name, base(uri), options.get("replyTo"),
                    "Exclusive".equals(options.get("replyToType")), kind);
        }
    }

    // One startup snapshot shared by adapters and services, independent of their initialization order.
    private static final class Queues {
        private final Map<String, Queue> requests = new HashMap<>();
        private final Map<String, Queue> replies = new HashMap<>();

        Queues(Stream<Endpoints> pairs, Collection<MailAddresses.Endpoint> mail, List<Queue> services) {
            services.forEach(this::add);
            pairs.flatMap(Queues::destinations).forEach(this::add);
            mail.forEach(endpoint -> add(Queue.from(endpoint.name(), endpoint.uri(), Kind.MAIL)));
        }

        private void add(Queue queue) {
            check(queue);
            requests.put(queue.request(), queue);
            if (queue.reply() != null) replies.put(JMS + queue.reply(), queue);
        }

        private static Stream<Queue> destinations(Endpoints pair) {
            if (!pair.single().startsWith(JMS) && !pair.single().startsWith(DIRECT)) return Stream.empty();
            return Stream.of(Queue.from(pair.name(), pair.single(), Kind.HTTP),
                    Queue.from(pair.name(), pair.batch(), Kind.HTTP));
        }

        /** Checks that an adapter's queues are not used for anything else. */
        void check(Endpoints pair) {
            destinations(pair).forEach(this::check);
        }

        private void check(Queue queue) {
            var request = requests.get(queue.request());
            if (request != null && (request.kind() != queue.kind()
                    || queue.kind() != Kind.HTTP && !request.name().equals(queue.name())))
                throw new IllegalArgumentException("Conflicting request destination");
            if (replies.containsKey(queue.request()) || queue.reply() != null
                    && (queue.request().equals(JMS + queue.reply()) || requests.containsKey(JMS + queue.reply())))
                throw new IllegalArgumentException("Reply overlaps a request destination");
            if (queue.reply() == null) return;
            var owner = replies.get(JMS + queue.reply());
            // Preserve HTTP shared replies. Matching producers and consumers may describe the same queue pair.
            if (owner != null && (owner.kind() != Kind.HTTP || queue.kind() != Kind.HTTP
                    || owner.exclusive() || queue.exclusive())
                    && !owner.equals(queue))
                throw new IllegalArgumentException("Conflicting reply destination");
        }
    }

    /** Default consumer and producer prefix for the last active messaging profile. */
    public String queuePrefix() {
        return profile.equals("standalone") || httpMode() ? DIRECT : JMS;
    }

    /** Returns the ID that keeps this instance's reply queues separate. */
    String replyInstance() {
        return instance;
    }

    private Endpoints resolve(String name, String service, String single, String batch, boolean producer) {
        checkName(name);
        if (service == null) service = "adapter-" + name;
        if (!service.matches("[a-z][a-z0-9-]*")) {
            throw new IllegalArgumentException("Invalid HTTP adapter service name");
        }
        if (producer && httpMode()) {
            String endpoint = http(single == null ? exchange : single);
            return new Endpoints(name, service, endpoint, batch == null ? endpoint : http(batch));
        }

        String prefix = queuePrefix();
        String root = "PRIVILEGED.QUEUE.ADAPTER." + name.toUpperCase(Locale.ROOT);
        boolean conventional = single == null && batch == null;
        if (single == null) single = prefix + root + ".REQ.V1";
        String first = queue(single, prefix);
        Map<String, String> options = options(single);
        if (batch == null) {
            if (options.containsKey("replyTo")) {
                throw new IllegalArgumentException("Explicit HTTP adapter reply requires an explicit batch URI");
            }
            batch = first + suffix + single.substring(first.length());
        }
        if (first.equals(queue(batch, prefix))) {
            throw new IllegalArgumentException("HTTP adapter destinations must differ");
        }
        Map<String, String> batchOptions = options(batch);
        if (producer && conventional && prefix.equals(JMS))
            batchOptions.put("requestTimeout", Long.toString(BATCH_WAIT_MS));
        String reply = producer && instance != null ? root + ".REP.V1" : null;
        configureReply(options, reply, prefix);
        configureReply(batchOptions, reply == null ? null : reply + suffix, prefix);
        if (options.containsKey("replyTo") != batchOptions.containsKey("replyTo")
                || options.get("replyTo") != null && options.get("replyTo").equals(batchOptions.get("replyTo"))) {
            throw new IllegalArgumentException("HTTP adapter reply destinations must be paired and distinct");
        }
        if (options.containsKey("replyTo")) {
            var requests = Set.of(first, base(batch));
            if (requests.contains(JMS + options.get("replyTo")) || requests.contains(JMS + batchOptions.get("replyTo")))
                throw new IllegalArgumentException("HTTP adapter reply overlaps a request destination");
        }
        return new Endpoints(name, service, endpoint(first, options), endpoint(base(batch), batchOptions));
    }

    /** Completes and checks the reply queue options of an address. */
    void configureReply(Map<String, String> options, String reply, String prefix) {
        if (prefix.equals(JMS)) options.forEach(HttpAddresses::checkReplyOption);
        if (reply != null) {
            options.putIfAbsent("replyToType", "Exclusive");
            options.putIfAbsent("replyTo", reply + "." + instance);
        }
        String type = options.get("replyToType");
        String address = options.get("replyTo");
        if (type == null && address == null) return;
        if (prefix.equals(DIRECT) || reply != null && !"Exclusive".equals(type)
                || address == null && !"Temporary".equals(type)
                || address != null && type != null && !Set.of("Exclusive", "Shared").contains(type)) {
            throw new IllegalArgumentException("Conflicting HTTP adapter reply options");
        }
        if (address != null) destination(address);
    }

    // Camel can bind dashed and nested configuration properties to the same JMS setting.
    private static void checkReplyOption(String key, String value) {
        String option = key.substring(key.lastIndexOf('.') + 1).replace("-", "").replace("_", "");
        if ("replyToOverride".equalsIgnoreCase(option)
                || "replyTo".equalsIgnoreCase(option) && !"replyTo".equals(key)
                || "replyToType".equalsIgnoreCase(option) && !"replyToType".equals(key)
                || "disableReplyTo".equalsIgnoreCase(option) && !"false".equalsIgnoreCase(value)
                || "exchangePattern".equalsIgnoreCase(option) && !"InOut".equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("HTTP adapter requires managed JMS request/reply");
        }
    }

    /** Returns a checked HTTP address with the options that the cluster needs. */
    String http(String uri) {
        String url = base(uri);
        URI target = URI.create(url);
        if (!(url.startsWith("https://") || url.startsWith("http://")) || target.getHost() == null
                || target.getUserInfo() != null || target.getFragment() != null || target.getPort() > 65535) {
            throw new IllegalArgumentException("Invalid HTTP adapter cluster target");
        }
        var merged = options("?" + HTTP_OPTIONS);
        merge(merged, options("?" + httpOptions));
        merge(merged, options(uri));
        // An adapter may have delivered the POST before the peer returns 429 or 503.
        merged.put("httpClientConfigurer", "#bean:httpAdapterClusterPassphrases");
        // SDK-only applications can have camel-http without its Spring Boot component binding.
        if (!merged.containsKey("httpClient.responseTimeout"))
            merged.putIfAbsent("responseTimeout", Long.toString(httpResponseTimeout));
        return endpoint(url, merged);
    }

    private static void merge(Map<String, String> options, Map<String, String> supplied) {
        supplied.forEach((key, value) -> {
            String previous = options.putIfAbsent(key, value);
            if (previous != null && !previous.equals(value)) {
                throw new IllegalArgumentException("Conflicting HTTP adapter cluster options");
            }
        });
    }

    /** Returns an address without its options. */
    static String base(String uri) {
        int query = uri.indexOf('?');
        return query < 0 ? uri : uri.substring(0, query);
    }

    /** Returns the options of an address. Refuses repeated and malformed ones. */
    static Map<String, String> options(String uri) {
        var result = new LinkedHashMap<String, String>();
        int query = uri.indexOf('?');
        if (query >= 0) {
            for (String option : uri.substring(query + 1).split("&", -1)) {
                String[] pair = option.split("=", 2);
                if (pair.length != 2 || !pair[0].matches("[a-zA-Z][a-zA-Z0-9._-]*") || pair[1].isBlank()
                        || result.putIfAbsent(pair[0], pair[1]) != null) {
                    throw new IllegalArgumentException("Invalid HTTP adapter URI options");
                }
            }
        }
        return result;
    }

    /** Joins an address and its options. */
    static String endpoint(String base, Map<String, String> options) {
        if (options.isEmpty()) return base;
        return base + options.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("&", "?", ""));
    }

    /** Returns a queue address without its options. Requires the expected kind of queue. */
    static String queue(String uri, String prefix) {
        String base = base(uri);
        if (!base.startsWith(prefix)) throw new IllegalArgumentException("Incompatible HTTP adapter transport");
        destination(base.substring(prefix.length()));
        return base;
    }

    private static String destination(String value) {
        if (value == null || !DESTINATION.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid HTTP adapter destination or suffix");
        }
        return value;
    }

    /** Requires a valid adapter name. */
    static void checkName(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid HTTP adapter name");
        }
    }
}
