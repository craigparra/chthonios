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

/** Validates all installed factories and configured sources at startup. Makes no remote calls. */
@Component
@EnableConfigurationProperties(UserSettings.class)
public final class DirectoryCatalog {
    private final Map<String, List<DirectorySource>> realms;

    @Autowired
    public DirectoryCatalog(UserSettings settings, ObjectProvider<DirectorySourceFactory> factories) {
        this(settings, factories.orderedStream().toList());
    }

    public DirectoryCatalog(UserSettings settings, List<? extends DirectorySourceFactory> factories) {
        var types = new HashMap<String, DirectorySourceFactory>();
        for (var factory : factories) {
            if (types.putIfAbsent(name(factory.type()), factory) != null) {
                throw new IllegalArgumentException("Duplicate directory source type");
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
                if (source == null || !seen.add(name)) throw new IllegalArgumentException("Invalid realm directory");
                return source;
            }).toList();
            configured.put(realm, sources);
        });
        realms = Map.copyOf(configured);
    }

    private static DirectorySource create(String instance, Map<String, Object> properties,
                                          Map<String, DirectorySourceFactory> types) {
        var factory = types.get(name(properties.getOrDefault("type", instance)));
        if (factory == null) throw new IllegalArgumentException("Unknown directory source type");
        var settings = new HashMap<String, String>();
        properties.forEach((key, value) -> {
            if (key.equals("type")) return;
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new IllegalArgumentException("Invalid directory source setting");
            }
            settings.put(key, value.toString());
        });
        try {
            var source = factory.create(new SourceConfiguration(instance, settings));
            if (source == null || !instance.equals(source.name())) throw new IllegalArgumentException();
            return source;
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Invalid directory source configuration");
        }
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

    public List<String> realms() { return realms.keySet().stream().sorted().toList(); }
}
