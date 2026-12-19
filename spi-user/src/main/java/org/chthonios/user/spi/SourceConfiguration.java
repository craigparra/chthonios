package org.chthonios.user.spi;

import java.util.Map;

/** Local settings for one named directory source instance. */
public record SourceConfiguration(String name, Map<String, String> settings) {
    /** Requires a name and copies the settings. */
    public SourceConfiguration {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Invalid source name");
        settings = Map.copyOf(settings);
    }

    @Override public String toString() { return "SourceConfiguration"; }
}
