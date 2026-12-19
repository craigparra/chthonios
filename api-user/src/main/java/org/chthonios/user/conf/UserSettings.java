package org.chthonios.user.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.Map;

/**
 * Deployment-owned directory selection. {@code directory} holds the named source instances: {@code type} names the
 * factory and every other scalar key is a setting for it. Each realm lists the instances it reads, in precedence order.
 * {@code links} holds the named link instances the same way. Only tokens for {@code audience} alone, from a listed realm, reach the directory.
 */
@ConfigurationProperties("chthonios.service.user")
public record UserSettings(Map<String, Realm> realms, Map<String, Map<String, Object>> directory,
                           Map<String, Map<String, Object>> links,
                           @DefaultValue(UserSettings.AUDIENCE) String audience) {
    public static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";

    /** Copies the settings and requires an audience. */
    @ConstructorBinding
    public UserSettings {
        realms = realms == null ? Map.of() : Map.copyOf(realms);
        directory = directory == null ? Map.of() : Map.copyOf(directory);
        links = links == null ? Map.of() : Map.copyOf(links);
        if (audience == null || audience.isBlank()) throw new IllegalArgumentException("Missing user audience");
    }

    /** Creates settings without links, for the default audience. */
    public UserSettings(Map<String, Realm> realms, Map<String, Map<String, Object>> directory) {
        this(realms, directory, Map.of(), AUDIENCE);
    }

    /** Creates settings without links. */
    public UserSettings(Map<String, Realm> realms, Map<String, Map<String, Object>> directory, String audience) {
        this(realms, directory, Map.of(), audience);
    }

    /** Creates settings for the default audience. */
    public UserSettings(Map<String, Realm> realms, Map<String, Map<String, Object>> directory,
                        Map<String, Map<String, Object>> links) {
        this(realms, directory, links, AUDIENCE);
    }

    @Override public String toString() { return "UserSettings"; }

    /** A realm's ordered directory instances and link instances; {@code owner} is implicit in links. */
    public record Realm(List<String> directory, List<String> links) {
        /** Copies the names of the realm's sources and link providers. */
        @ConstructorBinding
        public Realm {
            directory = directory == null ? List.of() : List.copyOf(directory);
            links = links == null ? List.of() : List.copyOf(links);
        }

        /** Creates a realm without links. */
        public Realm(List<String> directory) { this(directory, List.of()); }

        @Override public String toString() { return "UserSettings.Realm"; }
    }
}
