package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.access.RealmStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The users, groups, grants and clients one realm keeps in the database. As a store it applies to users of every
 * source; as a source it knows the users in {@code realm_users}. Usernames ignore case and keep the spelling they were
 * saved with. Every database failure, including a connection that cannot be had, is a
 * {@link SourceUnavailableException}, so it is never mistaken for an unknown user or a wrong password.
 *
 * @since 1.0.0
 */
public final class DbSource implements UserSource, RealmStore {

    /** The name realms list this source under. */
    public static final String NAME = "db";

    private static final Logger LOG = LoggerFactory.getLogger(DbSource.class);
    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private final JdbcTemplate jdbc;
    private final String realm;

    /**
     * @param jdbc  the IAM database
     * @param realm the realm whose rows this source reads
     */
    public DbSource(JdbcTemplate jdbc, String realm) {
        this.jdbc = jdbc;
        this.realm = realm;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Optional<RealmUser> find(String username) {
        if (username == null) {
            return Optional.empty();
        }
        List<RealmUser> found = read(() -> jdbc.query(
                "select username, service_account, display_name, email from realm_users "
                        + "where realm = ? and username_key = ?",
                (rs, row) -> new RealmUser(rs.getString("username"), NAME, rs.getBoolean("service_account"),
                        rs.getString("display_name"), rs.getString("email")),
                realm, key(username)));
        return found.stream().findFirst();
    }

    @Override
    public boolean passwordMatches(RealmUser user, String password) {
        List<String> hashes = read(() -> jdbc.query(
                "select password_hash from realm_users where realm = ? and username_key = ?",
                (rs, row) -> rs.getString(1), realm, key(user.username())));
        String hash = hashes.isEmpty() ? null : hashes.getFirst();
        if (hash == null) {
            return false;
        }
        // Spring would compare {noop} and {ldap} values as plain text, so only real hashes may reach it.
        if (!PasswordHashes.isHash(hash)) {
            LOG.warn("The password stored for user '{}' in realm '{}' is not a valid hash, so it cannot match",
                    user.username(), realm);
            return false;
        }
        try {
            return ENCODER.matches(password, hash);
        } catch (IllegalArgumentException e) {
            LOG.warn("The password stored for user '{}' in realm '{}' cannot be checked: {}", user.username(), realm,
                    e.getClass().getSimpleName());
            return false;
        }
    }

    /** Database users hold no groups of their own: the groups that list them are in the store. */
    @Override
    public Set<String> groups(RealmUser user) {
        return Set.of();
    }

    @Override
    public Set<String> groupsListing(String username) {
        return new HashSet<>(read(() -> jdbc.queryForList(
                "select group_name from realm_group_members where realm = ? and username_key = ?",
                String.class, realm, key(username))));
    }

    /**
     * The realm's group grants are read with the user's own, and the user's groups are matched here. A list of
     * thousands of groups would otherwise need a parameter for each, which PostgreSQL stops at 65535 and plans slowly.
     */
    @Override
    public List<Grant> grants(String username, Set<String> groups) {
        String key = key(username);
        boolean anyGroups = groups != null && !groups.isEmpty();
        if (key.isEmpty() && !anyGroups) {
            return List.of();
        }
        String sql = "select g.id, g.kind, g.name, g.audience, s.scope from realm_grants g "
                + "left join realm_grant_scopes s on s.grant_id = g.id where g.realm = ? and ("
                + "(g.kind = 'user' and g.name = ?)" + (anyGroups ? " or g.kind = 'group'" : "") + ") order by g.id";
        Map<Long, Pending> byId = new LinkedHashMap<>();
        run(() -> jdbc.query(sql, rs -> {
            long id = rs.getLong("id");
            String kind = rs.getString("kind");
            String name = rs.getString("name");
            if (kind.equals("group") && !groups.contains(name)) {
                return;
            }
            String audience = rs.getString("audience");
            Pending pending = byId.computeIfAbsent(id, i -> new Pending(kind, name, audience));
            String scope = rs.getString("scope");
            if (scope != null) {
                pending.scopes.add(scope);
            }
        }, realm, key));
        List<Grant> grants = new ArrayList<>();
        byId.values().forEach(p -> grants.add(p.kind.equals("user")
                ? new Grant(p.name, null, p.audience, p.scopes) : new Grant(null, p.name, p.audience, p.scopes)));
        return grants;
    }

    @Override
    public Optional<RealmClient> client(String clientId) {
        if (clientId == null) {
            return Optional.empty();
        }
        return read(() -> {
            List<Registration> rows = jdbc.query(
                    "select secret_hash, acts_for_users from realm_clients where realm = ? and client_id = ?",
                    (rs, row) -> new Registration(rs.getString(1), rs.getBoolean(2)), realm, clientId);
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            Set<String> audiences = new HashSet<>();
            Set<String> scopes = new HashSet<>();
            jdbc.query("select kind, name from realm_client_access where realm = ? and client_id = ?", rs -> {
                (rs.getString(1).equals("audience") ? audiences : scopes).add(rs.getString(2));
            }, realm, clientId);
            Registration row = rows.getFirst();
            return Optional.of(new RealmClient(clientId, row.secretHash(), audiences, scopes, row.actsForUsers()));
        });
    }

    @Override
    public String toString() {
        return "DbSource[realm=" + realm + "]";
    }

    private <T> T read(Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            throw new SourceUnavailableException("The database could not be read for realm '" + realm + "'", e);
        }
    }

    private void run(Runnable query) {
        read(() -> {
            query.run();
            return null;
        });
    }

    private static String key(String username) {
        return username == null ? "" : username.toLowerCase(Locale.ROOT);
    }

    private record Registration(String secretHash, boolean actsForUsers) {
    }

    private static final class Pending {
        private final String kind;
        private final String name;
        private final String audience;
        private final Set<String> scopes = new HashSet<>();

        private Pending(String kind, String name, String audience) {
            this.kind = kind;
            this.name = name;
            this.audience = audience;
        }
    }
}
