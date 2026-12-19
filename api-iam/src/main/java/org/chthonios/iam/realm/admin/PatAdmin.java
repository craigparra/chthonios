package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.pat.Pat;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Lists and revokes a user's personal access tokens, even after the user has left the realm.
 *
 * @since 1.0.0
 */
@Service
class PatAdmin {

    private final PatService pats;
    private final AdminChanges changes;

    PatAdmin(PatService pats, AdminChanges changes) {
        this.pats = pats;
        this.changes = changes;
    }

    /** Lists one user's personal access tokens. Requires exactly one user. */
    List<Pat> list(Realm realm, List<String> users) {
        if (users.size() != 1 || users.getFirst().isBlank()) {
            throw AdminRules.invalid();
        }
        return pats.list(realm, users.getFirst());
    }

    /** Revokes a personal access token. The change is audited. */
    void revoke(Caller admin, String id) {
        changes.change(admin, "admin.tokens.revoke", id, () -> {
            if (!pats.revoke(admin.realm(), id)) {
                throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
            }
            return null;
        });
    }
}
