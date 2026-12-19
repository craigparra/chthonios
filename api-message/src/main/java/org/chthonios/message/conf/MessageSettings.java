package org.chthonios.message.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.Map;

/** Deployment-owned selections, message defaults and per-replica dispatch limits. */
@ConfigurationProperties("chthonios.service.message")
public record MessageSettings(List<String> defaultTransports, Map<String, Transport> transports,
                              Map<String, Object> defaults, @DefaultValue("100") int maxUnits,
                              @DefaultValue("8") int concurrency, @DefaultValue("16") int maxPlans,
                              @DefaultValue("100") int maxOutstanding, @DefaultValue("30000") int unitTimeoutMs,
                              @DefaultValue("450000") int replyTimeoutMs) {
    /** Creates settings with the default limits on plans and time. */
    public MessageSettings(List<String> defaultTransports, Map<String, Transport> transports,
                           Map<String, Object> defaults, int maxUnits, int concurrency) {
        this(defaultTransports, transports, defaults, maxUnits, concurrency, 16, Math.max(maxUnits, 100),
                30_000, defaultReplyTimeout(maxUnits, concurrency));
    }

    private static int defaultReplyTimeout(int maxUnits, int concurrency) {
        long waves = Math.ceilDiv(Math.max(100, maxUnits), Math.max(1, concurrency));
        return Math.toIntExact(Math.max(450_000, waves * 30_000 + 60_000));
    }

    /** Copies the settings and checks their limits. */
    @ConstructorBinding
    public MessageSettings {
        defaultTransports = defaultTransports == null ? List.of() : List.copyOf(defaultTransports);
        transports = transports == null ? Map.of() : Map.copyOf(transports);
        defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
        if (maxUnits < 1 || concurrency < 1 || maxPlans < 1 || maxOutstanding < maxUnits || unitTimeoutMs < 1
                || replyTimeoutMs <= (long) Math.ceilDiv(maxOutstanding, concurrency) * unitTimeoutMs) {
            throw new IllegalArgumentException("Invalid message dispatch limits or insufficient reply timeout");
        }
    }

    /** Includes all possible queueing ahead of the last unit, leaving the reply margin to the transport. */
    public long dispatchTimeoutMs() {
        return (long) Math.ceilDiv(maxOutstanding, concurrency) * unitTimeoutMs;
    }

    @Override public String toString() { return "MessageSettings"; }

    /** Provider-specific scalar settings sit alongside type and defaults in each named entry. */
    public record Transport(List<String> defaultProviders, Map<String, Map<String, Object>> providers,
                            Map<String, Object> defaults) {
        /** Copies a transport's settings. */
        public Transport {
            defaultProviders = defaultProviders == null ? List.of() : List.copyOf(defaultProviders);
            providers = providers == null ? Map.of() : Map.copyOf(providers);
            defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
        }

        @Override public String toString() { return "MessageSettings.Transport"; }
    }
}
