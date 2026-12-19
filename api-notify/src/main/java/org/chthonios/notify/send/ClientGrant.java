package org.chthonios.notify.send;

import org.chthonios.core.sdk.Iam;

import java.util.Map;

/**
 * A client credentials grant fetched for one request. No identity is inherited from the calling worker, and neither
 * the secret nor the token is ever logged.
 */
public record ClientGrant(Iam iam, String correlationId) {
    /** An access token and its lifetime in seconds. The token is never printed. */
    public record Bearer(String token, long expiresIn) {
        /** Requires a token and a positive lifetime. */
        public Bearer {
            if (token == null || token.isBlank() || expiresIn <= 0) throw new IllegalArgumentException("Invalid bearer");
        }

        @Override public String toString() { return "Bearer[expiresIn=" + expiresIn + "]"; }
    }

    /** Returns an access token from a client credentials grant. */
    public String bearer(String realm, String client, String secret, String audience, String scope) throws Exception {
        return grant(realm, client, secret, audience, scope).token();
    }

    /** Requests an access token with a client credentials grant. Fails unless IAM returns a usable bearer token. */
    public Bearer grant(String realm, String client, String secret, String audience, String scope) throws Exception {
        var reply = iam.call(realm, "token", Iam.basic(client, secret),
                Map.of("grant_type", "client_credentials", "resource", audience, "scope", scope), correlationId);
        var body = reply.body();
        if (reply.status() != 200 || body == null || !"Bearer".equalsIgnoreCase(body.path("token_type").stringValue())) {
            throw new IllegalStateException("Client grant refused");
        }
        var token = body.path("access_token");
        var expires = body.path("expires_in");
        if (!token.isString() || token.stringValue().isBlank()
                || token.stringValue().chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
                || !expires.isIntegralNumber() || !expires.canConvertToLong() || expires.longValue() <= 0) {
            throw new IllegalStateException("Invalid client grant");
        }
        return new Bearer(token.stringValue(), expires.longValue());
    }

    @Override public String toString() { return "ClientGrant"; }
}
