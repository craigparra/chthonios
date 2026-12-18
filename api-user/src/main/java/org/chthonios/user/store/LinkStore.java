package org.chthonios.user.store;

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

/** Verified account links and their audit trail. Every change and its event commit together. */
@Component
public class LinkStore {
    private static final int ATTEMPTS = 3;
    private static final String COLUMNS =
            "realm, subject, anchor, instance, external_id, method, status, verified_at, asserted_by";
    private static final RowMapper<LinkRecord> ROWS = (rs, row) -> new LinkRecord(
            rs.getString("realm"), rs.getString("subject"), rs.getString("anchor"), rs.getString("instance"),
            rs.getString("external_id"), rs.getString("method"), rs.getString("status"),
            rs.getTimestamp("verified_at").toInstant(), rs.getString("asserted_by"));

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate writes;
    private final boolean postgres;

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

    public List<LinkRecord> find(String realm, String subject) {
        return jdbc.query("select " + COLUMNS + " from user_links where realm = ? and subject = ? order by instance",
                ROWS, realm, subject);
    }

    public Optional<LinkRecord> find(String realm, String subject, String instance) {
        return jdbc.query("select " + COLUMNS + " from user_links where realm = ? and subject = ? and instance = ?",
                ROWS, realm, subject, instance).stream().findFirst();
    }

    public Optional<LinkRecord> holder(String realm, String instance, String externalId) {
        return jdbc.query("select " + COLUMNS + " from user_links where realm = ? and instance = ? and external_id = ?",
                ROWS, realm, instance, externalId).stream().findFirst();
    }

    /**
     * Store the link. A revoked link held by another subject for the same external ID is replaced; a verified or
     * suspended one refuses with {@link LinkConflictException}. A lost race retries and then sees the winner.
     */
    public LinkRecord put(LinkRecord record, String actor) {
        requireStatus(record.status());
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
        var holder = lockedHolder(record.realm(), record.instance(), record.externalId());
        if (holder.isPresent() && !holder.get().subject().equals(record.subject())) {
            if (!"revoked".equals(holder.get().status())) throw new LinkConflictException();
            jdbc.update("delete from user_links where realm = ? and subject = ? and instance = ?",
                    record.realm(), holder.get().subject(), record.instance());
            action = "replace";
        }
        int updated = jdbc.update("""
                update user_links set anchor = ?, external_id = ?, method = ?, status = ?, verified_at = ?,
                                      asserted_by = ?
                where realm = ? and subject = ? and instance = ?
                """, record.anchor(), record.externalId(), record.method(), record.status(),
                Timestamp.from(record.verifiedAt()), record.assertedBy(),
                record.realm(), record.subject(), record.instance());
        if (updated == 0) {
            // PostgreSQL logs the key of a unique violation, which would include the external ID.
            int inserted = jdbc.update("insert into user_links (" + COLUMNS + ") values (?, ?, ?, ?, ?, ?, ?, ?, ?)"
                            + (postgres ? " on conflict do nothing" : ""),
                    record.realm(), record.subject(), record.anchor(), record.instance(), record.externalId(),
                    record.method(), record.status(), Timestamp.from(record.verifiedAt()), record.assertedBy());
            if (inserted == 0) throw new LostRace();
        }
        append(record, action, actor);
        return record;
    }

    private Optional<LinkRecord> lockedHolder(String realm, String instance, String externalId) {
        return jdbc.query("select " + COLUMNS
                        + " from user_links where realm = ? and instance = ? and external_id = ? for update",
                ROWS, realm, instance, externalId).stream().findFirst();
    }

    /** Set the link's status; the event action is revoke or suspend for those statuses, else the status. False when there is no such link. */
    public boolean status(String realm, String subject, String instance, String status, String actor) {
        requireStatus(status);
        return writes.execute(tx -> {
            var current = find(realm, subject, instance);
            if (current.isEmpty()) return false;
            jdbc.update("update user_links set status = ? where realm = ? and subject = ? and instance = ?",
                    status, realm, subject, instance);
            append(current.get(), switch (status) {
                case "revoked" -> "revoke";
                case "suspended" -> "suspend";
                default -> status;
            }, actor);
            return true;
        });
    }

    /**
     * Suspend the link only while it is still verified under {@code anchor}, so that concurrent readers who saw the
     * same mismatch write one suspension between them. False when another writer got there first or the link changed.
     */
    public boolean suspendVerified(String realm, String subject, String instance, String anchor, String actor) {
        return writes.execute(tx -> {
            int updated = jdbc.update("""
                    update user_links set status = 'suspended'
                    where realm = ? and subject = ? and instance = ? and anchor = ? and status = 'verified'
                    """, realm, subject, instance, anchor);
            if (updated == 0) return false;
            append(find(realm, subject, instance).orElseThrow(), "suspend", actor);
            return true;
        });
    }

    public boolean remove(String realm, String subject, String instance, String actor) {
        return writes.execute(tx -> {
            var current = find(realm, subject, instance);
            if (current.isEmpty()) return false;
            jdbc.update("delete from user_links where realm = ? and subject = ? and instance = ?",
                    realm, subject, instance);
            append(current.get(), "remove", actor);
            return true;
        });
    }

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
