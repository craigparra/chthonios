package org.chthonios.iam.realm.user;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A realm's user sources in order. The first source that knows a user speaks for them: a later source is never
 * asked for that user's password, so a wrong password cannot fall through to a weaker source.
 *
 * @since 1.0.0
 */
public class UserChain {

    private static final Set<String> LISTED = Set.of(FileSource.NAME, DbSource.NAME);

    private final List<UserSource> sources;

    /**
     * @param sources the sources, most trusted first
     */
    public UserChain(List<UserSource> sources) {
        this.sources = List.copyOf(sources);
    }

    /**
     * Finds a user in the first source that knows them.
     *
     * @param username the name, whatever the capitals
     * @return the user, or empty when no source knows them, or the first that does has several users of this name
     * @throws SourceUnavailableException when a source that had to be asked could not answer
     */
    public Optional<RealmUser> find(String username) {
        return lookup(username).map(Found::user);
    }

    /**
     * Tries each candidate password in turn against the first source that knows the user.
     *
     * @param username           the name, whatever the capitals
     * @param candidatePasswords passwords to try in order; blank ones are skipped and never reach a source
     * @return the user when one candidate matches, otherwise empty
     * @throws SourceUnavailableException when the source that knows the user could not answer
     */
    public Optional<RealmUser> authenticate(String username, List<String> candidatePasswords) {
        List<String> candidates = candidatePasswords == null ? List.of()
                : candidatePasswords.stream().filter(p -> p != null && !p.isBlank()).toList();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        Optional<Found> found = lookup(username);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        for (String candidate : candidates) {
            if (found.get().source().passwordMatches(found.get().user(), candidate)) {
                return Optional.of(found.get().user());
            }
        }
        return Optional.empty();
    }

    /**
     * The groups held by the source that knows the user.
     *
     * @param username the name, whatever the capitals
     * @return the group names; empty when the user is unknown or the source holds none
     * @throws SourceUnavailableException when the source that had to be asked could not answer
     */
    public Set<String> sourceGroups(String username) {
        return lookup(username).map(f -> f.source().groups(f.user())).orElse(Set.of());
    }

    /**
     * The users of the realm's {@code file} and {@code db} sources that sign-in reaches, in the order of the sources.
     * A user is left out when sign-in would refuse the name, or when an earlier source of any kind knows the name,
     * whatever the capitals, or holds several users of that name: sign-in then stops at that source. The earlier
     * sources are asked about each listed user, and a listing is never shortened because one of them could not answer.
     *
     * @return the users
     * @throws SourceUnavailableException when a listed source, or an earlier source that had to be asked, could not
     *                                    answer
     */
    public List<RealmUser> listed() {
        List<RealmUser> users = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            UserSource source = sources.get(i);
            if (!LISTED.contains(source.name())) {
                continue;
            }
            List<UserSource> earlier = sources.subList(0, i);
            for (RealmUser user : source.list()) {
                if (unambiguous(user.username()) && reaches(user.username(), earlier)) {
                    users.add(user);
                }
            }
        }
        return List.copyOf(users);
    }

    // Asks the earlier sources as sign-in would, so a source that is down fails the listing.
    private static boolean reaches(String username, List<UserSource> earlier) {
        for (UserSource source : earlier) {
            try {
                if (source.find(username).filter(u -> unambiguous(u.username())).isPresent()) {
                    return false;
                }
            } catch (DuplicateUserException e) {
                return false;
            }
        }
        return true;
    }

    private Optional<Found> lookup(String username) {
        if (!unambiguous(username)) {
            return Optional.empty();
        }
        for (UserSource source : sources) {
            Optional<RealmUser> user;
            try {
                user = source.find(username).filter(u -> unambiguous(u.username()));
            } catch (DuplicateUserException e) {
                return Optional.empty();
            }
            if (user.isPresent()) {
                return Optional.of(new Found(user.get(), source));
            }
        }
        return Optional.empty();
    }

    // A name with ':' could collide with a client's token subject, and sources differ in how they treat
    // whitespace and control characters, so such a name must not reach any of them.
    private static boolean unambiguous(String username) {
        return username != null && !username.isEmpty() && username.equals(username.strip())
                && !ExternalIdentities.reserved(username)
                && username.indexOf(':') < 0 && username.chars().noneMatch(Character::isISOControl);
    }

    private record Found(RealmUser user, UserSource source) {
    }
}
