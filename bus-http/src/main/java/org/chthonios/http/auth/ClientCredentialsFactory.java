package org.chthonios.http.auth;

import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/** Creates client credentials authentication from adapter settings. */
@Component
public final class ClientCredentialsFactory implements AuthenticationFactory {
    private static final Set<String> FIELDS = Set.of("token-url", "client-id", "client-secret", "scope",
            "client-authentication");
    private final SSLContext tls;
    private final LongSupplier ticker;

    /** Creates the factory with the default TLS settings and the system clock. */
    public ClientCredentialsFactory() {
        this(null, System::nanoTime);
    }

    ClientCredentialsFactory(SSLContext tls, LongSupplier ticker) {
        this.tls = tls;
        this.ticker = ticker;
    }

    @Override public String type() { return "oauth2-client-credentials"; }

    @Override public BackendAuthentication create(Map<String, String> settings) {
        if (!FIELDS.containsAll(settings.keySet())) throw invalid();
        String id = required(settings, "client-id");
        String secret = required(settings, "client-secret");
        boolean basic = switch (settings.getOrDefault("client-authentication", "client-secret-post")) {
            case "client-secret-basic" -> true;
            case "client-secret-post" -> false;
            default -> throw invalid();
        };
        URI uri;
        try {
            uri = new URI(required(settings, "token-url"));
        } catch (URISyntaxException ignored) {
            throw invalid();
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || uri.getRawAuthority().endsWith(":")
                || uri.getPort() == 0 || uri.getPort() > 65535) throw invalid();
        return new ClientCredentials(new TokenEndpoint(uri, tls, id, secret, settings.get("scope"), basic), ticker);
    }

    private static String required(Map<String, String> settings, String field) {
        String value = settings.get(field);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid client credentials configuration");
    }
}
