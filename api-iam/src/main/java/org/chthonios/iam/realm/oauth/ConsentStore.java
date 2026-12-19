package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/** Remembers approvals independently of the browser session, including across replicas. */
@Component
final class ConsentStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;

    ConsentStore(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private String owner(ApprovedGrant grant) {
        return BrowserSecrets.digest(JSON.writeValueAsString(List.of(grant.realm(), grant.subject(),
                grant.clientId(), grant.resource())));
    }

    /** Returns whether the user has already approved every scope in a grant. */
    boolean approved(ApprovedGrant grant) {
        return jdbc.query("select scopes from browser_consents where owner_digest = ?",
                (rs, n) -> Set.of(rs.getString(1).split(" ")), owner(grant)).stream()
                .anyMatch(scopes -> scopes.containsAll(grant.scopes()));
    }

    /** Remembers the scopes that a user approved. */
    void remember(ApprovedGrant grant) {
        String key = owner(grant);
        String scopes = String.join(" ", new TreeSet<>(grant.scopes()));
        try {
            jdbc.update("insert into browser_consents(approval_digest, owner_digest, scopes) values (?, ?, ?)",
                    BrowserSecrets.digest(key + scopes), key, scopes);
        } catch (DuplicateKeyException ignored) {
            // Another tab already approved this exact set.
        }
    }
}
