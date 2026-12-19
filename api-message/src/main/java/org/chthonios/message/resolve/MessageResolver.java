package org.chthonios.message.resolve;

import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.resolve.HeaderIndex.Scope;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.ProviderContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.type.LogicalType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.chthonios.message.resolve.HeaderIndex.Scope.COMMON;

/** Resolves metadata only. No transport or provider code runs on the request here. */
@Component
public final class MessageResolver {
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .withCoercionConfig(LogicalType.Textual, config -> {
                config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
            }).build();

    /** Reports the invalid fields of a message. */
    public static final class Invalid extends IllegalArgumentException {
        private final List<String> errors;

        Invalid(String error) { this(List.of(error)); }
        private Invalid(List<String> errors) {
            super(errors.getFirst());
            this.errors = List.copyOf(errors);
        }
        /** Returns what is wrong with each field. */
        public List<String> errors() { return errors; }
    }

    private final MessageCatalog catalog;
    private final HeaderIndex index;
    private final Map<Scope, Map<String, JsonNode>> defaults = new HashMap<>();

    /** Creates the resolver and checks every configured default. */
    public MessageResolver(MessageCatalog catalog) {
        this.catalog = catalog;
        index = new HeaderIndex(catalog);
        defaults(COMMON, catalog.fieldDefaults());
        for (String transport : catalog.transports()) {
            defaults(new Scope(transport, null), catalog.fieldDefaults(transport));
            for (String instance : catalog.instances(transport)) {
                defaults(new Scope(transport, instance), catalog.fieldDefaults(transport, instance));
            }
        }
    }

    private void defaults(Scope scope, Map<String, JsonNode> fields) {
        var values = new HashMap<String, JsonNode>();
        fields.forEach((key, value) -> {
            try {
                Class<?> type = index.type(key);
                // Spring may bind a scalar configuration property as text.
                if (value.isString() && !array(type)) value = scalar(value.stringValue(), type);
                values.put(key, checked(value, type));
            } catch (RuntimeException invalid) {
                throw new Invalid(scope.path(key) + ": invalid type");
            }
        });
        defaults.put(scope, Map.copyOf(values));
    }

    /**
     * Returns one set of fields for each provider instance that a message uses. Headers override the body, and
     * narrower fields override wider ones.
     */
    public List<ResolvedBranch<?>> resolve(MessageRequest request, Map<String, String> headers, String correlationId) {
        var metadata = index.decode(headers);
        var body = envelope(request.fields());
        var branches = select(body, metadata);

        // Validate wider fields against the union of selected bindings, then project each view separately.
        var supported = new LinkedHashMap<Scope, Set<String>>();
        for (Scope branch : branches) {
            var binding = catalog.branch(branch.transport(), branch.instance());
            for (Scope scope : levels(branch)) {
                var names = supported.computeIfAbsent(scope, ignored -> new HashSet<>());
                binding.transport().fields().forEach(field -> names.add(field.name()));
                binding.extensions().forEach(field -> names.add(field.name()));
            }
        }
        var overrides = new HashMap<Scope, Map<String, JsonNode>>();
        var errors = new ArrayList<String>();
        supported.forEach((scope, names) -> {
            var fields = new HashMap<String, JsonNode>();
            bind(scope, names, body.getOrDefault(scope, Map.of()), fields, errors);
            bind(scope, names, metadata.getOrDefault(scope, Map.of()), fields, errors);
            overrides.put(scope, fields);
        });
        if (!errors.isEmpty()) throw new Invalid(errors);

        var result = new ArrayList<ResolvedBranch<?>>();
        for (Scope branch : branches) {
            var fields = new HashMap<String, JsonNode>();
            var levels = levels(branch);
            levels.forEach(level -> fields.putAll(defaults.get(level)));
            levels.forEach(level -> fields.putAll(overrides.get(level)));
            var binding = catalog.branch(branch.transport(), branch.instance());
            var message = new MessageContext(project(fields, binding.transport().fields()), correlationId);
            var provider = new ProviderContext(project(fields, binding.extensions()), correlationId);
            result.add(new ResolvedBranch<>(branch.transport(), branch.instance(), binding, message, provider));
        }
        return List.copyOf(result);
    }

    private static List<Scope> levels(Scope branch) {
        return List.of(COMMON, new Scope(branch.transport(), null), branch);
    }

    private static Map<String, JsonNode> project(Map<String, JsonNode> fields, List<Field> declarations) {
        var result = new HashMap<String, JsonNode>();
        for (Field field : declarations) {
            JsonNode value = fields.get(field.name());
            if (value != null) result.put(field.name(), value);
        }
        return result;
    }

