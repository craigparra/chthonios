package org.chthonios.iam.realm.pat;

import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.user.ProviderAdmission.Binding;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The {@code tokens} table and the tables of audiences, scopes and groups beside it. A token is found by its digest and
 * is never stored itself. Every database failure is a {@link SourceUnavailableException}.
 *
 * @since 1.0.0
 */
final class PatStore {

    private static final String COLUMNS =
            "select id, subject, name, expires, scopes_from_audience, groups_limited, "
                    + "provider, identity_id, evidence_id, evidence_exp from tokens ";
    private static final RowMapper<Row> ROW = (rs, number) -> new Row(rs.getString("id"), rs.getString("subject"),
            rs.getString("name"), rs.getLong("expires"), rs.getBoolean("scopes_from_audience"),
            rs.getBoolean("groups_limited"), rs.getString("evidence_id") == null ? null :
                    new Binding(rs.getString("identity_id"), new MembershipEvidence(rs.getString("provider"),
                            rs.getString("evidence_id"), Instant.ofEpochSecond(rs.getLong("evidence_exp")))));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    /**
     * @param jdbc the IAM database
     */
    PatStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(
                new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }

    /**
     * @param realm   the realm's name
     * @param digests the digests of a token
     * @param now     the time in epoch milliseconds
     * @return the PAT, or empty when the realm has none with its kind's digest that is neither revoked nor expired
     */
    Optional<StoredPat> findActive(String realm, Digests digests, long now) {
        return available(realm, () -> {
            // Setting the parameters here keeps the digest out of JdbcTemplate's trace log.
            List<Row> rows = jdbc.query(COLUMNS + "where ((digest = ? and scopes_from_audience = false) "
                    + "or (digest = ? and scopes_from_audience = true)) "
                    + "and realm = ? and revoked = false and expires >= ?", ps -> {
                        ps.setString(1, digests.current());
                        ps.setString(2, digests.beforeRealms());
                        ps.setString(3, realm);
                        ps.setLong(4, now);
                    }, ROW);
            return rows.stream().findFirst().map(row -> complete(List.of(row), "id = ?", row.id()).getFirst());
        });
    }

    /**
     * @param realm the realm's name
     * @param name  the owner's name
     * @param owner whether a subject names that owner, who may have been written with other capitals
     * @return the owner's PATs that are not revoked, by name
     */
    List<StoredPat> ownedBy(String realm, String name, Predicate<String> owner) {
        return available(realm, () -> {
            List<String> subjects = jdbc.queryForList("select distinct subject from tokens where realm = ? "
                    + "and revoked = false and lower(subject) like ? escape '!'", String.class, realm, spellings(name))
                    .stream().filter(owner).toList();
            if (subjects.isEmpty()) {
                return List.of();
            }
            String owned = "realm = ? and revoked = false and subject in ("
                    + String.join(", ", Collections.nCopies(subjects.size(), "?")) + ")";
            Object[] parameters = Stream.concat(Stream.of(realm), subjects.stream()).toArray();
            return complete(jdbc.query(COLUMNS + "where " + owned + " order by name, id", ROW, parameters),
                    "id in (select id from tokens where " + owned + ")", parameters);
        });
    }

