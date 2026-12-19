package org.chthonios.inbox.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.inbox.conf.InboxSettings;
import org.chthonios.inbox.service.InboxService.Action;
import org.chthonios.inbox.store.InboxKey;
import org.springframework.stereotype.Service;

import static org.chthonios.inbox.store.InboxKey.Kind.*;

/** Decides who may use an inbox. */
@Service
public final class InboxAccess {
    private final InboxSettings settings;

    /** Creates the rules from the service's settings. */
    public InboxAccess(InboxSettings settings) {
        this.settings = settings;
    }

    /** Use only the checked caller. Target syntax never supplies a realm or a viewer. */
    public InboxKey require(AuthenticationDetails caller, String target, Action action)
            throws InvalidCredentialException, UnauthorisedAccessException {
        long now = System.currentTimeMillis();
        if (caller == null || caller.subject() == null || caller.subject().isBlank() || caller.expires() <= now
                || caller.evidenceExp() != null && caller.evidenceExp() <= now / 1000)
            throw new InvalidCredentialException();
        String realm = caller.realm();
        String subject = caller.subject();
        if (!settings.realms().contains(realm) || !caller.audience().contains(settings.audience())
                || caller.audience().stream().anyMatch(a -> !settings.audience().equals(a)))
            throw new UnauthorisedAccessException();
        if (target == null || target.isBlank() || action == null) throw new IllegalArgumentException();

        boolean deliver = action == Action.DELIVER;
        boolean acknowledge = action == Action.ACKNOWLEDGE;
        if (!caller.has(deliver ? "inbox:deliver" : "inbox:read") || acknowledge && !caller.has("inbox:ack"))
            throw new UnauthorisedAccessException();

        if (deliver && target.startsWith("user:")) {
            String recipient = target.substring(5);
            if (InboxSettings.isUser(recipient) && settings.personal().stream().anyMatch(grant ->
                    grant.realm().equals(realm) && grant.senders().contains(subject)
                    && (grant.allSubjects() || grant.subjects().contains(recipient))))
                return new InboxKey(realm, PERSONAL, recipient);
            throw new UnauthorisedAccessException();
        }
        if (!deliver && target.equals("me")) {
            if (!InboxSettings.isUser(subject)) throw new UnauthorisedAccessException();
            return new InboxKey(realm, PERSONAL, subject);
        }

        // Delivery always uses a bare name. Reads use named:me to distinguish it from the personal root.
        String name = !deliver && target.startsWith("named:") ? target.substring(6) : target;
        var key = new InboxKey(realm, NAMED, name);
        var box = settings.named().stream().filter(b -> b.key().equals(key)).findFirst()
                .orElseThrow(UnauthorisedAccessException::new);
        if (deliver) {
            if (!box.senders().contains(subject)) throw new UnauthorisedAccessException();
        } else if (!box.owners().contains(subject)) {
            if (!box.readers().contains(subject) || acknowledge && !box.acknowledgers().contains(subject))
                throw new UnauthorisedAccessException();
        }
        return key;
    }
}
