package org.chthonios.iam.realm.oauth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;

/**
 * Refuses the bodies that {@link LimitedBody} cannot limit, because the server or Spring reads them for itself as soon
 * as anything asks for a parameter: uploads, which would go to the server's disk, and forms that do not say how long
 * they are. No operation of a realm takes an upload. It also refuses a body that says it is too long.
 *
 * <p>It has to run before every filter that asks for a parameter, so also before Spring Security.</p>
 *
 * @since 1.0.0
 */
class RealmBodyFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            require(request);
        } catch (OAuth2AuthenticationException e) {
            OAuthErrors.write(response, e);
            return;
        }
        chain.doFilter(request, response);
    }

    private static void require(HttpServletRequest request) {
        String type = request.getContentType() == null ? ""
                : request.getContentType().split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (type.startsWith("multipart/")) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST, "A realm takes no uploads.");
        }
        if (type.equals(MediaType.APPLICATION_FORM_URLENCODED_VALUE) && mayHaveUnsizedBody(request)) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST, "A form needs a Content-Length.");
        }
        LimitedBody.require(request.getContentLengthLong());
    }

    // In HTTP/1 a request with neither header has no body. Later versions do not say so in a header.
    private static boolean mayHaveUnsizedBody(HttpServletRequest request) {
        return request.getContentLengthLong() < 0 && (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null
                || !request.getProtocol().startsWith("HTTP/1."));
    }
}
