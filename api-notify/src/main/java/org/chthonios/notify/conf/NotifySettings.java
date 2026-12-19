package org.chthonios.notify.conf;

import org.chthonios.core.model.notify.TypeDefinition;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.Map;

/**
 * Deployment-owned notification settings. Each realm lists its notification types by {@code service/event} name:
 * {@code realms.<realm>.types[<service>/<event>].defaults.<severity>} is the ordered channel list and
 * {@code ...floors.<severity>} the transports of which one must be reached. The type name is bracketed because Spring
 * Boot drops a {@code /} from an unbracketed map key.
 */
@ConfigurationProperties("chthonios.service.notify")
public record NotifySettings(Map<String, Realm> realms) {
    @ConstructorBinding
    public NotifySettings {
        realms = realms == null ? Map.of() : Map.copyOf(realms);
    }

    @Override public String toString() { return "NotifySettings"; }

    /** One realm's configured types. */
    public record Realm(Map<String, TypeDefinition> types) {
        @ConstructorBinding
        public Realm {
            types = types == null ? Map.of() : Map.copyOf(types);
        }

        @Override public String toString() { return "NotifySettings.Realm"; }
    }
}
