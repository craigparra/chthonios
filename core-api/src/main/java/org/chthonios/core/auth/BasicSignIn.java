package org.chthonios.core.auth;

import org.chthonios.core.sdk.Iam;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;

import java.util.Map;

/**
 * Exchanges an HTTP Basic header for a short-lived token in the service's realm.
 * Only IAM interprets the username and password.
 *
 * @since 1.0.0
 */
public class BasicSignIn implements AuthenticationProvider {
    private final Iam iam;
    private final TokenChecker tokens;
    private final String realm;
    private final Map<String, String> grant;

    /**
     * @param iam      the bus client
     * @param tokens   checker for local sign-in, or null for an exchange-only client
     * @param realm    the realm to sign in to
     * @param audience the service that will check the token
     */
    public BasicSignIn(Iam iam, TokenChecker tokens, String realm, String audience) {
        this.iam = iam;
        this.tokens = tokens;
        this.realm = realm;
        this.grant = Map.of("grant_type", "client_credentials", "resource", audience, "token_lifetime", "10");
    }

    /**
     * @param authorizationHeader the original Basic header, including the scheme
     * @return a token for a single service call
     * @throws BadCredentialsException if IAM refuses the credentials
     * @throws AccessDeniedException if IAM refuses the requested audience or scopes
     * @throws AuthenticationServiceException if IAM cannot answer
     */
    public String token(String authorizationHeader) {
        Iam.Reply reply;
        try {
            reply = iam.call(realm, "token", authorizationHeader, grant);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthenticationServiceException("IAM unavailable");
        } catch (Exception e) {
            throw new AuthenticationServiceException("IAM unavailable");
        }
        var code = reply.body() == null ? null : reply.body().get("error");
        String error = code != null && code.isString() ? code.stringValue() : null;
        if (reply.status() == 403 || (reply.status() == 400
                && ("invalid_target".equals(error) || "invalid_scope".equals(error)))) {
            throw new AccessDeniedException("Token does not grant this audience");
        }
        if (reply.status() == 400 || reply.status() == 401) {
            throw new BadCredentialsException("Invalid credentials");
        }
        if (reply.status() != 200 || reply.body() == null
                || !reply.body().path("token_type").isString()
                || !"Bearer".equalsIgnoreCase(reply.body().get("token_type").stringValue())) {
            throw new AuthenticationServiceException("IAM unavailable");
        }
        var access = reply.body().path("access_token");
        if (!access.isString() || access.stringValue().isBlank()) {
            throw new AuthenticationServiceException("IAM unavailable");
        }
        return access.stringValue();
    }

    /** Checks the issued token and returns the same identity as a direct bearer sign-in. */
    @Override
    public Authentication authenticate(Authentication authentication) {
        String value = token((String) authentication.getCredentials());
        return tokens.authenticate(new BearerTokenAuthenticationToken(value));
    }

    /** Only accepts Basic credentials supplied by the service's HTTP chain. */
    @Override
    public boolean supports(Class<?> authentication) {
        return tokens != null && UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
