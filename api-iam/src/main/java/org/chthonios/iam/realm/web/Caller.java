package org.chthonios.iam.realm.web;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import org.chthonios.iam.realm.Realm;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

/**
 * Whoever sent a valid bearer token. It is the authenticated principal of a request to a realm's own endpoints.
 *
 * @param realm      the realm that issued the token, which is also the realm of the request
 * @param subject    the token's subject: a username, or {@code client:} and the ID of a registered client
 * @param client     whether the subject is a registered client rather than a user
 * @param audiences  the audiences the token is for
 * @param scopes     the scopes the token holds; empty when it holds none
 * @param groupLimit the only groups the token may show or use, of those its user is in. Null means no limit. An empty
 *                   set means no groups at all.
 * @param patExpires when the personal access token that was sent stops working, or null when it was an access token
 * @param actor      the subject of the service that acts for the user, or null when the user, or client, acts itself
 * @param evidenceId opaque sign-in reference or null for a local sign-in
 * @param evidenceExpiresAt exclusive evidence deadline or null for a local sign-in
 * @since 1.0.0
 */
public record Caller(Realm realm, String subject, boolean client, Set<String> audiences, Set<String> scopes,
                     Set<String> groupLimit, Instant patExpires, String actor, String evidenceId, Instant evidenceExpiresAt) {

    /** Creates a caller for a local user or client. */
    public Caller(Realm realm, String subject, boolean client, Set<String> audiences, Set<String> scopes,
                  Set<String> groupLimit, Instant patExpires, String actor) {
        this(realm, subject, client, audiences, scopes, groupLimit, patExpires, actor, null, null);
    }

    /** Copies the sets so a caller cannot change after it is made. */
    public Caller {
        if ((evidenceId == null) != (evidenceExpiresAt == null) || evidenceId != null && (client || evidenceId.isBlank())) {
            throw new IllegalArgumentException("Invalid membership evidence");
        }
        audiences = Set.copyOf(audiences);
        scopes = Set.copyOf(scopes);
        groupLimit = groupLimit == null ? null : Set.copyOf(groupLimit);
    }

    /**
     * @return the caller of the request this thread is serving
     * @throws IllegalStateException when the request was not let in by a bearer token
     */
    public static Caller current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Caller caller) {
            return caller;
        }
        throw new IllegalStateException("This thread is not serving a request with a bearer token");
    }

    /**
     * @param audience an audience
     * @param scope    a scope
     * @return whether the token is for the audience and holds the scope
     */
    public boolean holds(String audience, String scope) {
        return audiences.contains(audience) && scopes.contains(scope);
    }

    /**
     * Refuses the request unless the token is for the audience and holds the scope.
     *
     * @param audience the audience needed
     * @param scope    the scope needed
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code insufficient_scope}, a 403
     */
    public void require(String audience, String scope) {
        if (!holds(audience, scope)) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INSUFFICIENT_SCOPE);
        }
    }

    /**
     * Refuses the request when a service acts for the user. Its token lasts seconds, so it must not be turned into
     * anything that lasts longer.
     *
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code access_denied}, a 403
     */
    public void requireNoActor() {
        if (actor != null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.ACCESS_DENIED);
        }
    }

    /**
     * @param name a subject
     * @return whether it names this caller, whatever the capitals
     */
    public boolean is(String name) {
        return subject.toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT));
    }
}
