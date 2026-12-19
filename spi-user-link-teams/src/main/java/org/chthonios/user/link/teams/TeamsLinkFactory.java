package org.chthonios.user.link.teams;

import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Creates {@code teams} link instances. Settings, all required, are:
 * <ul>
 * <li>{@code iam-provider}: the name of the IAM provider people sign in to Entra through;</li>
 * <li>{@code tenant-id}: the Entra tenant's GUID;</li>
 * <li>{@code graph-adapter}: a {@code bus-http} adapter for Microsoft Graph, with base path {@code /v1.0};</li>
 * <li>{@code message-provider}: the api-message {@code teams} provider instance that delivers to linked people;</li>
 * <li>{@code client-id} and {@code client-secret}: a client registered in each realm the instance serves, with IAM's
 * audience and the scope {@code iam:identities}.</li>
 * </ul>
 * Creation contacts nothing, and no message quotes a setting's value.
 *
 * @since 1.0.0
 */
record TeamsLinkFactory(Iam iam, String audience, HttpAdapters adapters) implements LinkProviderFactory {
    static final String TYPE = "teams";
    private static final List<String> SETTINGS = List.of("iam-provider", "tenant-id", "graph-adapter",
            "message-provider", "client-id", "client-secret");
    /** The names api-message gives its provider instances. */
    private static final Pattern INSTANCE = Pattern.compile("[a-z][a-z0-9-]{0,62}");

    @Override public String type() { return TYPE; }

    @Override public LinkProvider create(SourceConfiguration config) {
        var settings = config.settings();
        for (var key : SETTINGS) {
            var value = settings.get(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing Teams link setting '" + key + "'");
            }
        }
        if (!SETTINGS.containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Unexpected Teams link setting");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("Teams links need IAM's audience");
        }
        var tenant = settings.get("tenant-id").strip();
        var instance = settings.get("message-provider").strip();
        var client = settings.get("client-id").strip();
        if (!TeamsLinkProvider.GUID.matcher(tenant).matches()) throw invalid("tenant-id");
        if (!INSTANCE.matcher(instance).matches()) throw invalid("message-provider");
        if (!client.chars().allMatch(c -> c >= ' ' && c <= '~')) throw invalid("client-id");
        return new TeamsLinkProvider(config.name(), iam, audience,
                Iam.basic(client, settings.get("client-secret").strip()), settings.get("iam-provider").strip(),
                tenant, adapter(settings.get("graph-adapter").strip()), instance);
    }

    private HttpAdapter adapter(String name) {
        try {
            return adapters.get(name);
        } catch (RuntimeException invalid) {
            // The resolver's own message may echo the configured name.
            throw invalid("graph-adapter");
        }
    }

    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("Invalid Teams link setting '" + key + "'");
    }

    @Override public String toString() { return "TeamsLinkFactory"; }
}
