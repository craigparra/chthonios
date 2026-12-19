package org.chthonios.message.conf;

import org.chthonios.message.spi.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/** Validates all installed plugins at startup and exposes only explicitly enabled destinations. */
@Component
@EnableConfigurationProperties(MessageSettings.class)
public final class MessageCatalog {
    /** A provider instance, with its transport and the fields it adds. */
    public record Binding<T>(MessageTransport<T> transport, MessageProvider<T> provider, List<Field> extensions) {
        /** Copies the fields. */
        public Binding {
            extensions = List.copyOf(extensions);
        }

        @Override public String toString() { return "Binding"; }
    }

    private record Type(String transport, String type) {}
    private record Instance(Binding<?> binding, MessageContext metadata) {}
    private record Enabled(Map<String, Instance> instances, List<String> defaults, MessageContext metadata) {}

    private final Map<String, Enabled> enabled;
    private final List<String> defaults;
    private final MessageContext commonDefaults;

    /** Creates the catalogue from the installed transports and providers. */
    @Autowired
    public MessageCatalog(MessageSettings settings, ObjectProvider<MessageTransport<?>> transports,
                          ObjectProvider<MessageProviderFactory<?>> factories) {
        this(settings, transports.orderedStream().toList(), factories.orderedStream().toList());
    }

    /** Creates the catalogue from the given transports and providers. Refuses repeated names and invalid settings. */
    public MessageCatalog(MessageSettings settings, List<? extends MessageTransport<?>> transports,
                          List<? extends MessageProviderFactory<?>> factories) {
        var installed = new HashMap<String, MessageTransport<?>>();
        for (var transport : transports) {
            if (installed.putIfAbsent(name(transport.name()), snapshot(transport)) != null) {
                throw new IllegalArgumentException("Duplicate message transport");
            }
        }
        var types = new HashMap<Type, MessageProviderFactory<?>>();
        for (var factory : factories) {
            var key = new Type(name(factory.transport()), name(factory.type()));
            if (types.putIfAbsent(key, factory) != null) throw new IllegalArgumentException("Duplicate provider type");
            var transport = installed.get(key.transport());
            if (transport == null) throw new IllegalArgumentException("Missing provider transport");
            if (factory.attributes() == null || !factory.attributes().isAssignableFrom(transport.attributes())) {
                throw new IllegalArgumentException("Incompatible provider attributes");
            }
        }

        var configured = new HashMap<String, Enabled>();
        var common = new HashSet<Field>();
        new TreeMap<>(settings.transports()).forEach((key, config) -> {
            var transport = installed.get(name(key));
            if (transport == null || config.providers().isEmpty()) {
                throw new IllegalArgumentException("Invalid configured transport");
            }
            configured.put(key, configure(key, transport, config, types, common));
        });
        enabled = Map.copyOf(configured);
        defaults = selection(settings.defaultTransports(), enabled);
        commonDefaults = fields(settings.defaults(), common);
    }

    private static Enabled configure(String key, MessageTransport<?> transport, MessageSettings.Transport config,
                                     Map<Type, MessageProviderFactory<?>> types, Set<Field> common) {
        var instances = new HashMap<String, Instance>();
        var supported = new HashSet<Field>();
        new TreeMap<>(config.providers()).forEach((instance, properties) -> {
            var type = new Type(key, name(properties.getOrDefault("type", instance)));
            var factory = types.get(type);
            if (factory == null) throw new IllegalArgumentException("Unknown provider type");
            var binding = bind(transport, factory, configuration(name(instance), properties));
            var names = new HashSet<String>();
            var declarations = Stream.concat(transport.fields().stream(), binding.extensions().stream()).toList();
            declarations.forEach(field -> {
                if (!names.add(field.name())) throw new IllegalArgumentException("Duplicate message field");
            });
            var metadata = fields(properties.getOrDefault("defaults", Map.of()), declarations);
            instances.put(instance, new Instance(binding, metadata));
            supported.addAll(declarations);
        });
        common.addAll(supported);
        return new Enabled(Map.copyOf(instances), selection(config.defaultProviders(), instances),
                fields(config.defaults(), supported));
    }

    private static String name(Object value) {
        if (!(value instanceof String text) || !text.matches("[a-z][a-z0-9-]{0,62}")) {
            throw new IllegalArgumentException("Invalid logical message name");
        }
        return text;
    }

    private static List<String> selection(List<String> names, Map<String, ?> available) {
        if (!available.keySet().containsAll(names) || new HashSet<>(names).size() != names.size()) {
            throw new IllegalArgumentException("Invalid message default selection");
        }
        return List.copyOf(names);
    }