    // The SDK has already checked the shape of the two nested selection maps.
    private static Map<Scope, Map<String, JsonNode>> envelope(Map<String, JsonNode> root) {
        var body = new HashMap<Scope, Map<String, JsonNode>>();
        body.put(COMMON, root);
        var transports = root.get("transports");
        if (transports != null) transports.properties().forEach(transport -> {
            var fields = properties(transport.getValue());
            body.put(new Scope(transport.getKey(), null), fields);
            var providers = fields.get("providers");
            if (providers != null) providers.properties().forEach(instance ->
                    body.put(new Scope(transport.getKey(), instance.getKey()), properties(instance.getValue())));
        });
        return body;
    }

    private static Map<String, JsonNode> properties(JsonNode node) {
        return node.properties().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private List<Scope> select(Map<Scope, Map<String, JsonNode>> body, Map<Scope, Map<String, String>> headers) {
        // Check every explicit selector, including those replaced by a header. Attributes are bound later.
        var selections = new HashMap<Scope, List<String>>();
        var scopes = new ArrayList<Scope>();
        scopes.add(COMMON);
        for (String transport : catalog.transports()) scopes.add(new Scope(transport, null));
        for (Scope scope : scopes) {
            var map = body.getOrDefault(scope, Map.of()).get(scope.selector());
            if (map != null) selections.put(scope, validate(scope, map.propertyNames().stream().sorted().toList()));
            String header = headers.getOrDefault(scope, Map.of()).get(scope.selector());
            if (header != null) {
                var names = Arrays.stream(header.split(",", -1)).map(String::strip).toList();
                selections.put(scope, validate(scope, names));
            }
        }

        var branches = new ArrayList<Scope>();
        for (String transport : selected(COMMON, selections)) {
            for (String instance : selected(new Scope(transport, null), selections)) {
                branches.add(new Scope(transport, instance));
            }
        }
        return branches;
    }

    private List<String> selected(Scope scope, Map<Scope, List<String>> selections) {
        if (selections.containsKey(scope)) return selections.get(scope);
        var defaults = scope.transport() == null ? catalog.defaults() : catalog.defaults(scope.transport());
        if (defaults.isEmpty()) throw new Invalid(scope.path(scope.selector()) + ": required");
        return defaults;
    }

    private List<String> validate(Scope scope, List<String> names) {
        String path = scope.path(scope.selector());
        if (names.isEmpty() || new HashSet<>(names).size() != names.size()) throw new Invalid(path + ": invalid value");
        var enabled = scope.transport() == null ? catalog.transports() : catalog.instances(scope.transport());
        if (!enabled.containsAll(names)) throw new Invalid(path + ": unknown selector");
        return names;
    }

    private void bind(Scope scope, Set<String> names, Map<String, ?> input, Map<String, JsonNode> fields,
                      List<String> errors) {
        input.forEach((key, raw) -> {
            if (key.equals(scope.selector())) return;
            if (errors.size() >= 16) return;
            if (!names.contains(key)) {
                errors.add(scope.path(index.type(key) == null ? "message" : key) + ": unknown field");
                return;
            }
            try {
                var type = index.type(key);
                var value = raw instanceof String text ? header(text, type) : (JsonNode) raw;
                fields.put(key, checked(value, type));
            } catch (RuntimeException invalid) {
                errors.add(scope.path(key) + ": invalid type");
            }
        });
    }

    private static boolean array(Class<?> type) {
        return type.isArray() || Collection.class.isAssignableFrom(type) || ArrayNode.class.isAssignableFrom(type);
    }

    private static JsonNode header(String text, Class<?> type) {
        if (!array(type)) return scalar(text, type);
        var items = JSON.createArrayNode();
        for (String value : text.split(",", -1)) items.add(value.strip());
        return items;
    }

    private static JsonNode scalar(String text, Class<?> type) {
        if (type == Boolean.class || type == boolean.class) {
            if (text.equalsIgnoreCase("true")) return JSON.valueToTree(true);
            if (text.equalsIgnoreCase("false")) return JSON.valueToTree(false);
            throw new IllegalArgumentException();
        }
        if (Number.class.isAssignableFrom(type) || type.isPrimitive() && type != char.class) {
            return JSON.readTree(text);
        }
        return JSON.valueToTree(text);
    }

    private static JsonNode checked(JsonNode value, Class<?> type) {
        if (value.isNull() || value.isMissingNode() || array(type) && !value.isArray()) {
            throw new IllegalArgumentException();
        }
        // Jackson accepts null in a reference array. Only opaque JSON elements can retain it.
        var element = type.componentType();
        if (element != null && element != Object.class && !JsonNode.class.isAssignableFrom(element)) {
            for (JsonNode item : value) {
                if (item.isNull()) throw new IllegalArgumentException();
            }
        }
        if (!type.isInstance(value) && JSON.treeToValue(value, type) == null) throw new IllegalArgumentException();
        return value;
    }
}
