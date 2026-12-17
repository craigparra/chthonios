package org.chthonios.message.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.Map;

/** Deployment-owned selections, message defaults and per-replica dispatch limits. */
@ConfigurationProperties("chthonios.service.message")
public record MessageSettings(List<String> defaultTransports, Map<String, Transport> transports,
                              Map<String, Object> defaults, @DefaultValue("100") int maxUnits,
                              @DefaultValue("8") int concurrency) {
    public MessageSettings {
        defaultTransports = defaultTransports == null ? List.of() : List.copyOf(defaultTransports);
        transports = transports == null ? Map.of() : Map.copyOf(transports);
        defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
        if (maxUnits < 1 || concurrency < 1) throw new IllegalArgumentException("Invalid message dispatch limits");
    }

    @Override public String toString() { return "MessageSettings"; }

    /** Provider-specific scalar settings sit alongside type and defaults in each named entry. */
    public record Transport(List<String> defaultProviders, Map<String, Map<String, Object>> providers,
                            Map<String, Object> defaults) {
        public Transport {
            defaultProviders = defaultProviders == null ? List.of() : List.copyOf(defaultProviders);
            providers = providers == null ? Map.of() : Map.copyOf(providers);
            defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
        }

        @Override public String toString() { return "MessageSettings.Transport"; }
    }
}
