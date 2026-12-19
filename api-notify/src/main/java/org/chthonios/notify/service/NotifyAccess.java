package org.chthonios.notify.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.notify.conf.NotifySettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import static org.chthonios.core.conf.Properties.AUDIENCE_NOTIFY;

/**
 * Decides whether a checked caller may send a notification or administer notification types. The realm always comes
 * from the caller: a request never names one, so every send and every type change stays inside the caller's realm.
 * Only tokens for the notify audience alone (by default the user gateway's), from a realm listed in the settings,
 * count.
 */
@Service
public final class NotifyAccess {
    private final NotifySettings settings;
    private final String audience;

    /** An operation and the scope it needs. */
    public enum Operation {
        SEND("user:notify"), ADMIN("user:notify:admin");

        private final String scope;

        Operation(String scope) { this.scope = scope; }

        /** Returns the scope that the operation needs. */
        public String scope() { return scope; }
    }

    /** Creates the rules from the service's settings and audience. */
    public NotifyAccess(NotifySettings settings, @Value(AUDIENCE_NOTIFY) String audience) {
        if (settings == null) throw new IllegalArgumentException("Missing notify settings");
        if (audience == null || audience.isBlank()) throw new IllegalArgumentException("Missing notify audience");
        this.settings = settings;
        this.audience = audience;
    }

    /**
     * @param caller the checked token's identity
     * @param op     the operation
     * @return the caller's realm, the only realm the operation may touch
     */
    public String require(AuthenticationDetails caller, Operation op)
            throws InvalidCredentialException, UnauthorisedAccessException {
        long now = System.currentTimeMillis();
        if (caller == null || caller.subject() == null || caller.subject().isBlank() || caller.expires() <= now
                || caller.evidenceExp() != null && caller.evidenceExp() <= now / 1000)
            throw new InvalidCredentialException();
        String realm = caller.realm();
        if (realm == null || !settings.realms().containsKey(realm) || caller.audience() == null
                || !caller.audience().contains(audience) || caller.audience().stream().anyMatch(a -> !audience.equals(a)))
            throw new UnauthorisedAccessException();
        if (op == null) throw new IllegalArgumentException();
        if (!caller.has(op.scope())) throw new UnauthorisedAccessException();
        return realm;
    }
}
