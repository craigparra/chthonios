package org.chthonios.user.link;

import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.store.LinkRecord;
import org.chthonios.user.store.LinkStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

/**
 * Compares a verified link's stored anchor with its subject's current, source-qualified directory anchor. A mismatch
 * means the username now belongs to someone else, or to no one: the link is suspended, written once however many
 * readers see the mismatch, until an administrator re-verifies or revokes it.
 */
@Component
public class ReuseGuard {
    private static final Logger LOG = LoggerFactory.getLogger(ReuseGuard.class);
    static final String ACTOR = "system:reuse-guard";

    private final LinkStore store;
    private final DirectoryService directory;

    public ReuseGuard(LinkStore store, DirectoryService directory) {
        this.store = store;
        this.directory = directory;
    }

    /** The source-qualified anchor of the subject in the snapshot, or empty when the snapshot does not know it. */
    static Optional<String> anchor(DirectorySnapshot snapshot, String subject) {
        var source = snapshot.sourceOf(subject);
        return snapshot.principal(subject).filter(p -> source != null).map(p -> source + ":" + p.anchor());
    }

    /**
     * Checks the record against the principal now holding its subject, qualifying that principal's anchor by the
     * source the realm's current snapshot names for it.
     */
    public LinkRecord check(String realm, LinkRecord record, Optional<SourcePrincipal> current) {
        var snapshot = directory.snapshot(realm);
        var anchor = current.flatMap(principal -> snapshot.map(s -> s.sourceOf(principal.subject()))
                .map(source -> source + ":" + principal.anchor()));
        return check(record, anchor);
    }

    /** Checks the record against the snapshot the caller already holds. */
    LinkRecord check(LinkRecord record, DirectorySnapshot snapshot) {
        return check(record, anchor(snapshot, record.subject()));
    }

    private LinkRecord check(LinkRecord record, Optional<String> anchor) {
        if (!"verified".equals(record.status()) || anchor.filter(record.anchor()::equals).isPresent()) return record;
        if (store.suspendVerified(record.realm(), record.subject(), record.instance(), record.anchor(), ACTOR)) {
            LOG.warn("Suspended a {} link in realm {}: the subject's directory anchor changed", record.instance(),
                    record.realm());
        }
        // Whoever wrote the suspension, report the link as it now stands.
        return store.find(record.realm(), record.subject(), record.instance())
                .filter(now -> !Objects.equals(now, record)).orElseGet(() -> suspended(record));
    }

    private static LinkRecord suspended(LinkRecord record) {
        return new LinkRecord(record.realm(), record.subject(), record.anchor(), record.instance(),
                record.externalId(), record.method(), "suspended", record.verifiedAt(), record.assertedBy());
    }
}
