package org.chthonios.core.sdk;

import java.util.Map;

/**
 * Calls IAM as the confidential client of one application. Browser cookies stay out of message headers.
 *
 * @since 1.0.0
 */
public final class BrowserIam {

    private final Iam iam;
    private final String authorization;

    /**
     * @param iam the realm transport
     * @param id the application's machine client ID
     * @param secret its secret
     */
    public BrowserIam(Iam iam, String id, String secret) {
        this.iam = iam;
        authorization = Iam.basic(id, secret);
    }

    /**
     * @param realm the trusted realm
     * @param app the registered application ID
     * @param path the local destination including the application root
     * @param binding a fresh 256-bit unpadded base64url cookie for this tab
     * @return authorization_url, issuer and state, or a refusal
     * @throws Exception when the transport fails
     */
    public Iam.Reply start(String realm, String app, String path, String binding) throws Exception {
        return iam.call(realm, "browser.start", authorization, Map.of("app", app, "path", path, "binding", binding));
    }

    /**
     * @param realm the trusted realm
     * @param state the returned state
     * @param code the single-use authorization code
     * @param binding the original cookie for this state
     * @return handle, issuer, path and expires_at (UTC epoch milliseconds, zero for a session cookie), or a refusal
     * @throws Exception when the transport fails
     */
    public Iam.Reply complete(String realm, String state, String code, String binding) throws Exception {
        return iam.call(realm, "browser.complete", authorization,
                Map.of("state", state, "code", code, "binding", binding));
    }

    /**
     * @param realm the trusted realm
     * @param handle the opaque application cookie
     * @return access_token for this request only, or a refusal
     * @throws Exception when the transport fails
     */
    public Iam.Reply resolve(String realm, String handle) throws Exception {
        return iam.call(realm, "browser.resolve", authorization, Map.of("handle", handle));
    }
}
