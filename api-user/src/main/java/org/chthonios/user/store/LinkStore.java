package org.chthonios.user.store;

import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.spi.link.LinkProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Verified account links and their audit trail. Every change and its event commit together. Subjects are identified
 * by {@link DirectoryMerger#key}, as the directory compares them; {@code subject} keeps the latest display spelling.
 */
@Component
public class LinkStore {
    private static final int ATTEMPTS = 3;
    private static final String COLUMNS =
            "realm, subject, anchor, instance, external_id, method, status, verified_at, asserted_by, external_anchor";
    /** Owner links are the one instance where many subjects may hold the same external ID, a person's subject. */
    private static final String SHARED_INSTANCE = "owner";
    private static final RowMapper<LinkRecord> ROWS = (rs, row) -> new LinkRecord(
            rs.getString("realm"), rs.getString("subject"), rs.getString("anchor"), rs.getString("instance"),
            rs.getString("external_id"), rs.getString("method"), rs.getString("status"),
            rs.getTimestamp("verified_at").toInstant(), rs.getString("asserted_by"), rs.getString("external_anchor"));

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate writes;
    private final boolean postgres;

    /** Creates the store, detecting whether the database is PostgreSQL. */
    public LinkStore(@Qualifier("userJdbcTemplate") JdbcTemplate jdbc, @Qualifier("userClock") Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        writes = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
        postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())));
    }

    private static final Set<String> STATUSES = Set.of("verified", "suspended", "revoked");

    private static void requireStatus(String status) {
        if (!STATUSES.contains(status)) throw new IllegalArgumentException("Invalid link status");
    }

    /** Raised inside the transaction when the insert lost a race without a unique violation being raised. */
    private static final class LostRace extends RuntimeException {
        LostRace() {
            super(null, null, false, false);
        }
    }

    /** Returns a person's links, by provider instance. */
    public List<LinkRecord> find(String realm, String subject) {
        return jdbc.query("select " + COLUMNS
                        + " from user_links where realm = ? and subject_key = ? order by instance",
                ROWS, realm, key(subject));
    }

    /** Returns a person's link with one provider instance. */
    public Optional<LinkRecord> find(String realm, String subject, String instance) {
        return jdbc.query("select " + COLUMNS
                        + " from user_links where realm = ? and subject_key = ? and instance = ?",
                ROWS, realm, key(subject), instance).stream().findFirst();
    }

    /** Subjects compare as the directory compares them, whatever capitals a source or caller uses. */
    private static String key(String subject) {
        return DirectoryMerger.key(subject);
    }

    /**
     * The holder key that, with realm, instance and external ID, must be unique: the subject's key only for owner
     * links.
     */
    private static String holderKey(String instance, String subject) {
        return SHARED_INSTANCE.equals(instance) ? key(subject) : "";
    }

    /** The subject holding the external ID exclusively. Owner links are not exclusive, so they have no holder. */
    public Optional<LinkRecord> holder(String realm, String instance, String externalId) {
        return jdbc.query("select " + COLUMNS
                        + " from user_links where realm = ? and instance = ? and external_id = ? and holder_key = ''",
                ROWS, realm, instance, externalId).stream().findFirst();
    }

    /**
     * Store the link. A revoked link held by another subject for the same external ID is replaced, with a
     * {@code released} event under that subject before the {@code replace}; a verified or
     * suspended one refuses with {@link LinkConflictException}. A lost race retries and then sees the winner.
     */
    public LinkRecord put(LinkRecord record, String actor) {
        requireStatus(record.status());
        // Callers store a provider's canonical ID; this keeps anything else out of the unique index.
        if (record.externalId() == null || record.externalId().length() > LinkProvider.MAX_EXTERNAL_ID) {
            throw new IllegalArgumentException("Invalid external ID");
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return writes.execute(status -> write(record, actor));
            } catch (DuplicateKeyException | LostRace raced) {
                if (attempt == ATTEMPTS) throw new LinkConflictException();
            }
        }
    }

    private LinkRecord write(LinkRecord record, String actor) {
        String action = "put";
        var holder = lockedHolder(record);
        if (holder.isPresent() && !key(holder.get().subject()).equals(key(record.subject()))) {
            if (!"revoked".equals(holder.get().status())) throw new LinkConflictException();
            jdbc.update("delete from user_links where realm = ? and subject_key = ? and instance = ?",
                    record.realm(), key(holder.get().subject()), record.instance());
            // The previous holder's trail shows that its revoked row went.
            append(holder.get(), "released", actor);
            action = "replace";
        }
        int updated = jdbc.update("""
                update user_links set subject = ?, anchor = ?, external_id = ?, method = ?, status = ?,
                                      verified_at = ?, asserted_by = ?, external_anchor = ?
                where realm = ? and subject_key = ? and instance = ?
                """, record.subject(), record.anchor(), record.externalId(), record.method(), record.status(),
                Timestamp.from(record.verifiedAt()), record.assertedBy(), record.externalAnchor(),
                record.realm(), key(record.subject()), record.instance());
        if (updated == 0) {
            // PostgreSQL logs the key of a unique violation, which would include the external ID.
            int inserted = jdbc.update("insert into user_links (" + COLUMNS + ", subject_key, holder_key)"
                            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                            + (postgres ? " on conflict do nothing" : ""),
                    record.realm(), record.subject(), record.anchor(), record.instance(), record.externalId(),
                    record.method(), record.status(), Timestamp.from(record.verifiedAt()), record.assertedBy(),
                    record.externalAnchor(), key(record.subject()), holderKey(record.instance(), record.subject()));
            if (inserted == 0) throw new LostRace();
        }
        append(record, action, actor);
        return record;
    }

    private Optional<LinkRecord> lockedHolder(LinkRecord record) {
        return jdbc.query("select " + COLUMNS + " from user_links"
                        + " where realm = ? and instance = ? and external_id = ? and holder_key = ? for update",
                ROWS, record.realm(), record.instance(), record.externalId(),
                holderKey(record.instance(), record.subject())).stream().findFirst();
    }

    /** Set the link's status; the event action is revoke or suspend for those statuses, else the status. False when there is no such link. */
    public boolean status(String realm, String subject, String instance, String status, String actor) {
        requireStatus(status);
        return writes.execute(tx -> {
            var current = find(realm, subject, instance);
            if (current.isEmpty()) return false;
            jdbc.update("update user_links set status = ? where realm = ? and subject_key = ? and instance = ?",
                    status, realm, key(subject), instance);
            append(current.get(), switch (status) {
                case "revoked" -> "revoke";
                case "suspended" -> "suspend";
                default -> status;
            }, actor);
            return true;
        });
    }

    /**
     * Suspend the link only while it is still verified under the anchors seen, so that concurrent readers who saw the
     * same mismatch write one suspension between them. False when another writer got there first or the link changed.
     */
    public boolean suspendVerified(LinkRecord seen, String actor) {
        return writes.execute(tx -> {
            int updated = jdbc.update("""
                    update user_links set status = 'suspended'
                    where realm = ? and subject_key = ? and instance = ? and anchor = ? and status = 'verified'
                      and external_anchor is not distinct from ?
                    """, seen.realm(), key(seen.subject()), seen.instance(), seen.anchor(), seen.externalAnchor());
            if (updated == 0) return false;
            append(find(seen.realm(), seen.subject(), seen.instance()).orElseThrow(), "suspend", actor);
            return true;
        });
    }

    /** Removes a link and records who removed it. Returns whether it existed. */
    public boolean remove(String realm, String subject, String instance, String actor) {
        return writes.execute(tx -> {
            var current = find(realm, subject, instance);
            if (current.isEmpty()) return false;
            jdbc.update("delete from user_links where realm = ? and subject_key = ? and instance = ?",
                    realm, key(subject), instance);
            append(current.get(), "remove", actor);
            return true;
        });
    }

    /** Returns the history of a realm's links, oldest first. */
    public List<LinkEvent> events(String realm) {
        return jdbc.query("""
                select sequence, realm, subject, instance, action, actor, external_digest, event_at
                from user_link_events where realm = ? order by sequence
                """, (rs, row) -> new LinkEvent(rs.getLong("sequence"), rs.getString("realm"),
                rs.getString("subject"), rs.getString("instance"), rs.getString("action"), rs.getString("actor"),
                rs.getString("external_digest"), rs.getTimestamp("event_at").toInstant()), realm);
    }

    private void append(LinkRecord link, String action, String actor) {
        jdbc.update("""
                insert into user_link_events (realm, subject, instance, action, actor, external_digest, event_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, link.realm(), link.subject(), link.instance(), action, actor, digest(link.externalId()),
                Timestamp.from(clock.instant()));
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
