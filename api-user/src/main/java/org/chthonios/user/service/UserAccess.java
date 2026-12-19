package org.chthonios.user.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.user.conf.UserSettings;
import org.springframework.stereotype.Service;

/**
 * Decides whether a checked caller may run a directory or link operation. The realm always comes from the caller: a
 * request never names one, so every query and change stays inside the caller's realm.
 */
@Service
public final class UserAccess {
    private final UserSettings settings;

    /** An operation and the scope it needs. */
    public enum Operation {
        SELF("user:self"), DIRECTORY("user:directory"), PROFILE("user:profile"),
        LINKS_ADMIN("user:links:admin"), RESOLVE("user:resolve");

        private final String scope;

        Operation(String scope) { this.scope = scope; }

        /** Returns the scope that the operation needs. */
        public String scope() { return scope; }
    }

    /** Creates the rules from the service's settings. */
    public UserAccess(UserSettings settings) {
        this.settings = settings;
    }

    /**
     * @param caller  the checked token's identity
     * @param op      the operation
     * @param subject the subject a profile or link change names; ignored otherwise
     * @return the caller's realm, the only realm the operation may read
     */
    public String require(AuthenticationDetails caller, Operation op, String subject)
            throws InvalidCredentialException, UnauthorisedAccessException {
        long now = System.currentTimeMillis();
        if (caller == null || caller.subject() == null || caller.subject().isBlank() || caller.expires() <= now
                || caller.evidenceExp() != null && caller.evidenceExp() <= now / 1000)
            throw new InvalidCredentialException();
        String realm = caller.realm();
        if (!settings.realms().containsKey(realm) || !caller.audience().contains(settings.audience())
                || caller.audience().stream().anyMatch(a -> !settings.audience().equals(a)))
            throw new UnauthorisedAccessException();
        if (op == null) throw new IllegalArgumentException();
        if (!caller.has(op.scope())) throw new UnauthorisedAccessException();
        if (op == Operation.SELF && !isUser(caller.subject())) throw new UnauthorisedAccessException();
        if (op == Operation.RESOLVE && !isClient(caller.subject())) throw new UnauthorisedAccessException();
        if ((op == Operation.PROFILE || op == Operation.LINKS_ADMIN) && (subject == null || subject.isBlank()))
            throw new IllegalArgumentException();
        return realm;
    }

    /** A client credential's subject is {@code client:<id>} with a non-blank id, as IAM and api-inbox issue it. */
    private static boolean isClient(String subject) {
        return subject.startsWith("client:") && subject.length() > "client:".length()
                && subject.equals(subject.strip()) && subject.chars().noneMatch(Character::isISOControl);
    }

    /** Clients and system identities carry a prefix. Only a person has a profile of their own. */
    private static boolean isUser(String subject) {
        return subject.equals(subject.strip()) && !subject.contains(":")
                && subject.chars().noneMatch(Character::isISOControl);
    }
}