    /**
     * A pattern that a name matches in any capitals, along with some other names. The database may lower letters outside
     * ASCII differently from Java, or not at all, so anything may stand for one. The same goes for {@code i} and
     * {@code k}, because Java lowers a letter outside ASCII to each of them.
     */
    private static String spellings(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\x00-\\x7F]|[ik]", "%").replaceAll("[!_]", "!$0")
                .replaceAll("%+", "%");
    }

    /**
     * Stores a new PAT with everything that belongs to it, or nothing.
     *
     * @param realm  the realm's name
     * @param pat    the PAT
     * @param digest the digest of its token
     */
    void insert(String realm, StoredPat pat, String digest) {
        PreparedStatementSetter values = ps -> {
            ps.setString(1, pat.id());
            ps.setString(2, pat.subject());
            ps.setString(3, pat.name());
            ps.setString(4, digest);
            ps.setLong(5, pat.expires());
            ps.setString(6, realm);
            ps.setBoolean(7, pat.scopesFromAudience());
            ps.setBoolean(8, pat.groups() != null);
            Binding binding = pat.binding();
            MembershipEvidence evidence = binding == null ? null : binding.evidence();
            ps.setString(9, evidence == null ? null : evidence.source());
            ps.setString(10, binding == null ? null : binding.identityId());
            ps.setString(11, evidence == null ? null : evidence.version());
            ps.setObject(12, evidence == null ? null : evidence.validUntil().getEpochSecond());
        };
        available(realm, () -> transaction.execute(status -> {
            jdbc.update("insert into tokens (id, subject, name, digest, expires, revoked, realm, scopes_from_audience, "
                    + "groups_limited, provider, identity_id, evidence_id, evidence_exp) "
                    + "values (?, ?, ?, ?, ?, false, ?, ?, ?, ?, ?, ?, ?)", values);
            insertEach("insert into token_audience (id, url) values (?, ?)", pat.id(), pat.audience());
            insertEach("insert into token_scopes (id, scope) values (?, ?)", pat.id(), pat.scope());
            insertEach("insert into token_roles (id, role) values (?, ?)", pat.id(),
                    pat.groups() == null ? List.of() : pat.groups());
            return true;
        }));
    }

    private void insertEach(String sql, String id, List<String> values) {
        jdbc.batchUpdate(sql, values.stream().map(value -> new Object[]{id, value}).toList());
    }

    /**
     * @param realm the realm's name
     * @param id    the PAT's ID
     * @param owner whether a subject names the one who may revoke it
     * @return false when the realm has no such PAT of that owner, or it is already revoked
     */
    boolean revoke(String realm, String id, Predicate<String> owner) {
        return available(realm, () -> {
            List<String> subjects = jdbc.queryForList(
                    "select subject from tokens where id = ? and realm = ? and revoked = false", String.class, id,
                    realm);
            return subjects.stream().anyMatch(owner)
                    && jdbc.update("update tokens set revoked = true where id = ? and realm = ? and revoked = false",
                    id, realm) > 0;
        });
    }

    /**
     * Revokes every PAT of an owner. It joins the caller's transaction when there is one.
     *
     * @param realm the realm's name
     * @param owner whether a subject names the owner
     */
    void revokeAll(String realm, Predicate<String> owner) {
        // The database may lower letters outside ASCII differently, or not at all, so the names are compared here.
        available(realm, () -> jdbc.queryForList("select distinct subject from tokens where realm = ? "
                        + "and revoked = false", String.class, realm).stream().filter(owner)
                .mapToInt(subject -> jdbc.update("update tokens set revoked = true where realm = ? and subject = ? "
                        + "and revoked = false", realm, subject)).sum());
    }

    // One query for all three tables, because each check of a token runs it.
    private List<StoredPat> complete(List<Row> rows, String which, Object... parameters) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, List<String>>> parts = new TreeMap<>();
        List<Object> all = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            all.addAll(List.of(parameters));
        }
        jdbc.query("select id, 'audience' as kind, url as name from token_audience where " + which
                + " union all select id, 'scope', scope from token_scopes where " + which
                + " union all select id, 'group', role from token_roles where " + which, rs -> {
            parts.computeIfAbsent(rs.getString(1), id -> new TreeMap<>())
                    .computeIfAbsent(rs.getString(2), kind -> new ArrayList<>()).add(rs.getString(3));
        }, all.toArray());
        return rows.stream().map(row -> row.with(parts.getOrDefault(row.id(), Map.of())))
                .collect(Collectors.toList());
    }

    private <T> T available(String realm, Supplier<T> work) {
        try {
            return work.get();
        } catch (DataAccessException | TransactionException e) {
            throw new SourceUnavailableException("The database could not be used for the personal access tokens of "
                    + "realm '" + realm + "'", e);
        }
    }

    /**
     * The digests a token may be stored under.
     *
     * @param current      that of a token issued by a realm
     * @param beforeRealms that of a token that predates realms, whose scopes come from its audiences
     */
    record Digests(String current, String beforeRealms) {

        /** Leaves the digests out, so logging this cannot leak them. */
        @Override
        public String toString() {
            return "Digests[]";
        }
    }

    /**
     * A PAT as it is stored, without its digest.
     *
     * @param id                 the ID
     * @param subject            the owner; an old PAT has the name as it was typed
     * @param name               what the owner calls it
     * @param expires            when it stops working, in epoch milliseconds
     * @param scopesFromAudience whether it predates scopes, and so gets the shipped ones for its audiences
     * @param audience           its audiences, in order
     * @param scope              its stored scopes, in order
     * @param groups             the only groups it may show and use, in order, or null for no limit; for an old PAT,
     *                           only those it may show
     * @param binding            original sign-in authority, null only for local owners
     */
    record StoredPat(String id, String subject, String name, long expires, boolean scopesFromAudience,
                     List<String> audience, List<String> scope, List<String> groups, Binding binding) {
    }

    private record Row(String id, String subject, String name, long expires, boolean scopesFromAudience,
                       boolean groupsLimited, Binding binding) {

        private StoredPat with(Map<String, List<String>> parts) {
            return new StoredPat(id, subject, name, expires, scopesFromAudience, sorted(parts.get("audience")),
                    sorted(parts.get("scope")), groupsLimited ? sorted(parts.get("group")) : null, binding);
        }

        private static List<String> sorted(List<String> values) {
            return values == null ? List.of() : values.stream().sorted().toList();
        }
    }
}
