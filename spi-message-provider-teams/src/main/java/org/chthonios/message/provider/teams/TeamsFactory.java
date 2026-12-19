package org.chthonios.message.provider.teams;

import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.transport.im.InstantMessage;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Creates Teams providers from their settings. */
record TeamsFactory(HttpAdapters adapters) implements MessageProviderFactory<InstantMessage> {
    private static final Set<String> SETTINGS = Set.of(
            "adapter", "graph-adapter", "service-url", "bot-id", "tenant-id", "app-catalog-id");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9:._-]{1,128}");
    private static final int CACHED_CHATS = 10_000;
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    // A delivery waiting on someone else's lookup gives up after 20 s and fails without posting. api-message ends a
    // whole delivery as unknown after 30 s (lookup, post, and on a stale chat a second lookup and post), so a longer
    // wait would always lose to it; with the example adapters' 5 s calls, four Graph calls fit in 20 s. With slower
    // Graph timeouts the waiter may give up while the first lookup still runs.
    static final Duration LOOKUP_WAIT = Duration.ofSeconds(20);
    private static final Pattern SERVICE_PATH = Pattern.compile("(/[A-Za-z0-9._~-]+)*/?");

    @Override public String type() { return "teams"; }
    @Override public String transport() { return "im"; }
    @Override public Class<InstantMessage> attributes() { return InstantMessage.class; }
    @Override public List<Field> fields() { return List.of(); }

    @Override public MessageProvider<InstantMessage> create(ProviderConfiguration config) {
        var settings = config.settings();
        if (!settings.keySet().equals(SETTINGS)) {
            throw new IllegalArgumentException("Expected the Teams provider settings");
        }
        require(IDENTIFIER.matcher(settings.get("bot-id")).matches(), "bot ID");
        require(TeamsTarget.GUID.matcher(settings.get("tenant-id")).matches(), "tenant ID");
        require(IDENTIFIER.matcher(settings.get("app-catalog-id")).matches(), "app catalog ID");
        var path = servicePath(settings.get("service-url"));
        var chats = new PersonalChats(adapter(settings.get("graph-adapter")), settings.get("app-catalog-id"),
                new ChatCache(CACHED_CHATS, CACHE_TTL, System::nanoTime), LOOKUP_WAIT);
        return new TeamsProvider(new Connector(adapter(settings.get("adapter")), path), chats);
    }

    /** The tenant's connector base URL: https, no credentials, query or fragment. Returns its path prefix. */
    private static String servicePath(String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (Exception invalid) {
            throw invalid("service URL");
        }
        require("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0
                && !uri.getRawAuthority().endsWith(":") && SERVICE_PATH.matcher(uri.getRawPath()).matches()
                && !List.of(uri.getRawPath().split("/")).contains(".."), "service URL");
        return uri.getRawPath().replaceFirst("/+$", "");
    }

    private HttpAdapter adapter(String name) {
        try {
            return adapters.get(name);
        } catch (RuntimeException invalid) {
            // The resolver's own message may echo the configured name.
            throw invalid("adapter name");
        }
    }

    private static void require(boolean valid, String what) {
        if (!valid) throw invalid(what);
    }

    private static IllegalArgumentException invalid(String what) {
        return new IllegalArgumentException("Invalid Teams " + what);
    }
}
