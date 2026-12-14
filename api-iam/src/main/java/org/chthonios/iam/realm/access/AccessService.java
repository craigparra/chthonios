package org.chthonios.iam.realm.access;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.user.GroupService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Decides the audiences and scopes of a token from what its user, or its client, is granted and what was asked
 * for. Scopes belong to the audience that grants them, so dropping an audience drops the scopes only it gave.
 *
 * @since 1.0.0
 */
public class AccessService {

    private static final String INVALID_TARGET = "invalid_target";

    private final GroupService groups;

    /**
     * @param groups where a user's groups come from
     */
    public AccessService(GroupService groups) {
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
        Set<String> held = groups.groups(realm, username);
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
     * @throws OAuth2AuthenticationException {@code invalid_target} when audiences were asked for and none is
     *                                       granted, otherwise {@code invalid_scope} when nothing is left
     */
    public Access forUser(Realm realm, String username, Set<String> scopes, Set<String> audiences) {
        return apply(byAudience(granted(realm, username)), scopes, audiences);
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
        Map<String, Set<String>> capped = new LinkedHashMap<>();
        byAudience(granted(realm, username)).forEach((audience, granted) -> {
            if (client.audiences().contains(audience)) {
                Set<String> kept = new HashSet<>(granted);
                kept.retainAll(client.scopes());
                capped.put(audience, kept);
            }
        });
        return apply(capped, scopes, audiences);
    }

    /**
     * What a client may get for itself: its own audiences and scopes are what it is granted, and a scope is not
     * tied to one audience.
     *
     * @param client    the client
     * @param scopes    the scopes asked for; empty means all of the client's
     * @param audiences the audiences asked for; empty means all of the client's
     * @return the audiences and scopes for the token
     * @throws OAuth2AuthenticationException as for {@link #forUser}
     */
    public Access forClient(RealmClient client, Set<String> scopes, Set<String> audiences) {
        Map<String, Set<String>> own = new LinkedHashMap<>();
        client.audiences().forEach(audience -> own.put(audience, client.scopes()));
        return apply(own, scopes, audiences);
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
     *         when no audience is left
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the user's groups cannot be found
     */
    public Optional<Access> stillGranted(Realm realm, String username, Map<String, Set<String>> held,
                                         Set<String> groupLimit) {
        Map<String, Set<String>> granted = byAudience(granted(realm, username, groupLimit));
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

    private static Access apply(Map<String, Set<String>> granted, Set<String> scopes, Set<String> audiences) {
        Map<String, Set<String>> left = new LinkedHashMap<>(granted);
        if (!audiences.isEmpty()) {
            left.keySet().retainAll(audiences);
            if (left.isEmpty()) {
                throw refused(INVALID_TARGET);
            }
        }
        if (!scopes.isEmpty()) {
            Map<String, Set<String>> asked = new LinkedHashMap<>();
            left.forEach((audience, given) -> {
                Set<String> both = new HashSet<>(given);
                both.retainAll(scopes);
                if (!both.isEmpty()) {
                    asked.put(audience, both);
                }
            });
            left = asked;
        }
        if (left.isEmpty()) {
            throw refused(OAuth2ErrorCodes.INVALID_SCOPE);
        }
        Set<String> allScopes = new HashSet<>();
        left.values().forEach(allScopes::addAll);
        return new Access(left.keySet(), allScopes);
    }

    private static OAuth2AuthenticationException refused(String code) {
        return new OAuth2AuthenticationException(new OAuth2Error(code));
    }
}
