package org.chthonios.iam.realm.user;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
     * The users of the realm's {@code file} and {@code db} sources, in the order of the sources. A user whose name an
     * earlier of these sources already lists, whatever the capitals, is left out, because sign-in never reaches them.
     * So is a name that sign-in would refuse.
     *
     * @return the users
     * @throws SourceUnavailableException when one of these sources could not answer
     */
    public List<RealmUser> listed() {
        Map<String, RealmUser> users = new LinkedHashMap<>();
        for (UserSource source : sources) {
            if (LISTED.contains(source.name())) {
                source.list().stream().filter(user -> unambiguous(user.username()))
                        .forEach(user -> users.putIfAbsent(user.username().toLowerCase(Locale.ROOT), user));
            }
        }
        return List.copyOf(users.values());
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
