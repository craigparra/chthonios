package org.chthonios.user.link.gitlab;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.spi.link.OAuthConnect;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * GitLab's OpenID Connect authorization-code flow with PKCE {@code S256} and a nonce, scope {@code openid read_user}.
 * The proved external ID is the ID token's {@code sub}; the email claim is never read.
 *
 * <p>The ID token comes straight from GitLab's token endpoint over the adapter's TLS connection, so, as OIDC Core
 * 3.1.3.7 allows, its signature is not checked; {@code iss}, {@code aud}, {@code azp}, {@code exp} and {@code nonce}
 * are.
 */
final class GitLabConnect implements OAuthConnect {
    static final String SCOPE = "openid read_user";
    private static final long CLOCK_SKEW_SECONDS = 60;
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final Map<String, String> FORM = Map.of(
            "Content-Type", "application/x-www-form-urlencoded", "Accept", "application/json");

    private final HttpAdapter token;
    private final String clientId;
    private final URI authorizeUrl;
    private final String issuer;
    private final Clock clock;

    GitLabConnect(HttpAdapter token, String clientId, URI authorizeUrl, String issuer, Clock clock) {
        this.token = token;
        this.clientId = clientId;
        this.authorizeUrl = authorizeUrl;
        this.issuer = issuer;
        this.clock = clock;
    }

    @Override public URI authorize(String state, String nonce, String codeChallenge, URI redirect) {
        if (blank(state) || blank(nonce) || blank(codeChallenge) || redirect == null || !redirect.isAbsolute()) {
            throw new IllegalArgumentException("Invalid GitLab authorization request");
        }
        var params = new LinkedHashMap<String, String>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", redirect.toString());
        params.put("scope", SCOPE);
        params.put("state", state);
        params.put("nonce", nonce);
        params.put("code_challenge", codeChallenge);
        params.put("code_challenge_method", "S256");
        return URI.create(authorizeUrl + "?" + form(params));
    }

    @Override public String exchange(String code, String verifier, String nonce, URI redirect)
            throws LinkUnavailableException {
        if (blank(code) || blank(verifier) || blank(nonce) || redirect == null || !redirect.isAbsolute()) {
            throw new IllegalArgumentException("Invalid GitLab authorization response");
        }
        var params = new LinkedHashMap<String, String>();
        params.put("grant_type", "authorization_code");
        params.put("code", code);
        params.put("redirect_uri", redirect.toString());
        params.put("code_verifier", verifier);
        var reply = GitLabLinkProvider.call(token,
                new HttpRequestContext(FORM, null, "POST", "/oauth/token", form(params)));
        int status = reply.status();
        // RFC 6749 5.2: 400 means the code, verifier or redirect was refused (invalid_grant and kin). 401 means
        // invalid_client, a misconfiguration rather than the user's doing, so it falls through to unavailability.
        if (status == 400) throw new IllegalArgumentException("GitLab refused the authorization code");
        if (status / 100 != 2) throw GitLabLinkProvider.unusable();
        var idToken = idToken(reply.body());
        return subject(idToken, nonce);
    }

    private static String idToken(JsonNode body) throws LinkUnavailableException {
        try {
            if (body != null && body.isString()) body = JSON.readTree(body.stringValue());
        } catch (RuntimeException unreadable) {
            throw GitLabLinkProvider.unusable();
        }
        var idToken = body == null ? null : body.get("id_token");
        if (idToken == null || !idToken.isString() || idToken.stringValue().isBlank()) {
            throw GitLabLinkProvider.unusable();
        }
        return idToken.stringValue();
    }

    /** The verified {@code sub}, or a fixed refusal that carries nothing from the token. */
    private String subject(String idToken, String nonce) {
        try {
            var parts = idToken.split("\\.", -1);
            if (parts.length == 3) {
                var claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
                if (claims.isObject() && issued(claims) && addressed(claims) && current(claims)
                        && same(claims.get("nonce"), nonce)) {
                    var sub = claims.get("sub");
                    if (sub != null && sub.isString() && GitLabLinkProvider.USER_ID.matcher(sub.stringValue()).matches()) {
                        return sub.stringValue();
                    }
                }
            }
        } catch (RuntimeException malformed) {
            // Fall through to the fixed refusal; the cause could quote the token.
        }
        throw new IllegalArgumentException("GitLab ID token did not verify");
    }

    private boolean issued(JsonNode claims) {
        var iss = claims.get("iss");
        return iss != null && iss.isString() && iss.stringValue().equals(issuer);
    }

    private boolean addressed(JsonNode claims) {
        var aud = claims.get("aud");
        boolean included = false;
        if (aud != null && aud.isString()) {
            included = aud.stringValue().equals(clientId);
        } else if (aud != null && aud.isArray() && !aud.isEmpty()) {
            for (var value : aud) {
                if (!value.isString()) return false;
                included |= value.stringValue().equals(clientId);
            }
        }
        // OIDC Core 3.1.3.7 (4, 5): an authorized party, when named, must be this client.
        var azp = claims.get("azp");
        return included && (azp == null || azp.isString() && azp.stringValue().equals(clientId));
    }

    private boolean current(JsonNode claims) {
        var exp = claims.get("exp");
        return exp != null && exp.isIntegralNumber() && exp.canConvertToLong()
                && clock.instant().getEpochSecond() < exp.longValue() + CLOCK_SKEW_SECONDS;
    }

    private static boolean same(JsonNode claim, String expected) {
        return claim != null && claim.isString()
                && MessageDigest.isEqual(claim.stringValue().getBytes(UTF_8), expected.getBytes(UTF_8));
    }

    private static String form(Map<String, String> params) {
        var joined = new StringJoiner("&");
        params.forEach((key, value) -> joined.add(encode(key) + "=" + encode(value)));
        return joined.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, UTF_8).replace("+", "%20");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    @Override public String toString() { return "GitLabConnect"; }
}
