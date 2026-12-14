package org.chthonios.iam.realm.access;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.user.GroupService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.chthonios.iam.realm.web.OAuthErrors.refused;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_SCOPE;

/**
 * Decides the audiences and scopes of a token from what its user, or its client, is granted and what was asked
 * for. Scopes belong to the audience that grants them, so dropping an audience drops the scopes only it gave.
 *
 * @since 1.0.0
 */
public class AccessService {

    private final GroupService groups;
    private final TargetPolicy targets;

    /**
     * @param groups  where a user's groups come from
     * @param targets the audience and scope policy
     */
    public AccessService(GroupService groups, TargetPolicy targets) {
        this.targets = targets;
        this.groups = groups;
    }

    /**
     * Everything granted to the user, to their groups and to {@code system:authenticated}.
     * It does not check that the user exists: the caller must find the user in the realm's chain first.
     *
     * @param realm    the realm
     * @param username the user, whatever the capitals
     * @return the grants from every store
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the user's groups cannot be found
     */
    public List<Grant> granted(Realm realm, String username) {
        return granted(realm, username, null);
    }

    /**
     * Does the same as {@link #granted(Realm, String)} for a token that counts only some of its user's groups. What is
     * granted to the user, or to {@code system:authenticated}, always counts.
     *
     * @param realm      the realm
     * @param username   the user, whatever the capitals
     * @param groupLimit the only groups that count, whatever the capitals. Null means all, and empty means none
     * @return the grants from every store
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the user's groups cannot be found
     */
    public List<Grant> granted(Realm realm, String username, Set<String> groupLimit) {
        return granted(realm, username, groupLimit, null);
    }

    /** As {@link #granted(Realm, String, Set)} with the verified sign-in reference. */
    public List<Grant> granted(Realm realm, String username, Set<String> groupLimit, String evidenceId) {
        Set<String> held = groups.groups(realm, username, evidenceId);
        Set<String> all = new HashSet<>(groupLimit == null ? held : GroupService.named(held, groupLimit));
        all.add(GroupService.AUTHENTICATED);
        Set<String> immutable = Set.copyOf(all);
        List<Grant> result = new ArrayList<>();
        for (RealmStore store : realm.stores()) {
            result.addAll(store.grants(username, immutable));
        }
        return List.copyOf(result);
    }

    /**
     * What was both asked for and granted to the user.
     * It does not check that the user exists: the caller must find the user in the realm's chain first.
     *
     * @param realm     the realm
     * @param username  the user
     * @param scopes    the scopes asked for; empty means everything granted
     * @param audiences the audiences asked for; empty means everything granted
     * @return the audiences and scopes for the token
     * @throws OAuth2AuthenticationException {@code invalid_target} for conflicting or ungranted targets,
     *                                       {@code invalid_scope} for invalid grants or no matching scopes
     */
    public Access forUser(Realm realm, String username, Set<String> scopes, Set<String> audiences) {
        return forUser(realm, username, scopes, audiences, null);
    }

    /** As {@link #forUser(Realm, String, Set, Set)} with the verified sign-in reference. */
    public Access forUser(Realm realm, String username, Set<String> scopes, Set<String> audiences, String evidenceId) {
        return targets.select(byAudience(granted(realm, username, null, evidenceId)), audiences, scopes);
    }

    /**
     * What a client may get for a user: the user's grants, kept only for the client's audiences and cut to the
     * client's scopes, then the request applied. A client with no audiences or scopes gets nothing for them.
     * It does not check that the user exists: the caller must find the user in the realm's chain first.
     *
     * @param realm     the realm
     * @param username  the user
     * @param client    the client the user signs in through
     * @param scopes    the scopes asked for; empty means everything allowed
     * @param audiences the audiences asked for; empty means everything allowed
     * @return the audiences and scopes for the token
     * @throws OAuth2AuthenticationException as for {@link #forUser}
     */
    public Access forUserThrough(Realm realm, String username, RealmClient client, Set<String> scopes,
                                 Set<String> audiences) {
        Map<String, Set<String>> capped = targets.clientGrants(client);
        Map<String, Set<String>> user = byAudience(granted(realm, username));
        if (!targets.validGrants(user)) {
            throw refused(INVALID_SCOPE);
        }
        capped.keySet().retainAll(user.keySet());
        capped.forEach((audience, scopesForClient) -> scopesForClient.retainAll(user.get(audience)));
        return targets.select(capped, audiences, scopes);
    }

    /**
     * What a client may get for itself. Its scope ceiling applies to every matching audience.
     *
     * @param client    the client
     * @param scopes    the scopes asked for; empty means all of the client's
     * @param audiences the audiences asked for; empty means all of the client's
     * @return the audiences and scopes for the token
     * @throws OAuth2AuthenticationException as for {@link #forUser}
     */
    public Access forClient(RealmClient client, Set<String> scopes, Set<String> audiences) {
        return targets.select(targets.clientGrants(client), audiences, scopes);
    }

    /**
     * What is left of something given to the user earlier. Unlike a request, holding no scopes or no audiences never
     * means everything.
     * It does not check that the user exists: the caller must find the user in the realm's chain first.
     *
     * @param realm      the realm
     * @param username   the user
     * @param held       the audiences given, each with the scopes given for it
     * @param groupLimit the only groups that count, as for {@link #granted(Realm, String, Set)}
     * @return the audiences the user is still granted, with the scopes still granted for the same audience, or empty
     *         when no audience is left, targets conflict or current grants are invalid
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the user's groups cannot be found
     */
    public Optional<Access> stillGranted(Realm realm, String username, Map<String, Set<String>> held,
                                         Set<String> groupLimit) {
        return stillGranted(realm, username, held, groupLimit, null);
    }

    /** Rechecks a prior grant using only its original sign-in's memberships. */
    public Optional<Access> stillGranted(Realm realm, String username, Map<String, Set<String>> held,
                                         Set<String> groupLimit, String evidenceId) {
        if (targets.ambiguous(held.keySet())) {
            return Optional.empty();
        }
        Map<String, Set<String>> granted = byAudience(granted(realm, username, groupLimit, evidenceId));
        if (!targets.validGrants(granted)) {
            return Optional.empty();
        }
        granted.keySet().retainAll(held.keySet());
        if (granted.isEmpty()) {
            return Optional.empty();
        }
        Set<String> scopes = new HashSet<>();
        granted.forEach((audience, now) -> now.stream().filter(held.get(audience)::contains).forEach(scopes::add));
        return Optional.of(new Access(granted.keySet(), scopes));
    }

    private static Map<String, Set<String>> byAudience(List<Grant> grants) {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (Grant grant : grants) {
            result.computeIfAbsent(grant.audience(), a -> new HashSet<>()).addAll(grant.scopes());
        }
        return result;
    }
}
