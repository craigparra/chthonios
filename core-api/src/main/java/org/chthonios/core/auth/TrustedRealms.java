package org.chthonios.core.auth;

import java.net.URI;
import java.util.HashSet;
import java.util.List;

/**
 * The issuers a service trusts, in the order to try when a token has no issuer.
 *
 * @param baseUrl IAM's public base URL, without a trailing slash
 * @param names   the realm names, excluding the reserved prefixes of client and system identities
 * @since 1.0.0
 */
public record TrustedRealms(String baseUrl, List<String> names) {

    /** Checks the issuer settings before accepting any traffic. */
    public TrustedRealms {
        URI uri = URI.create(baseUrl);
        if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getQuery() != null || uri.getFragment() != null || baseUrl.endsWith("/")) {
            throw new IllegalArgumentException("IAM needs an absolute HTTP or HTTPS base URL without a trailing slash");
        }
        names = List.copyOf(names);
        if (names.isEmpty() || new HashSet<>(names).size() != names.size()) {
            throw new IllegalArgumentException("List at least one trusted realm and list each only once");
        }
        for (String name : names) {
            if (!name.matches("[a-z0-9-]+") || name.equals("client") || name.equals("system")) {
                throw new IllegalArgumentException("Invalid or reserved trusted realm name");
            }
        }
    }
}
