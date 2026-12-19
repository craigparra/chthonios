package org.chthonios.message.provider.inbox;

import org.chthonios.core.sdk.Iam;

import java.util.Map;

/** A single request's grant parameters. No identity is inherited from the gateway worker. */
record InboxGrant(Iam iam, String audience, String secret, String correlationId) {
    /** Returns an access token for delivering to inboxes. Fails unless IAM returns a usable bearer token. */
    String bearer(String realm, String client) throws Exception {
        var reply = iam.call(realm, "token", Iam.basic(client, secret),
                Map.of("grant_type", "client_credentials", "resource", audience, "scope", "inbox:deliver"),
                correlationId);
        var body = reply.body();
        if (reply.status() != 200 || body == null || !"Bearer".equalsIgnoreCase(body.path("token_type").stringValue())) {
            throw new IllegalStateException("Inbox grant refused");
        }
        var token = body.path("access_token");
        var expires = body.path("expires_in");
        if (!token.isString() || token.stringValue().isBlank()
                || token.stringValue().chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
                || !expires.isIntegralNumber() || !expires.canConvertToLong() || expires.longValue() <= 0) {
            throw new IllegalStateException("Invalid inbox grant");
        }
        return token.stringValue();
    }

    @Override public String toString() { return "InboxGrant"; }
}
