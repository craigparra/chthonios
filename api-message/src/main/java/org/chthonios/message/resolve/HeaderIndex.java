package org.chthonios.message.resolve;

import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.spi.Field;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.chthonios.core.bus.Headers.*;

/** Full rendered names only. Hyphens are legal in both logical names and field aliases. */
public final class HeaderIndex {
    /** Where a field applies: to the whole message, one transport or one provider instance. */
    record Scope(String transport, String instance) {
        static final Scope COMMON = new Scope(null, null);

        /** Returns the field that chooses the next level down, or null for a provider instance. */
        String selector() {
            return transport == null ? "transports" : instance == null ? "providers" : null;
        }

        /** Returns the path of a field, as errors name it. */
        String path(String field) {
            if (transport == null) return field;
            String prefix = "transports." + transport + ".";
            return instance == null ? prefix + field : prefix + "providers." + instance + "." + field;
        }

        private String header(String name) {
            return MESSAGE_PREFIX + (transport == null ? "" : transport + "-")
                    + (instance == null ? "" : instance + "-") + name.toLowerCase(Locale.ROOT);
        }
    }

    private record Target(Scope scope, String field) {}
    private static final Set<String> CONTROL = Set.of(MESSAGE_OPERATION, MESSAGE_STATUS, MESSAGE_ERRORS);
    private final Map<String, Target> names = new HashMap<>();
    private final Map<String, Class<?>> types = new HashMap<>();

    HeaderIndex(MessageCatalog catalog) {
        add(Scope.COMMON.header("transports"), new Target(Scope.COMMON, "transports"));
        for (String transport : catalog.transports()) {
            var parent = new Scope(transport, null);
            add(parent.header("providers"), new Target(parent, "providers"));
            for (String instance : catalog.instances(transport)) {
                var branch = catalog.branch(transport, instance);
                var child = new Scope(transport, instance);
                Stream.concat(branch.transport().fields().stream(), branch.extensions().stream()).forEach(field -> {
                    declare(Scope.COMMON, field);
                    declare(parent, field);
                    declare(child, field);
                });
            }
        }
    }

    private void declare(Scope scope, Field field) {
        if (field.name().equals(scope.selector()) || !field.name().matches("[a-zA-Z][a-zA-Z0-9-]{0,62}") ||
                field.alias() != null && !field.alias().matches("[a-zA-Z0-9-]+")) {
            throw new IllegalArgumentException("Invalid message field name");
        }
        var previous = types.putIfAbsent(field.name(), field.type());
        if (previous != null && previous != field.type()) {
            throw new IllegalArgumentException("Conflicting message field types");
        }
        var target = new Target(scope, field.name());
        add(scope.header(field.name()), target);
        if (field.alias() != null) add(scope.header(field.alias()), target);
        if ("mail".equals(scope.transport()) && scope.instance() == null && field.name().equals("attachmentsId")) {
            add(ATTACHMENTS_ID, target);
            add(scope.header("attachments-id"), target);
        }
    }

    private void add(String header, Target target) {
        var previous = names.putIfAbsent(header, target);
        if (CONTROL.contains(header) || previous != null && !previous.equals(target)) {
            throw new IllegalArgumentException("Ambiguous message header");
        }
    }

    /** Returns the type of a field. */
    Class<?> type(String field) { return types.get(field); }

    /** Capture public message metadata before any HTTP header list is flattened. */
    public static Map<String, String> capture(Iterable<? extends Map.Entry<String, ? extends List<String>>> headers) {
        var captured = new HashMap<String, String>();
        for (var entry : headers) {
            String key = metadata(entry.getKey());
            if (key == null) continue;
            var values = entry.getValue();
            if (values == null || values.size() != 1 || captured.containsKey(key)) {
                throw new MessageResolver.Invalid("headers: invalid value");
            }
            captured.put(key, checked(values.getFirst()));
        }
        return Map.copyOf(captured);
    }

    private static String metadata(String name) {
        if (name == null) throw new MessageResolver.Invalid("headers: invalid value");
        String key = name.toLowerCase(Locale.ROOT);
        return key.startsWith(MESSAGE_PREFIX) || key.equals(ATTACHMENTS_ID) ? key : null;
    }

    private static String checked(String value) {
        if (value == null || value.chars().anyMatch(Character::isISOControl)) {
            throw new MessageResolver.Invalid("headers: invalid value");
        }
        return value;
    }

    /** Groups message headers by where they apply. Refuses unknown and repeated fields. */
    Map<Scope, Map<String, String>> decode(Map<String, String> headers) {
        var result = new HashMap<Scope, Map<String, String>>();
        var seen = new HashSet<String>();
        headers.forEach((name, value) -> {
            String key = metadata(name);
            if (key == null) return;
            var target = names.get(key);
            if (target == null) throw new MessageResolver.Invalid("headers: unknown field");
            String path = target.scope().path(target.field());
            if (!seen.add(key)) throw new MessageResolver.Invalid(path + ": invalid value");
            var fields = result.computeIfAbsent(target.scope(), ignored -> new HashMap<>());
            String previous = fields.putIfAbsent(target.field(), checked(value));
            if (previous != null && !previous.equals(value)) {
                throw new MessageResolver.Invalid(path + ": conflicting aliases");
            }
        });
        return result;
    }
}
