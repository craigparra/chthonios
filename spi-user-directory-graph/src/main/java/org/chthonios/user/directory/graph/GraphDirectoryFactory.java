package org.chthonios.user.directory.graph;

import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.SourceConfiguration;

import java.util.List;

/**
 * Creates {@code graph} directory sources. Settings, all required, are:
 * <ul>
 * <li>{@code adapter}: a {@code bus-http} adapter for Microsoft Graph, with base path {@code /v1.0} and the
 * application permissions {@code User.Read.All} and {@code GroupMember.Read.All};</li>
 * <li>{@code tenant-id}: the Entra tenant's GUID;</li>
 * <li>{@code iam-provider}: the name of the IAM provider people sign in to that tenant through;</li>
 * <li>{@code client-id} and {@code client-secret}: a client registered in each realm the source serves, with IAM's
 * audience and the scopes {@code iam:identities} and {@code iam:directory}.</li>
 * </ul>
 * Creation contacts nothing, and no message quotes a setting's value.
 *
 * @since 1.0.0
 */
record GraphDirectoryFactory(Iam iam, String audience, HttpAdapters adapters) implements DirectorySourceFactory {
    static final String TYPE = "graph";

    private static final List<String> SETTINGS =
            List.of("adapter", "tenant-id", "iam-provider", "client-id", "client-secret");

    @Override public String type() { return TYPE; }

    @Override public DirectorySource create(SourceConfiguration config) {
        var settings = config.settings();
        for (var key : SETTINGS) {
            var value = settings.get(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing Graph directory setting '" + key + "'");
            }
        }
        if (!SETTINGS.containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Unexpected Graph directory setting");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("A Graph directory needs IAM's audience");
        }
        var tenant = settings.get("tenant-id").strip();
        var client = settings.get("client-id").strip();
        if (!GraphDirectorySource.GUID.matcher(tenant).matches()) throw invalid("tenant-id");
        if (!client.chars().allMatch(c -> c >= ' ' && c <= '~')) throw invalid("client-id");
        return new GraphDirectorySource(config.name(), iam, audience,
                Iam.basic(client, settings.get("client-secret").strip()), settings.get("iam-provider").strip(), tenant,
                adapter(settings.get("adapter").strip()));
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
        return new IllegalArgumentException("Invalid Graph directory setting '" + key + "'");
    }

    @Override public String toString() { return "GraphDirectoryFactory"; }
}
