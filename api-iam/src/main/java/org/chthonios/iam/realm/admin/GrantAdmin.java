package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.admin.AdminReplies.AdminGrant;
import org.chthonios.iam.realm.admin.AdminRequests.GrantRequest;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Administers the grants a realm keeps in the database. They may be for users and groups of any source.
 *
 * @since 1.0.0
 */
@Service
class GrantAdmin {

    /** The kind of a grant for a user, whose name is stored in lower case. */
    static final String USER = "user";
    /** The kind of a grant for a group. */
    static final String GROUP = "group";

    private static final String SELECT = "select g.id, g.kind, g.name, g.audience, s.scope from realm_grants g "
            + "left join realm_grant_scopes s on s.grant_id = g.id where g.realm = ?";
    // Every number this allows fits the column.
    private static final Pattern ID = Pattern.compile("[0-9]{1,18}");

    private final JdbcTemplate jdbc;
    private final AdminChanges changes;
    private final TargetPolicy targets;

    /**
     * @param jdbc    the IAM database
     * @param changes what makes each change
     * @param targets the audience policy
     */
    GrantAdmin(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, AdminChanges changes, TargetPolicy targets) {
        this.targets = targets;
        this.jdbc = jdbc;
        this.changes = changes;
    }

    /** Lists a realm's grants. */
    List<AdminGrant> list(Realm realm) {
        return changes.read(realm, () -> query(SELECT, realm.name()));
    }

    /** Grants scopes for an audience to one user or one group. The change is audited. */
    AdminGrant create(Caller admin, GrantRequest request) {
        boolean forUser = request.user() != null;
        if (forUser == (request.group() != null)) {
            throw AdminRules.invalid();
        }
        if (forUser) {
            AdminRules.requireName(request.user());
        } else {
            AdminRules.requireGrantedGroup(request.group());
        }
        AdminRules.requireAudience(request.audience());
        AdminRules.requireScopes(request.scopes());
        if (!targets.validGrant(request.audience(), request.scopes())) {
            throw AdminRules.invalid();
        }
        String realm = admin.realm().name();
        String kind = forUser ? USER : GROUP;
        String name = forUser ? AdminRules.key(request.user()) : request.group();
        List<String> scopes = request.scopes().stream().sorted().toList();
        return changes.change(admin, "admin.grants.create", GrantAdmin::describe, () -> {
            if (!jdbc.queryForList("select id from realm_grants where realm = ? and kind = ? and name = ? "
                    + "and audience = ?", Long.class, realm, kind, name, request.audience()).isEmpty()) {
                throw OAuthErrors.refused(OAuthErrors.ALREADY_EXISTS);
            }
            KeyHolder key = new GeneratedKeyHolder();
            jdbc.update(connection -> {
                PreparedStatement insert = connection.prepareStatement(
                        "insert into realm_grants (realm, kind, name, audience) values (?, ?, ?, ?)",
                        new String[]{"id"});
                insert.setString(1, realm);
                insert.setString(2, kind);
                insert.setString(3, name);
                insert.setString(4, request.audience());
                return insert;
            }, key);
            long id = Objects.requireNonNull(key.getKey()).longValue();
            jdbc.batchUpdate("insert into realm_grant_scopes (grant_id, scope) values (?, ?)",
                    scopes.stream().map(scope -> new Object[]{id, scope}).toList());
            return grant(id, kind, name, request.audience(), scopes);
        });
    }

    /** Deletes a grant. The change is audited. */
    void delete(Caller admin, String id) {
        if (!ID.matcher(id).matches()) {
            throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
        }
        long number = Long.parseLong(id);
        String realm = admin.realm().name();
        changes.change(admin, "admin.grants.delete", GrantAdmin::describe, () -> {
            AdminGrant grant = query(SELECT + " and g.id = ?", realm, number).stream().findFirst()
                    .orElseThrow(() -> OAuthErrors.refused(OAuthErrors.NOT_FOUND));
            if (!deleteRows(List.of(number))) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            return grant;
        });
    }

    /**
     * Deletes every grant for one user or group, as part of the caller's transaction.
     *
     * @param realm the realm
     * @param kind  {@link #USER} or {@link #GROUP}
     * @param name  the name as it is stored
     */
    void deleteAll(Realm realm, String kind, String name) {
        deleteRows(jdbc.queryForList("select id from realm_grants where realm = ? and kind = ? and name = ?",
                Long.class, realm.name(), kind, name));
    }

    // Whoever deletes the grant itself first also deletes its scopes, so the grant goes first.
    private boolean deleteRows(List<Long> ids) {
        boolean deleted = false;
        for (long id : ids) {
            deleted |= jdbc.update("delete from realm_grants where id = ?", id) > 0;
            jdbc.update("delete from realm_grant_scopes where grant_id = ?", id);
        }
        return deleted;
    }

    private List<AdminGrant> query(String sql, Object... parameters) {
        Map<Long, AdminGrant> byId = new TreeMap<>();
        jdbc.query(sql, rs -> {
            long id = rs.getLong("id");
            AdminGrant grant = byId.get(id);
            if (grant == null) {
                grant = grant(id, rs.getString("kind"), rs.getString("name"), rs.getString("audience"),
                        new ArrayList<>());
                byId.put(id, grant);
            }
            String scope = rs.getString("scope");
            if (scope != null) {
                grant.scopes().add(scope);
            }
        }, parameters);
        byId.values().forEach(grant -> grant.scopes().sort(null));
        return List.copyOf(byId.values());
    }

    private static AdminGrant grant(long id, String kind, String name, String audience, List<String> scopes) {
        return kind.equals(USER) ? new AdminGrant(id, name, null, audience, scopes)
                : new AdminGrant(id, null, name, audience, scopes);
    }

    private static String describe(AdminGrant grant) {
        return (grant.user() != null ? "user " + grant.user() : "group " + grant.group()) + ", " + grant.audience();
    }
}
