package org.chthonios.message.spi;

import java.util.Map;

/** Local settings for a single named instance. Message defaults are resolved separately. */
public record ProviderConfiguration(String name, Map<String, String> settings) {
    /** Copies the settings. */
    public ProviderConfiguration {
        settings = Map.copyOf(settings);
    }

    @Override public String toString() { return "ProviderConfiguration"; }
}
