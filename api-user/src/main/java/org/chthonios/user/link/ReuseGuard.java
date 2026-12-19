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
 * Compares a verified link's stored anchor with its subject's current, source-qualified directory anchor, and an owner
 * link's owner anchor with the owner's. A mismatch means a username now belongs to someone else, or to no one: the
 * link is suspended, written once however many readers see the mismatch, until an administrator re-verifies or
 * revokes it, or its subject links again through OAuth or attribute linking. A subject or owner no longer in the
 * snapshot counts as a mismatch.
 */
@Component
public class ReuseGuard {
    private static final Logger LOG = LoggerFactory.getLogger(ReuseGuard.class);
    static final String ACTOR = "system:reuse-guard";

    private final LinkStore store;
    private final DirectoryService directory;

    /** Creates the guard that detects a username given to a new person. */
    public ReuseGuard(LinkStore store, DirectoryService directory) {
        this.store = store;
        this.directory = directory;
    }

    /** The source-qualified anchor of the subject in the snapshot, or empty when the snapshot does not know it. */
    public static Optional<String> anchor(DirectorySnapshot snapshot, String subject) {
        var source = snapshot.sourceOf(subject);
        return snapshot.principal(subject).filter(p -> source != null).map(p -> source + ":" + p.anchor());
    }

    /**
     * Checks the record against the principal now holding its subject, qualifying that principal's anchor by the
     * source the realm's current snapshot names for it. An owner link is also checked against its owner's anchor.
     * While the realm has no snapshot the record is returned unchanged: a directory outage is not an anchor mismatch.
     */
    public LinkRecord check(String realm, LinkRecord record, Optional<SourcePrincipal> current) {
        var snapshot = directory.snapshot(realm);
        if (snapshot.isEmpty()) return record;
        var anchor = current.flatMap(principal -> Optional.ofNullable(snapshot.get().sourceOf(principal.subject()))
                .map(source -> source + ":" + principal.anchor()));
        return check(record, anchor, ownerAnchor(snapshot.get(), record));
    }

    /** Checks the record against the snapshot the caller already holds. */
    LinkRecord check(LinkRecord record, DirectorySnapshot snapshot) {
        return check(record, anchor(snapshot, record.subject()), ownerAnchor(snapshot, record));
    }

    /** The owner's current anchor, for a link that records one. */
    private static Optional<String> ownerAnchor(DirectorySnapshot snapshot, LinkRecord record) {
        return record.externalAnchor() == null ? Optional.empty() : anchor(snapshot, record.externalId());
    }

    private LinkRecord check(LinkRecord record, Optional<String> anchor, Optional<String> ownerAnchor) {
        if (!"verified".equals(record.status())) return record;
        boolean subjectMatches = anchor.filter(record.anchor()::equals).isPresent();
        boolean ownerMatches = record.externalAnchor() == null
                || ownerAnchor.filter(record.externalAnchor()::equals).isPresent();
        if (subjectMatches && ownerMatches) return record;
        if (store.suspendVerified(record, ACTOR)) {
            LOG.warn("Suspended a {} link in realm {}: a directory anchor changed", record.instance(),
                    record.realm());
        }
        // Whoever wrote the suspension, report the link as it now stands.
        return store.find(record.realm(), record.subject(), record.instance())
                .filter(now -> !Objects.equals(now, record)).orElseGet(() -> suspended(record));
    }

    private static LinkRecord suspended(LinkRecord record) {
        return new LinkRecord(record.realm(), record.subject(), record.anchor(), record.instance(),
                record.externalId(), record.method(), "suspended", record.verifiedAt(), record.assertedBy(),
                record.externalAnchor());
    }
}
