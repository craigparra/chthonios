package org.chthonios.user.link.gitlab;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.List;

/**
 * Creates {@code gitlab} link instances. Settings are {@code adapter} (a {@code bus-http} adapter for the GitLab API,
 * with base path {@code /api/v4} and an admin-read token), {@code oauth-adapter} (a {@code bus-http} adapter for
 * GitLab's {@code /oauth/token} that authenticates the client with {@code client_secret_basic}), {@code client-id},
 * {@code authorize-url} and {@code issuer}. Creation never contacts GitLab.
 *
 * <p>Each call is bounded by its adapter's {@code connect-timeout} and {@code response-timeout}, so those must fit
 * within a profile section's budget.
 *
 * @since 1.0.0
 */
record GitLabLinkFactory(HttpAdapters adapters, Clock clock) implements LinkProviderFactory {
    static final String TYPE = "gitlab";
    private static final List<String> SETTINGS = List.of("adapter", "oauth-adapter", "client-id", "authorize-url", "issuer");

    @Override public String type() { return TYPE; }

    @Override public LinkProvider create(SourceConfiguration config) {
        var settings = config.settings();
        for (var key : SETTINGS) {
            var value = settings.get(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing GitLab link setting '" + key + "'");
            }
        }
        if (!SETTINGS.containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Unexpected GitLab link setting");
        }
        var connect = new GitLabConnect(adapters.get(settings.get("oauth-adapter").strip()),
                settings.get("client-id").strip(), authorizeUrl(settings.get("authorize-url").strip()),
                settings.get("issuer").strip(), clock);
        return new GitLabLinkProvider(config.name(), adapters.get(settings.get("adapter").strip()), connect);
    }

    private static URI authorizeUrl(String value) {
        try {
            var uri = new URI(value);
            if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null) {
                return uri;
            }
        } catch (URISyntaxException ignored) {
            // Fall through to the fixed message.
        }
        throw new IllegalArgumentException("Invalid GitLab link setting 'authorize-url'");
    }
}
