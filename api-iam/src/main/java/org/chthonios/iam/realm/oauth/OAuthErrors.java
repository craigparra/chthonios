package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;

import java.io.IOException;
import java.util.Map;

/**
 * Writes every refusal of a realm endpoint as JSON with {@code error} and {@code error_description}. The description
 * depends only on the code, so nothing about the user, the secret or the cause can reach the caller.
 *
 * @since 1.0.0
 */
public final class OAuthErrors {

    /** There is no such realm or endpoint. */
    public static final String NOT_FOUND = "not_found";
    /** The audience asked for is not granted (RFC 8707). */
    public static final String INVALID_TARGET = "invalid_target";

    private static final Reply OTHER = new Reply(400, "The request was refused.");
    private static final Map<String, Reply> REPLIES = Map.of(
            OAuth2ErrorCodes.INVALID_REQUEST, new Reply(400, "The request is malformed, repeats a field that may be "
                    + "sent once, or has parameters in the URL instead of the form."),
            OAuth2ErrorCodes.INVALID_CLIENT, new Reply(401,
                    "Unknown client, wrong secret, or this account may not swap a password for a token."),
            OAuth2ErrorCodes.INVALID_TOKEN, new Reply(401, "The token is not valid here, or has expired."),
            OAuth2ErrorCodes.INVALID_SCOPE, new Reply(400, "None of the scopes asked for is granted."),
            INVALID_TARGET, new Reply(400, "None of the resources asked for is granted."),
            OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE, new Reply(400, "This grant_type is not supported."),
            OAuth2ErrorCodes.UNSUPPORTED_TOKEN_TYPE, new Reply(400, "Access tokens cannot be revoked, because services "
                    + "check them without asking IAM. They stop working when they expire."),
            OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE, new Reply(503,
                    "Something IAM depends on is unavailable. Try again later."),
            NOT_FOUND, new Reply(404, "There is no such realm or endpoint."));

    private OAuthErrors() {
    }

    /**
     * @param code the error code
     * @return an exception that {@link #write} turns into the reply for that code
     */
    public static OAuth2AuthenticationException refused(String code) {
        return new OAuth2AuthenticationException(code);
    }

    /**
     * Writes the reply for a refusal.
     *
     * @param response  the response to write to
     * @param exception the refusal; one without an OAuth error means the caller did not say who they are
     * @throws IOException when the response cannot be written
     */
    public static void write(HttpServletResponse response, AuthenticationException exception) throws IOException {
        String code = code(exception);
        Reply reply = REPLIES.getOrDefault(code, OTHER);
        response.setStatus(reply.status());
        new OAuth2ErrorHttpMessageConverter().write(new OAuth2Error(code, reply.description(), null), null,
                new ServletServerHttpResponse(response));
    }

    /**
     * Writes the reply for a refusal. A client refused after sending a Basic header is also told that the realm takes
     * Basic credentials, as RFC 6749 section 5.2 requires.
     *
     * @param request   the request refused
     * @param response  the response to write to
     * @param exception the refusal
     * @throws IOException when the response cannot be written
     */
    public static void write(HttpServletRequest request, HttpServletResponse response,
                             AuthenticationException exception) throws IOException {
        if (code(exception).equals(OAuth2ErrorCodes.INVALID_CLIENT) && SentCredentials.usesBasic(request)) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE,
                    "Basic realm=\"" + RealmContext.current().name() + "\"");
        }
        write(response, exception);
    }

    private static String code(AuthenticationException exception) {
        return exception instanceof OAuth2AuthenticationException oauth ? oauth.getError().getErrorCode()
                : OAuth2ErrorCodes.INVALID_CLIENT;
    }

    private record Reply(int status, String description) {
    }
}
