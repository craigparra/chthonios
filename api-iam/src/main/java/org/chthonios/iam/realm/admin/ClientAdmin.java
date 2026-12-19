package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.admin.AdminReplies.AdminClient;
import org.chthonios.iam.realm.admin.AdminReplies.AdminClientSecret;
import org.chthonios.iam.realm.admin.AdminReplies.Saved;
import org.chthonios.iam.realm.admin.AdminRequests.ClientRequest;
import org.chthonios.iam.realm.oauth.InteractiveClients;
import org.chthonios.iam.realm.user.FileSource;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Administers the clients a realm keeps in the database. Their secrets are made here and shown once.
 *
 * @since 1.0.0
 */
@Service
class ClientAdmin {

    private static final String SELECT = "select c.client_id, c.acts_for_users, a.kind, a.name from realm_clients c "
            + "left join realm_client_access a on a.realm = c.realm and a.client_id = c.client_id where c.realm = ?";
    private static final String ONE = " where realm = ? and client_id = ?";
    private static final String AUDIENCE = "audience";
    private static final String SCOPE = "scope";
    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final AdminChanges changes;
    private final TargetPolicy targets;
    private final InteractiveClients interactive;

    /**
     * @param jdbc    the IAM database
     * @param changes what makes each change
     * @param targets the audience policy
     * @param interactive the reserved public registrations
     */
    ClientAdmin(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, AdminChanges changes, TargetPolicy targets,
                InteractiveClients interactive) {
        this.interactive = interactive;
        this.targets = targets;
        this.jdbc = jdbc;
        this.changes = changes;
    }

    /** Lists a realm's clients. */
    List<AdminClient> list(Realm realm) {
        return changes.read(realm, () -> query(SELECT, realm.name()));
    }

    /** Returns one client, or fails when it is not found. */
    AdminClient get(Realm realm, String clientId) {
        AdminRules.requireClientId(clientId);
        return changes.read(realm, () -> query(SELECT + " and c.client_id = ?", realm.name(), clientId)).stream()
                .findFirst().orElseThrow(() -> OAuthErrors.refused(OAuthErrors.NOT_FOUND));
    }

    /** Creates a client with a new secret, or replaces all but the secret of one that exists. */
    Saved<AdminClient> put(Caller admin, String clientId, ClientRequest request) {
        AdminRules.requireClientId(clientId);
        AdminRules.requireAudiences(request.audiences());
        AdminRules.requireScopes(request.scopes());
        if (!targets.validClient(request.audiences(), request.scopes())) {
            throw AdminRules.invalid();
        }
        requireNotInFile(admin.realm(), clientId);
        String realm = admin.realm().name();
        boolean acts = Boolean.TRUE.equals(request.actsForUsers());
        List<String> audiences = request.audiences().stream().sorted().toList();
        List<String> scopes = request.scopes().stream().sorted().toList();
        // Hashing is slow on purpose, so it is done before a connection is taken, even if the secret is not needed.
        String secret = newSecret();
        String hash = PasswordHashes.hash(secret);
        return changes.change(admin, "admin.clients.put", clientId, () -> {
            boolean created = jdbc.update("update realm_clients set acts_for_users = ?" + ONE, acts, realm,
                    clientId) == 0;
            if (created) {
                // Setting the parameters here keeps the hash out of JdbcTemplate's trace log.
                jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) "
                        + "values (?, ?, ?, ?)", ps -> {
                    ps.setString(1, realm);
                    ps.setString(2, clientId);
                    ps.setString(3, hash);
                    ps.setBoolean(4, acts);
                });
            }
            deleteAccess(realm, clientId);
            insertAccess(realm, clientId, AUDIENCE, audiences);
            insertAccess(realm, clientId, SCOPE, scopes);
            return new Saved<>(created, new AdminClient(clientId, audiences, scopes, acts, created ? secret : null));
        });
    }

    /** Replaces a client's secret. The old one stops working at once. */
    AdminClientSecret replaceSecret(Caller admin, String clientId) {
        AdminRules.requireClientId(clientId);
        requireNotInFile(admin.realm(), clientId);
        String secret = newSecret();
        String hash = PasswordHashes.hash(secret);
        return changes.change(admin, "admin.clients.secret", clientId, () -> {
            int changed = jdbc.update("update realm_clients set secret_hash = ?" + ONE, ps -> {
                ps.setString(1, hash);
                ps.setString(2, admin.realm().name());
                ps.setString(3, clientId);
            });
            if (changed == 0) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            return new AdminClientSecret(clientId, secret);
        });
    }

    /** Deletes a client and its access. The change is audited. */
    void delete(Caller admin, String clientId) {
        AdminRules.requireClientId(clientId);
        String realm = admin.realm().name();
        changes.change(admin, "admin.clients.delete", clientId, () -> {
            if (jdbc.update("delete from realm_clients" + ONE, realm, clientId) == 0) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            deleteAccess(realm, clientId);
            return true;
        });
    }

    // The file's client is the one that signs in, so a change here would look made and do nothing. Deleting what the
    // database still holds is allowed.
    private void requireNotInFile(Realm realm, String clientId) {
        if (interactive.find(realm.name(), clientId).isPresent() || realm.stores().stream()
                .anyMatch(store -> store instanceof FileSource && store.client(clientId).isPresent())) {
            throw OAuthErrors.refused(OAuthErrors.ALREADY_EXISTS, "The realm's settings hold this client and override "
                    + "the database, so it can only be changed there.");
        }
    }

    private void deleteAccess(String realm, String clientId) {
        jdbc.update("delete from realm_client_access" + ONE, realm, clientId);
    }

    private void insertAccess(String realm, String clientId, String kind, List<String> names) {
        jdbc.batchUpdate("insert into realm_client_access (realm, client_id, kind, name) values (?, ?, ?, ?)",
                names.stream().map(name -> new Object[]{realm, clientId, kind, name}).toList());
    }

    private List<AdminClient> query(String sql, Object... parameters) {
        Map<String, AdminClient> byId = new TreeMap<>();
        jdbc.query(sql, rs -> {
            String id = rs.getString("client_id");
            AdminClient client = byId.get(id);
            if (client == null) {
                client = new AdminClient(id, new ArrayList<>(), new ArrayList<>(), rs.getBoolean("acts_for_users"),
                        null);
                byId.put(id, client);
            }
            String kind = rs.getString("kind");
            if (kind != null) {
                (kind.equals(AUDIENCE) ? client.audiences() : client.scopes()).add(rs.getString("name"));
            }
        }, parameters);
        byId.values().forEach(client -> {
            client.audiences().sort(null);
            client.scopes().sort(null);
        });
        return List.copyOf(byId.values());
    }

    private static String newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
