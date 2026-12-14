package org.chthonios.iam.realm.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.chthonios.iam.realm.RealmContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;

import static java.util.Map.entry;

/**
 * Writes every refusal of a realm endpoint as JSON with {@code error} and {@code error_description}. The description
 * depends only on the code, so nothing about the user, the secret or the cause can reach the caller.
 *
 * @since 1.0.0
 */
public final class OAuthErrors {

    /** There is no such realm, endpoint or entry. */
    public static final String NOT_FOUND = "not_found";
    /** The realm knows no such user for a group lookup. */
    public static final String USER_NOT_FOUND = "user_not_found";
    /** The realm already has what was to be created. */
    public static final String ALREADY_EXISTS = "already_exists";
    /** The audience asked for is not granted (RFC 8707). */
    public static final String INVALID_TARGET = "invalid_target";

    private static final Reply OTHER = new Reply(400, "The request was refused.");
    private static final Map<String, Reply> REPLIES = Map.ofEntries(
            entry(OAuth2ErrorCodes.INVALID_REQUEST, new Reply(400, "The request is malformed, has a value that is "
                    + "missing or cannot be used, repeats a field that may be sent once, has parameters in the "
                    + "URL instead of the form, or asks for something that is not offered.")),
            entry(OAuth2ErrorCodes.INVALID_CLIENT, new Reply(401,
                    "Unknown client, wrong secret, or this account may not swap a password for a token.")),
            entry(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT, new Reply(400, "This client may not act for users.")),
            entry(OAuth2ErrorCodes.INVALID_GRANT, new Reply(400, "There is no such user.")),
            entry(OAuth2ErrorCodes.INVALID_TOKEN, new Reply(401,
                    "The bearer token is missing, is not valid here, or has expired.")),
            entry(OAuth2ErrorCodes.INSUFFICIENT_SCOPE, new Reply(403,
                    "The token is not for IAM, or does not hold the scope this needs.")),
            entry(OAuth2ErrorCodes.ACCESS_DENIED, new Reply(403, "The token belongs to a client or to a service acting "
                    + "for a user, or the request asks for more than the token allows.")),
            entry(OAuth2ErrorCodes.INVALID_SCOPE, new Reply(400, "None of the scopes asked for is granted.")),
            entry(INVALID_TARGET, new Reply(400, "None of the resources asked for is granted.")),
            entry(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE, new Reply(400, "This grant_type is not supported.")),
            entry(OAuth2ErrorCodes.UNSUPPORTED_TOKEN_TYPE, new Reply(400, "Access tokens cannot be revoked, because "
                    + "services check them without asking IAM. They stop working when they expire. The owner of a "
                    + "personal access token revokes it with DELETE at the realm's /tokens/{id}.")),
            entry(OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE, new Reply(503,
                    "Something IAM depends on is unavailable. Try again later.")),
            entry(OAuth2ErrorCodes.SERVER_ERROR, new Reply(500, "Something went wrong in IAM.")),
            entry(NOT_FOUND, new Reply(404, "There is no such realm, endpoint or entry.")),
            entry(USER_NOT_FOUND, new Reply(404, "There is no such user in this realm.")),
            entry(ALREADY_EXISTS, new Reply(409, "The realm already has one, in its database or its settings.")));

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
     * @param code        the error code
     * @param description what is wrong, in ASCII and without anything the caller sent
     * @return an exception that {@link #write} turns into the reply for that code, with this description instead of the
     *         usual one
     */
    public static OAuth2AuthenticationException refused(String code, String description) {
        return new Explained(new OAuth2Error(code, description, null));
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
        write(response, reply.status(), code, exception instanceof Explained explained
                ? explained.getError().getDescription() : reply.description());
    }

    /**
     * Writes the reply for a refusal that has only a status, such as one by Spring MVC.
     *
     * @param response the response to write to
     * @param status   the status, 400 or more
     * @throws IOException when the response cannot be written
     */
    public static void write(HttpServletResponse response, int status) throws IOException {
        String code = switch (status) {
            case 404 -> NOT_FOUND;
            case 503 -> OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE;
            default -> status < 500 ? OAuth2ErrorCodes.INVALID_REQUEST : OAuth2ErrorCodes.SERVER_ERROR;
        };
        write(response, status, code, REPLIES.get(code).description());
    }

    private static void write(HttpServletResponse response, int status, String code, String description)
            throws IOException {
        response.setStatus(status);
        new OAuth2ErrorHttpMessageConverter().write(new OAuth2Error(code, description, null), null,
                new ServletServerHttpResponse(response));
    }

    /**
     * Writes the reply for a refusal. A client refused after sending a Basic header is also told that the realm takes
     * Basic credentials, as RFC 6749 section 5.2 requires. A caller without a valid bearer token is told only that one
     * is needed: Spring's own challenge would add the server's internal address.
     *
     * @param request   the request refused
     * @param response  the response to write to
     * @param exception the refusal
     * @throws IOException when the response cannot be written
     */
    public static void write(HttpServletRequest request, HttpServletResponse response,
                             AuthenticationException exception) throws IOException {
        String code = code(exception);
        if (code.equals(OAuth2ErrorCodes.INVALID_TOKEN)) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        } else if (code.equals(OAuth2ErrorCodes.INVALID_CLIENT) && usesBasic(request)) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE,
                    "Basic realm=\"" + RealmContext.current().name() + "\"");
        }
        write(response, exception);
    }

    /** Whether the request offers Basic credentials, even if they cannot be decoded. */
    public static boolean usesBasic(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, "Basic ", 0, 6);
    }

    private static String code(AuthenticationException exception) {
        return exception instanceof OAuth2AuthenticationException oauth ? oauth.getError().getErrorCode()
                : OAuth2ErrorCodes.INVALID_CLIENT;
    }

    /** Tells our own descriptions from Spring's, which are not shown. */
    private static final class Explained extends OAuth2AuthenticationException {

        private Explained(OAuth2Error error) {
            super(error);
        }
    }

    private record Reply(int status, String description) {
    }
}
