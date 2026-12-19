package org.chthonios.user.conf;

import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.profile.DirectorySection;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Validates all installed link factories and configured instances at startup. Makes no remote calls. Every realm
 * carries the built-in {@code owner} instance first; configured instances follow in the realm's order. Errors name the
 * realm, instance, type or setting only when it is a plain name, and never carry a factory's exception.
 */
@Component
@EnableConfigurationProperties(UserSettings.class)
public final class LinkCatalog {
    /** Each link instance is a profile section of the same name, so it cannot take a shipped section's name. */
    private static final Set<String> SECTIONS = Set.of(DirectorySection.NAME);

    private final Map<String, List<LinkProvider>> realms;

    /** Creates the catalogue from the installed link providers. */
    @Autowired
    public LinkCatalog(UserSettings settings, ObjectProvider<LinkProviderFactory> factories, OwnerProvider owner) {
        this(settings, factories.orderedStream().toList(), owner);
    }

    /** Creates the catalogue from the given link providers. The owner provider is always present. */
    public LinkCatalog(UserSettings settings, List<? extends LinkProviderFactory> factories, LinkProvider owner) {
        if (owner == null || !OwnerProvider.NAME.equals(owner.name())) {
            throw new IllegalArgumentException("Invalid owner link provider");
        }
        var types = new HashMap<String, LinkProviderFactory>();
        for (var factory : factories) {
            var type = name(factory.type());
            if (types.putIfAbsent(type, factory) != null) {
                throw new IllegalArgumentException("Duplicate link provider type '" + type + "'");
            }
        }
        var instances = new HashMap<String, LinkProvider>();
        new TreeMap<>(settings.links()).forEach((instance, properties) -> {
            if (OwnerProvider.NAME.equals(instance)) {
                throw new IllegalArgumentException("Link instance 'owner' is built in");
            }
            if (SECTIONS.contains(instance)) {
                throw new IllegalArgumentException(named("Link instance", instance) + " is a profile section");
            }
            instances.put(name(instance), create(instance, properties, types));
        });
        var configured = new HashMap<String, List<LinkProvider>>();
        settings.realms().forEach((realm, selection) -> {
            if (realm == null || realm.isBlank()) throw new IllegalArgumentException("Invalid realm name");
            var seen = new HashSet<String>();
            var providers = new ArrayList<LinkProvider>();
            providers.add(owner);
            for (var name : selection.links()) {
                var provider = instances.get(name);
                if (provider == null) {
                    throw new IllegalArgumentException(named("Realm", realm) + " lists "
                            + named("unknown link", name));
                }
                if (!seen.add(name)) {
                    throw new IllegalArgumentException(named("Realm", realm) + " lists " + named("link", name)
                            + " twice");
                }
                providers.add(provider);
            }
            configured.put(realm, List.copyOf(providers));
        });
        realms = Map.copyOf(configured);
    }

    private static LinkProvider create(String instance, Map<String, Object> properties,
                                       Map<String, LinkProviderFactory> types) {
        var type = name(properties.getOrDefault("type", instance));
        var factory = types.get(type);
        if (factory == null) {
            throw new IllegalArgumentException("Unknown type '" + type + "' for link '" + instance + "'");
        }
        var settings = new HashMap<String, String>();
        properties.forEach((key, value) -> {
            if (key.equals("type")) return;
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new IllegalArgumentException(named("Invalid setting", key) + " for link '" + instance + "'");
            }
            settings.put(key, value.toString());
        });
        try {
            var provider = factory.create(new SourceConfiguration(instance, settings));
            if (provider == null || !instance.equals(provider.name())) throw new IllegalArgumentException();
            return provider;
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Invalid configuration for link '" + instance + "' of type '"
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
            throw new IllegalArgumentException("Invalid logical link name");
        }
        return text;
    }

    /** The realm's link instances, {@code owner} first. */
    public List<LinkProvider> instances(String realm) {
        var providers = realms.get(realm);
        if (providers == null) throw new IllegalArgumentException("Unknown realm");
        return providers;
    }

    /** Returns a realm's link provider by name. */
    public Optional<LinkProvider> instance(String realm, String name) {
        return instances(realm).stream().filter(provider -> provider.name().equals(name)).findFirst();
    }
}
