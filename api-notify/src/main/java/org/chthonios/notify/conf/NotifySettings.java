package org.chthonios.notify.conf;

import org.chthonios.core.model.notify.TypeDefinition;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.Map;
import java.util.Set;

/**
 * Deployment-owned notification settings. Each realm lists its notification types by {@code service/event} name:
 * {@code realms.<realm>.types[<service>/<event>].defaults.<severity>} is the ordered channel list and
 * {@code ...floors.<severity>} the transports of which one must be reached. The type name is bracketed because Spring
 * Boot drops a {@code /} from an unbracketed map key.
 * <p>
 * {@code single-target-transports} (default {@code mail,sms}) are sent as one api-message request per recipient,
 * because their providers prepare one unit for the whole message. {@code default-providers.<transport>} names the
 * provider instance used for a channel that does not name one. {@code max-in-flight} (default 16) caps api-message
 * requests in flight across all notifications, on top of at most 4 per dispatch round.
 */
@ConfigurationProperties("chthonios.service.notify")
public record NotifySettings(Map<String, Realm> realms, Set<String> singleTargetTransports,
                             Map<String, String> defaultProviders, Integer maxInFlight) {
    private static final Set<String> SINGLE_TARGET_DEFAULT = Set.of("mail", "sms");
    private static final int MAX_IN_FLIGHT_DEFAULT = 16;

    /** Copies the settings and fills in their defaults. */
    @ConstructorBinding
    public NotifySettings {
        realms = realms == null ? Map.of() : Map.copyOf(realms);
        singleTargetTransports = singleTargetTransports == null ? SINGLE_TARGET_DEFAULT : Set.copyOf(singleTargetTransports);
        defaultProviders = defaultProviders == null ? Map.of() : Map.copyOf(defaultProviders);
        if (maxInFlight == null) maxInFlight = MAX_IN_FLIGHT_DEFAULT;
        if (maxInFlight < 1) throw new IllegalArgumentException("Invalid notify max-in-flight");
    }

    /** Types only, with the default send settings. */
    public NotifySettings(Map<String, Realm> realms) {
        this(realms, null, null, null);
    }

    @Override public String toString() { return "NotifySettings"; }

    /** One realm's configured types. */
    public record Realm(Map<String, TypeDefinition> types) {
        /** Copies the realm's notification types. */
        @ConstructorBinding
        public Realm {
            types = types == null ? Map.of() : Map.copyOf(types);
        }

        @Override public String toString() { return "NotifySettings.Realm"; }
    }
}
