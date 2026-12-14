package org.chthonios.core.model.auth;

import java.util.List;

/**
 * The identity and grants of a checked token. Group membership is looked up when needed.
 *
 * @param realm      the realm that issued the token
 * @param subject    the name in that realm
 * @param audience   the services this token may reach
 * @param scopes     what the token allows
 * @param groupLimit the only groups a PAT allows, or null for no restriction
 * @param roles      empty for realm tokens, retained to read events from the previous release
 * @param expires    milliseconds since the epoch
 * @since 1.0.0
 */
public record AuthenticationDetails(String realm, String subject, List<String> audience, List<String> scopes,
                                    List<String> groupLimit, List<String> roles, long expires) {

    /** Freezes the grants, including when the details are shared by cached PAT checks. */
    public AuthenticationDetails {
        if (realm == null) {
            // Remove next release, once all events from before realms have been handled.
            realm = "default";
            scopes = List.of("iac:read", "iac:write");
            groupLimit = roles;
            roles = List.of();
        }
        audience = audience == null ? List.of() : List.copyOf(audience);
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
        groupLimit = groupLimit == null ? null : List.copyOf(groupLimit);
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    /** Retains the roles used by the old sign-in paths until they are removed. */
    public AuthenticationDetails(String subject, List<String> audience, List<String> roles, long expires) {
        this("default", subject, audience, List.of("iac:read", "iac:write"), roles, roles, expires);
    }

    /** Returns the subject as named in a RoleBinding. */
    public String name() {
        return "default".equals(realm) ? subject : realm + ":" + subject;
    }

    /** Returns whether the token grants this scope. */
    public boolean has(String scope) {
        return scopes.contains(scope);
    }
}
