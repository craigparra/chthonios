package org.chthonios.iam.realm;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Transport requirements for configured public IAM and IAC roots.
 *
 * @since 1.0.0
 */
public final class PublicOrigin {

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private PublicOrigin() {
    }

    /**
     * @param uri a configured public service root
     * @return whether its origin uses HTTPS or is an HTTP loopback development origin
     */
    public static boolean allows(URI uri) {
        String host = uri.getHost();
        return host != null && ("https".equalsIgnoreCase(uri.getScheme())
                || ("http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK.contains(host.toLowerCase(Locale.ROOT))));
    }
}
