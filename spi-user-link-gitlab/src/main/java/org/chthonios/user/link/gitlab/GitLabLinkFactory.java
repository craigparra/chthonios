package org.chthonios.user.link.gitlab;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.core.env.PropertyResolver;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Creates {@code gitlab} link instances. Settings are {@code adapter} (a {@code bus-http} adapter for the GitLab API,
 * with base path {@code /api/v4} and an admin-read token), {@code oauth-adapter} (a {@code bus-http} adapter for
 * GitLab's {@code /oauth/token} that authenticates the client with {@code client_secret_basic}), {@code client-id},
 * {@code authorize-url} and {@code issuer}. Creation never contacts GitLab. {@code authorize-url} must be
 * {@code https} (plain {@code http} only for loopback hosts).
 *
 * <p>The ID token's signature is not checked, which is safe only because the token endpoint is reached over TLS. When
 * {@code bus-http} runs in this process, its adapters' {@code chthonios.adapter.http.adapters.<name>.base-url} are in
 * the environment, and creation refuses either adapter unless its origin is {@code https} (plain {@code http} only for
 * loopback hosts). When {@code bus-http} runs as another service this factory cannot see the origins, and the
 * deployment must declare both adapters with {@code https} base URLs.
 *
 * <p>Each call is bounded by its adapter's {@code connect-timeout} and {@code response-timeout}, so those must fit
 * within a profile section's budget.
 *
 * @since 1.0.0
 */
record GitLabLinkFactory(HttpAdapters adapters, Clock clock, PropertyResolver environment) implements LinkProviderFactory {
    static final String TYPE = "gitlab";
    /** Plain HTTP is allowed only to these hosts, for local fixtures. */
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "[::1]", "::1");
    private static final String ADAPTERS = "chthonios.adapter.http.adapters.";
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
        var oauth = adapters.get(settings.get("oauth-adapter").strip());
        var api = adapters.get(settings.get("adapter").strip());
        requireTls(settings.get("adapter").strip());
        requireTls(settings.get("oauth-adapter").strip());
        var connect = new GitLabConnect(oauth, settings.get("client-id").strip(),
                authorizeUrl(settings.get("authorize-url").strip()), settings.get("issuer").strip(), clock);
        return new GitLabLinkProvider(config.name(), api, connect);
    }

    /**
     * When {@code bus-http} runs in this process, the adapter's origin is in the environment and must be HTTPS, or
     * HTTP on a loopback host. The message names the setting, never its value.
     */
    private void requireTls(String adapter) {
        String key = ADAPTERS + adapter + ".base-url";
        String origin = environment.getProperty(key);
        if (origin == null) return;
        if (!secure(origin.strip())) {
            throw new IllegalArgumentException("GitLab link adapter setting '" + key
                    + "' must be an https URL (http only on a loopback host)");
        }
    }

    private static boolean secure(String value) {
        try {
            var uri = new URI(value);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT)));
        } catch (URISyntaxException invalid) {
            return false;
        }
    }

    private static URI authorizeUrl(String value) {
        try {
            var uri = new URI(value);
            if (uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT)))
                    && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null) {
                return uri;
            }
        } catch (URISyntaxException ignored) {
            // Fall through to the fixed message.
        }
        throw new IllegalArgumentException("Invalid GitLab link setting 'authorize-url'");
    }
}
