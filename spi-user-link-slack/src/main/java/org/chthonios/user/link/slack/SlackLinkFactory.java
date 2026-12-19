package org.chthonios.user.link.slack;

import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;

import java.util.List;
import java.util.regex.Pattern;
/**
 * Creates {@code slack} link instances, one for each workspace. Settings, both required, are:
 * <ul>
 * <li>{@code adapter}: a {@code bus-http} adapter for the workspace's Web API, with base path {@code /api} and a bot
 * token that has {@code users:read} and {@code users:read.email};</li>
 * <li>{@code message-provider}: the api-message {@code slack} provider instance that sends to the same workspace.</li>
 * </ul>
 * Creation contacts nothing, and no message quotes a setting's value.
 *
 * @since 1.0.0
 */
record SlackLinkFactory(HttpAdapters adapters) implements LinkProviderFactory {
    static final String TYPE = "slack";

    private static final List<String> SETTINGS = List.of("adapter", "message-provider");
    /** The names api-message gives its provider instances. */
    private static final Pattern INSTANCE = Pattern.compile("[a-z][a-z0-9-]{0,62}");

    @Override public String type() { return TYPE; }

    @Override public LinkProvider create(SourceConfiguration config) {
        var settings = config.settings();
        for (var key : SETTINGS) {
            var value = settings.get(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing Slack link setting '" + key + "'");
            }
        }
        if (!SETTINGS.containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Unexpected Slack link setting");
        }
        var instance = settings.get("message-provider").strip();
        if (!INSTANCE.matcher(instance).matches()) throw invalid("message-provider");
        return new SlackLinkProvider(config.name(), adapter(settings.get("adapter").strip()), instance);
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
        return new IllegalArgumentException("Invalid Slack link setting '" + key + "'");
    }

    @Override public String toString() { return "SlackLinkFactory"; }
}
