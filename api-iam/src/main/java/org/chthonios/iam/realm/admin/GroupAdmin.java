package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.admin.AdminReplies.AdminGroup;
import org.chthonios.iam.realm.admin.AdminReplies.Saved;
import org.chthonios.iam.realm.admin.AdminRequests.GroupRequest;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Administers the groups a realm keeps in the database. Their members may come from any source.
 *
 * @since 1.0.0
 */
@Service
class GroupAdmin {

    private static final String SELECT = "select g.name, m.username_key from realm_groups g left join "
            + "realm_group_members m on m.realm = g.realm and m.group_name = g.name where g.realm = ?";

    private final JdbcTemplate jdbc;
    private final AdminChanges changes;
    private final GrantAdmin grants;

    /**
     * @param jdbc    the IAM database
     * @param changes what makes each change
     * @param grants  the keeper of grants, which go with their group
     */
    GroupAdmin(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, AdminChanges changes, GrantAdmin grants) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.grants = grants;
    }

    /** Lists a realm's groups. */
    List<AdminGroup> list(Realm realm) {
        return changes.read(realm, () -> query(SELECT, realm.name()));
    }

    /** Returns one group, or fails when it is not found. */
    AdminGroup get(Realm realm, String name) {
        AdminRules.requireName(name);
        return changes.read(realm, () -> query(SELECT + " and g.name = ?", realm.name(), name)).stream().findFirst()
                .orElseThrow(() -> OAuthErrors.refused(OAuthErrors.NOT_FOUND));
    }

    /** Creates a group or replaces all its members. */
    Saved<AdminGroup> put(Caller admin, String name, GroupRequest request) {
        AdminRules.requireName(name);
        AdminRules.requireMembers(request.members());
        String realm = admin.realm().name();
        List<String> members = request.members().stream().map(AdminRules::key).sorted().toList();
        return changes.change(admin, "admin.groups.put", name, () -> {
            // Locking the group keeps the members of two requests from being mixed.
            boolean created = jdbc.queryForList("select name from realm_groups where realm = ? and name = ? for update",
                    String.class, realm, name).isEmpty();
            if (created) {
                jdbc.update("insert into realm_groups (realm, name) values (?, ?)", realm, name);
            }
            deleteMembers(realm, name);
            jdbc.batchUpdate("insert into realm_group_members (realm, group_name, username_key) values (?, ?, ?)",
                    members.stream().map(member -> new Object[]{realm, name, member}).toList());
            return new Saved<>(created, new AdminGroup(name, members));
        });
    }

    /** Deletes a group with everything that a later group of the same name would inherit. */
    void delete(Caller admin, String name) {
        AdminRules.requireName(name);
        Realm realm = admin.realm();
        changes.change(admin, "admin.groups.delete", name, () -> {
            if (jdbc.update("delete from realm_groups where realm = ? and name = ?", realm.name(), name) == 0) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            deleteMembers(realm.name(), name);
            grants.deleteAll(realm, GrantAdmin.GROUP, name);
            return true;
        });
    }

    private void deleteMembers(String realm, String name) {
        jdbc.update("delete from realm_group_members where realm = ? and group_name = ?", realm, name);
    }

    private List<AdminGroup> query(String sql, Object... parameters) {
        Map<String, List<String>> byName = new TreeMap<>();
        jdbc.query(sql, rs -> {
            List<String> members = byName.computeIfAbsent(rs.getString(1), name -> new ArrayList<>());
            String member = rs.getString(2);
            if (member != null) {
                members.add(member);
            }
        }, parameters);
        return byName.entrySet().stream()
                .map(group -> new AdminGroup(group.getKey(), group.getValue().stream().sorted().toList())).toList();
    }
}
