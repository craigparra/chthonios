package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.ClientSettings;
import org.chthonios.iam.realm.RealmProperties.GrantSettings;
import org.chthonios.iam.realm.RealmProperties.GroupSettings;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.RealmProperties.UserSettings;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.access.RealmStore;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The users, groups, grants and clients written in a realm's configuration. As a store it applies to users of every
 * source; as a source it knows only the users listed under {@code users}. Usernames ignore case and keep the
 * spelling they were configured with. Everything is checked on construction, so a mistake stops IAM from starting
 * and the message names the property and the user or client, never a password or secret.
 *
 * @since 1.0.0
 */
public final class FileSource implements UserSource, RealmStore {

    /** The name realms list this source under. */
    public static final String NAME = "file";

    private static final Pattern ENCODED = Pattern.compile("^\\{([^{}]+)}.+$");
    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    // Spring answers false for an id it has no encoder for, which would pass as a wrong password. This copy
    // throws instead, so an unusable hash is found when IAM starts.
    private static final PasswordEncoder PROBE = unmappedIdThrows();

    private final Map<String, Entry> users = new LinkedHashMap<>();
    private final Map<String, Set<String>> groupsByMember = new HashMap<>();
    private final List<Grant> grants = new ArrayList<>();
    private final Map<String, RealmClient> clients = new LinkedHashMap<>();

    /**
     * @param property the realm's property path, such as {@code chthonios.service.iam.realms.default}, for messages
     * @param settings the realm's settings
     * @throws IllegalStateException when anything in them is wrong
     */
    public FileSource(String property, RealmSettings settings) {
        addUsers(property, settings.users());
        addGroups(property, settings.groups());
        addGrants(property, settings.grants());
        addClients(property, settings.clients());
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Optional<RealmUser> find(String username) {
        return Optional.ofNullable(users.get(key(username))).map(Entry::user);
    }

    @Override
    public boolean passwordMatches(RealmUser user, String password) {
        Entry entry = users.get(key(user.username()));
        return entry != null && ENCODER.matches(password, entry.hash());
    }

    /** File users hold no groups of their own: the groups that list them are in the store. */
    @Override
    public Set<String> groups(RealmUser user) {
        return Set.of();
    }

    @Override
    public Set<String> groupsListing(String username) {
        return groupsByMember.getOrDefault(key(username), Set.of());
    }

    @Override
    public List<Grant> grants(String username, Set<String> groups) {
        String key = key(username);
        return grants.stream()
                .filter(g -> g.user() != null ? g.user().toLowerCase(Locale.ROOT).equals(key)
                        : groups != null && groups.contains(g.group()))
                .toList();
    }

    @Override
    public Optional<RealmClient> client(String clientId) {
        return Optional.ofNullable(clients.get(clientId));
    }

    private void addUsers(String property, List<UserSettings> settings) {
        for (int i = 0; i < settings.size(); i++) {
            UserSettings user = settings.get(i);
            String path = property + ".users[" + i + "]";
            requireName(path + ".username", user.username(), "user");
            requireEncoded(path + ".password", "user '" + user.username() + "'", user.password());
            Entry previous = users.putIfAbsent(key(user.username()), new Entry(new RealmUser(user.username(), NAME,
                    user.serviceAccount(), user.displayName(), user.email()), user.password()));
            if (previous != null) {
                throw new IllegalStateException(path + ".username: user '" + user.username()
                        + "' is already listed as '" + previous.user().username() + "'; usernames ignore case");
            }
        }
    }

    private void addGroups(String property, List<GroupSettings> settings) {
        for (int i = 0; i < settings.size(); i++) {
            GroupSettings group = settings.get(i);
            if (group.name() == null || group.name().isBlank()) {
                throw new IllegalStateException(property + ".groups[" + i + "].name: a group needs a name");
            }
            for (String member : group.members()) {
                groupsByMember.computeIfAbsent(key(member), k -> new HashSet<>()).add(group.name());
            }
        }
    }

    private void addGrants(String property, List<GrantSettings> settings) {
        for (int i = 0; i < settings.size(); i++) {
            GrantSettings grant = settings.get(i);
            String path = property + ".grants[" + i + "]";
            if ((grant.user() == null || grant.user().isBlank()) == (grant.group() == null || grant.group().isBlank())) {
                throw new IllegalStateException(path + ": a grant is for exactly one of user and group");
            }
            if (grant.audience() == null || grant.audience().isBlank()) {
                throw new IllegalStateException(path + ".audience: a grant needs an audience");
            }
            grants.add(new Grant(grant.user(), grant.group(), grant.audience(), grant.scopes()));
        }
    }

    private void addClients(String property, List<ClientSettings> settings) {
        for (int i = 0; i < settings.size(); i++) {
            ClientSettings client = settings.get(i);
            String path = property + ".clients[" + i + "]";
            requireName(path + ".id", client.id(), "client");
            requireEncoded(path + ".secret", "client '" + client.id() + "'", client.secret());
            RealmClient added = new RealmClient(client.id(), client.secret(), client.audiences(), client.scopes(),
                    client.actsForUsers());
            if (clients.putIfAbsent(client.id(), added) != null) {
                throw new IllegalStateException(path + ".id: client '" + client.id() + "' is already listed");
            }
        }
    }

    private static void requireName(String path, String name, String kind) {
        if (name == null || name.isBlank()) {
            throw new IllegalStateException(path + ": a " + kind + " needs a name");
        }
        if (name.contains(":")) {
            throw new IllegalStateException(path + ": " + kind + " '" + name + "' must not contain ':'");
        }
    }

    private static void requireEncoded(String path, String owner, String stored) {
        Matcher matcher = stored == null ? null : ENCODED.matcher(stored);
        if (matcher == null || !matcher.matches()) {
            throw new IllegalStateException(path + ": the value for " + owner
                    + " must be encoded as {id}hash, such as {bcrypt}...; plain text is refused");
        }
        if (matcher.group(1).equals("noop")) {
            throw new IllegalStateException(path + ": the value for " + owner + " must not use {noop}");
        }
        try {
            PROBE.matches("probe", stored);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(path + ": the value for " + owner + " uses an unknown encoding {"
                    + matcher.group(1) + "}", e);
        }
    }

    private static PasswordEncoder unmappedIdThrows() {
        DelegatingPasswordEncoder probe = (DelegatingPasswordEncoder) PasswordEncoderFactories.createDelegatingPasswordEncoder();
        probe.setDefaultPasswordEncoderForMatches(new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                throw new IllegalArgumentException("Nothing is encoded here");
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                throw new IllegalArgumentException("No encoder for this id");
            }
        });
        return probe;
    }

    private static String key(String username) {
        return username == null ? "" : username.toLowerCase(Locale.ROOT);
    }

    private record Entry(RealmUser user, String hash) {
    }
}
