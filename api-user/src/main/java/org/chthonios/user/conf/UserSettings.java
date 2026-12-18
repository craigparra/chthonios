package org.chthonios.user.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.List;
import java.util.Map;

/**
 * Deployment-owned directory selection. {@code directory} holds the named source instances: {@code type} names the
 * factory and every other scalar key is a setting for it. Each realm lists the instances it reads, in precedence order.
 */
@ConfigurationProperties("chthonios.service.user")
public record UserSettings(Map<String, Realm> realms, Map<String, Map<String, Object>> directory) {
    @ConstructorBinding
    public UserSettings {
        realms = realms == null ? Map.of() : Map.copyOf(realms);
        directory = directory == null ? Map.of() : Map.copyOf(directory);
    }

    @Override public String toString() { return "UserSettings"; }

    public record Realm(List<String> directory) {
        public Realm {
            directory = directory == null ? List.of() : List.copyOf(directory);
        }

        @Override public String toString() { return "UserSettings.Realm"; }
    }
}