    private static MessageContext fields(Object raw, Collection<Field> declarations) {
        if (!(raw instanceof Map<?, ?> map)) throw new IllegalArgumentException("Invalid message field defaults");
        var values = new HashMap<String, JsonNode>();
        map.forEach((key, value) -> {
            var shapes = declarations.stream().filter(field -> field.name().equals(key))
                    .map(Field::type).distinct().toList();
            if (shapes.size() != 1) throw new IllegalArgumentException("Unknown or ambiguous message default");
            values.put((String) key, defaultValue(value, shapes.getFirst()));
        });
        return new MessageContext(values, null);
    }

    private static boolean isArray(Class<?> type) {
        return type.isArray() || Collection.class.isAssignableFrom(type) || ArrayNode.class.isAssignableFrom(type);
    }

    // Spring binds indexed lists and numeric object keys alike. Only reconstruct declared arrays.
    private static JsonNode defaultValue(Object value, Class<?> type) {
        var json = JsonMapper.shared();
        if (type == null || !isArray(type) || !(value instanceof Map<?, ?> map)) return json.valueToTree(value);
        var array = json.createArrayNode();
        for (int index = 0; index < map.size(); index++) {
            Object item = map.get(Integer.toString(index));
            if (item == null) throw new IllegalArgumentException("Missing message default list entry");
            array.add(defaultValue(item, type.getComponentType()));
        }
        return array;
    }

    private static ProviderConfiguration configuration(String instance, Map<String, Object> properties) {
        var settings = new HashMap<String, String>();
        properties.forEach((key, value) -> {
            if (key.equals("type") || key.equals("defaults")) return;
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new IllegalArgumentException("Invalid provider setting");
            }
            settings.put(key, value.toString());
        });
        return new ProviderConfiguration(instance, settings);
    }

    private record Registered<T>(String name, Class<T> attributes, List<Field> fields,
                                 MessageTransport<T> delegate) implements MessageTransport<T> {
        /** Converts message fields to the transport's own type. */
        public T resolve(MessageContext input) { return delegate.resolve(input); }
        @Override public String toString() { return "Registered[" + name + "]"; }
    }

    private static <T> MessageTransport<T> snapshot(MessageTransport<T> transport) {
        if (transport.attributes() == null) throw new IllegalArgumentException("Missing transport attributes");
        return new Registered<>(transport.name(), transport.attributes(), List.copyOf(transport.fields()), transport);
    }

    private static <T, P> Binding<T> bind(MessageTransport<T> transport, MessageProviderFactory<P> factory,
                                           ProviderConfiguration config) {
        try {
            var provider = factory.create(config);
            if (provider == null) throw new IllegalArgumentException();
            Class<P> attributes = factory.attributes();
            return new Binding<>(transport, (message, context) -> provider.prepare(attributes.cast(message), context),
                    factory.fields());
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Invalid message provider configuration");
        }
    }

    /** Returns the names of the enabled transports, sorted. */
    public List<String> transports() { return enabled.keySet().stream().sorted().toList(); }
    /** Returns the names of a transport's provider instances, sorted. */
    public List<String> instances(String transport) {
        return enabled(transport).instances().keySet().stream().sorted().toList();
    }
    /** Returns the transports used when a message names none. */
    public List<String> defaults() { return defaults; }
    /** Returns the provider instances used when a message names none for a transport. */
    public List<String> defaults(String transport) { return enabled(transport).defaults(); }
    /** Returns one provider instance and its transport. */
    public Binding<?> branch(String transport, String instance) { return instance(transport, instance).binding(); }

    /** Returns the default fields of every message. */
    public Map<String, JsonNode> fieldDefaults() { return commonDefaults.fields(); }
    /** Returns the default fields of a transport. */
    public Map<String, JsonNode> fieldDefaults(String transport) { return enabled(transport).metadata().fields(); }
    /** Returns the default fields of a provider instance. */
    public Map<String, JsonNode> fieldDefaults(String transport, String instance) {
        return instance(transport, instance).metadata().fields();
    }

    private Enabled enabled(String transport) {
        var result = enabled.get(transport);
        if (result == null) throw new IllegalArgumentException("Unknown message transport");
        return result;
    }

    private Instance instance(String transport, String instance) {
        var result = enabled(transport).instances().get(instance);
        if (result == null) throw new IllegalArgumentException("Unknown message provider");
        return result;
    }
}
