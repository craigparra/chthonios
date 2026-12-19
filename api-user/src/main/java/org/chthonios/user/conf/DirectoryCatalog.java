package org.chthonios.user.conf;

import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.SourceConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Validates all installed factories and configured sources at startup. Makes no remote calls. Errors name the realm,
 * instance, type or setting only when it is a plain name, and never carry a factory's exception.
 */
@Component
@EnableConfigurationProperties(UserSettings.class)
public final class DirectoryCatalog {
    private final Map<String, List<DirectorySource>> realms;

    /** Creates the catalogue from the installed directory sources. */
    @Autowired
    public DirectoryCatalog(UserSettings settings, ObjectProvider<DirectorySourceFactory> factories) {
        this(settings, factories.orderedStream().toList());
    }

    /** Creates the catalogue from the given directory sources. Refuses repeated types and invalid settings. */
    public DirectoryCatalog(UserSettings settings, List<? extends DirectorySourceFactory> factories) {
        var types = new HashMap<String, DirectorySourceFactory>();
        for (var factory : factories) {
            var type = name(factory.type());
            if (types.putIfAbsent(type, factory) != null) {
                throw new IllegalArgumentException("Duplicate directory source type '" + type + "'");
            }
        }
        var instances = new HashMap<String, DirectorySource>();
        new TreeMap<>(settings.directory()).forEach((instance, properties) ->
                instances.put(name(instance), create(instance, properties, types)));
        var configured = new HashMap<String, List<DirectorySource>>();
        settings.realms().forEach((realm, selection) -> {
            if (realm == null || realm.isBlank()) throw new IllegalArgumentException("Invalid realm name");
            var seen = new HashSet<String>();
            var sources = selection.directory().stream().map(name -> {
                var source = instances.get(name);
                if (source == null) {
                    throw new IllegalArgumentException(named("Realm", realm) + " lists "
                            + named("unknown directory", name));
                }
                if (!seen.add(name)) {
                    throw new IllegalArgumentException(named("Realm", realm) + " lists " + named("directory", name)
                            + " twice");
                }
                return source;
            }).toList();
            configured.put(realm, sources);
        });
        realms = Map.copyOf(configured);
    }

    private static DirectorySource create(String instance, Map<String, Object> properties,
                                          Map<String, DirectorySourceFactory> types) {
        var type = name(properties.getOrDefault("type", instance));
        var factory = types.get(type);
        if (factory == null) {
            throw new IllegalArgumentException("Unknown type '" + type + "' for directory '" + instance + "'");
        }
        var settings = new HashMap<String, String>();
        properties.forEach((key, value) -> {
            if (key.equals("type")) return;
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new IllegalArgumentException(named("Invalid setting", key) + " for directory '" + instance + "'");
            }
            settings.put(key, value.toString());
        });
        try {
            var source = factory.create(new SourceConfiguration(instance, settings));
            if (source == null || !instance.equals(source.name())) throw new IllegalArgumentException();
            return source;
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Invalid configuration for directory '" + instance + "' of type '"
                    + type + "'");
        }
    }

    /** The noun followed by the quoted value when the value is a plain name, or the noun alone. */
    private static String named(String noun, Object value) {
        return value instanceof String text && text.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,62}")
                ? noun + " '" + text + "'" : noun;
    }

    private static String name(Object value) {
        if (!(value instanceof String text) || !text.matches("[a-z][a-z0-9-]{0,62}")) {
            throw new IllegalArgumentException("Invalid logical directory name");
        }
        return text;
    }

    /** The realm's sources in precedence order. */
    public List<DirectorySource> sources(String realm) {
        var sources = realms.get(realm);
        if (sources == null) throw new IllegalArgumentException("Unknown realm");
        return sources;
    }

    /** Returns the realms that have a directory, sorted. */
    public List<String> realms() { return realms.keySet().stream().sorted().toList(); }
}
