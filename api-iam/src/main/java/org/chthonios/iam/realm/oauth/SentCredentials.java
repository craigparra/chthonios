package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.util.StringUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * The ID and secret a request carries. OAuth says to percent-encode both in a Basic header, but {@code curl -u} does
 * not, so a Basic header gives each as it was sent and then, only if that differs, decoded.
 *
 * @param method  how they were sent
 * @param ids     the IDs to try, in order
 * @param secrets the secrets to try, in order
 * @since 1.0.0
 */
record SentCredentials(ClientAuthenticationMethod method, List<String> ids, List<String> secrets) {

    private static final String BASIC = "Basic ";
    private static final char UNDECODABLE = '�';

    /**
     * Reads the Basic header or, without one, the form.
     *
     * @param request the request
     * @return the credentials, or empty when there are none
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code invalid_request} when
     *                                                     they cannot be read, or the URL has a query string;
     *                                                     {@code invalid_client} when an ID holds a control character
     */
    static Optional<SentCredentials> read(HttpServletRequest request) {
        // The servlet API mixes the query string into the form, and Spring ignores a form field whose name appears
        // in it. Refusing one keeps secrets out of URLs, and stops a dropped scope from widening a token.
        if (StringUtils.hasLength(request.getQueryString())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        Optional<SentCredentials> sent = usesBasic(request)
                ? Optional.of(basic(request.getHeader(HttpHeaders.AUTHORIZATION).substring(BASIC.length())))
                : form(request);
        // A database that refuses such a character looks like one that is down, and anyone can send one.
        if (sent.stream().flatMap(found -> found.ids().stream())
                .anyMatch(id -> id.chars().anyMatch(Character::isISOControl))) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
        }
        return sent;
    }

    private static Optional<SentCredentials> form(HttpServletRequest request) {
        String id = field(request, OAuth2ParameterNames.CLIENT_ID);
        String secret = field(request, OAuth2ParameterNames.CLIENT_SECRET);
        return id == null || secret == null ? Optional.empty() : Optional.of(new SentCredentials(
                ClientAuthenticationMethod.CLIENT_SECRET_POST, List.of(id), List.of(secret)));
    }

    static boolean usesBasic(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, BASIC, 0, BASIC.length());
    }

    /** Leaves the values out, so logging credentials cannot leak them. */
    @Override
    public String toString() {
        return "SentCredentials[method=" + method.getValue() + "]";
    }

    private static SentCredentials basic(String encoded) {
        String[] pair;
        try {
            pair = new String(Base64.getDecoder().decode(encoded.strip()), StandardCharsets.UTF_8).split(":", 2);
        } catch (IllegalArgumentException e) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (pair.length != 2) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return new SentCredentials(ClientAuthenticationMethod.CLIENT_SECRET_BASIC, candidates(pair[0]),
                candidates(pair[1]));
    }

    private static List<String> candidates(String raw) {
        try {
            String decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
            boolean useful = !decoded.equals(raw) && decoded.indexOf(UNDECODABLE) < 0;
            return useful ? List.of(raw, decoded) : List.of(raw);
        } catch (IllegalArgumentException e) {
            return List.of(raw);
        }
    }

    /**
     * @param request the request
     * @param name    the name of a form field
     * @return its value, or null when it was not sent
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code invalid_request} when it
     *                                                                                was sent more than once
     */
    static String field(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        if (values != null && values.length > 1) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return values == null ? null : values[0];
    }
}
