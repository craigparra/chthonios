package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.admin.AdminReplies.AdminUser;
import org.chthonios.iam.realm.admin.AdminReplies.Saved;
import org.chthonios.iam.realm.admin.AdminRequests.UserRequest;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Administers the users a realm keeps in the database.
 *
 * @since 1.0.0
 */
@Service
class UserAdmin {

    private static final String SELECT =
            "select username, service_account, display_name, email from realm_users where realm = ?";
    private static final String ONE = " where realm = ? and username_key = ?";
    private static final RowMapper<AdminUser> ROW = (rs, number) -> new AdminUser(rs.getString("username"),
            rs.getBoolean("service_account"), rs.getString("display_name"), rs.getString("email"));

    private final JdbcTemplate jdbc;
    private final AdminChanges changes;
    private final GrantAdmin grants;
    private final PatService pats;

    /**
     * @param jdbc    the IAM database
     * @param changes what makes each change
     * @param grants  the keeper of grants, which go with their user
     * @param pats    the keeper of personal access tokens, which go with their user
     */
    UserAdmin(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, AdminChanges changes, GrantAdmin grants,
              PatService pats) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.grants = grants;
        this.pats = pats;
    }

    /** Lists a realm's users by name, ignoring case. */
    List<AdminUser> list(Realm realm) {
        return changes.read(realm, () -> jdbc.query(SELECT, ROW, realm.name())).stream()
                .sorted(Comparator.comparing(user -> AdminRules.key(user.username()))).toList();
    }

    /** Returns one user, or fails when it is not found. */
    AdminUser get(Realm realm, String username) {
        AdminRules.requireName(username);
        return changes.read(realm, () -> find(realm, username))
                .orElseThrow(() -> OAuthErrors.refused(OAuthErrors.NOT_FOUND));
    }

    /** Creates or replaces a user. A user who is replaced keeps the spelling of their name. */
    Saved<AdminUser> put(Caller admin, String username, UserRequest request) {
        AdminRules.requireName(username);
        AdminRules.requirePasswordOrNull(request.password());
        AdminRules.requireTextOrNull(request.displayName());
        AdminRules.requireTextOrNull(request.email());
        Realm realm = admin.realm();
        boolean service = Boolean.TRUE.equals(request.serviceAccount());
        // Hashing is slow on purpose, so it is done before a connection is taken.
        String hash = request.password() == null ? null : PasswordHashes.hash(request.password());
        return changes.change(admin, "admin.users.put", username, () -> {
            boolean created = jdbc.update("update realm_users set service_account = ?, display_name = ?, email = ?"
                    + ONE, service, request.displayName(), request.email(), realm.name(),
                    AdminRules.key(username)) == 0;
            if (created) {
                jdbc.update("insert into realm_users (realm, username_key, username, service_account, display_name, "
                                + "email) values (?, ?, ?, ?, ?, ?)", realm.name(), AdminRules.key(username), username,
                        service, request.displayName(), request.email());
            }
            if (hash != null) {
                // Setting the parameters here keeps the hash out of JdbcTemplate's trace log.
                jdbc.update("update realm_users set password_hash = ?" + ONE, ps -> {
                    ps.setString(1, hash);
                    ps.setString(2, realm.name());
                    ps.setString(3, AdminRules.key(username));
                });
            }
            return new Saved<>(created, find(realm, username).orElseThrow());
        });
    }

    /** Deletes a user with everything that a later user of the same name would inherit. */
    void delete(Caller admin, String username) {
        AdminRules.requireName(username);
        Realm realm = admin.realm();
        String key = AdminRules.key(username);
        changes.change(admin, "admin.users.delete", username, () -> {
            if (jdbc.update("delete from realm_users" + ONE, realm.name(), key) == 0) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            jdbc.update("delete from realm_group_members" + ONE, realm.name(), key);
            grants.deleteAll(realm, GrantAdmin.USER, key);
            pats.revokeAll(realm, username);
            return true;
        });
    }

    private Optional<AdminUser> find(Realm realm, String username) {
        return jdbc.query(SELECT + " and username_key = ?", ROW, realm.name(), AdminRules.key(username)).stream()
                .findFirst();
    }
}
