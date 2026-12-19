package org.chthonios.user.link.jira;

import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;

import java.util.List;

/**
 * Creates {@code jira} link instances, one for each site. The one setting, {@code adapter}, is required: a
 * {@code bus-http} adapter for the site's REST API, with base path {@code /rest/api/3} and an account that has the
 * global permission <i>Browse users and groups</i>.
 * Creation contacts nothing, and no message quotes a setting's value.
 *
 * @since 1.0.0
 */
record JiraLinkFactory(HttpAdapters adapters) implements LinkProviderFactory {
    static final String TYPE = "jira";

    private static final List<String> SETTINGS = List.of("adapter");

    @Override public String type() { return TYPE; }

    @Override public LinkProvider create(SourceConfiguration config) {
        var settings = config.settings();
        for (var key : SETTINGS) {
            var value = settings.get(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing Jira link setting '" + key + "'");
            }
        }
        if (!SETTINGS.containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Unexpected Jira link setting");
        }
        return new JiraLinkProvider(config.name(), adapter(settings.get("adapter").strip()));
    }

    private HttpAdapter adapter(String name) {
        try {
            return adapters.get(name);
        } catch (RuntimeException invalid) {
            // The resolver's own message may echo the configured name.
            throw invalid("adapter");
        }
    }

    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("Invalid Jira link setting '" + key + "'");
    }

    @Override public String toString() { return "JiraLinkFactory"; }
}
