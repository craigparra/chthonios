package org.chthonios.inbox.store;

import org.chthonios.core.model.inbox.InboxEvent;
import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.Notification;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Stores inbox messages and the ordered events about them. */
@Component
public class InboxStore {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate writes;
    private final TransactionTemplate snapshots;

    /** Creates the store, with separate transactions for writes and snapshots. */
    public InboxStore(@Qualifier("inboxJdbcTemplate") JdbcTemplate jdbc, @Qualifier("inboxClock") Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        var manager = new JdbcTransactionManager(jdbc.getDataSource());
        writes = new TransactionTemplate(manager);
        snapshots = new TransactionTemplate(manager);
        snapshots.setReadOnly(true);
        snapshots.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshots.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** Stores a notification that expires at a given time. */
    public InboxReceipt insert(InboxKey key, Notification value, String source, Instant expires) {
        return insert(key, value, source, now -> expires);
    }

    /** Stores a notification that expires after a given period. */
    public InboxReceipt deliver(InboxKey key, Notification value, String source, Duration retention) {
        return insert(key, value, source, now -> now.plus(retention));
    }

    private InboxReceipt insert(InboxKey key, Notification value, String source, Function<Instant, Instant> expiry) {
        return withLock(key, position -> {
            var now = clock.instant();
            var expires = expiry.apply(now);
            long sequence = position.highWater() + 1;
            var id = UUID.randomUUID();
            var data = value.data();
            jdbc.update("""
                    insert into inbox_message (realm, kind, name, message_id, seq, content, subject,
                                               data_json, source, created_at, expires_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, key.realm(), key.kind().name(), key.name(), id, sequence, value.content(), value.subject(),
                    data == null ? null : data.toString(), source, Timestamp.from(now), Timestamp.from(expires));
            append(key, new InboxEvent(sequence, "message.received", id, null, now), null);
            return new InboxReceipt(id);
        });
    }

    /** Sequence zero has a durable random marker, retained as the floor until the first prune. */
    public record Position(long highWater, UUID highMarker, long replayFloor, UUID floorMarker) {}

    /** Run a write under the inbox lock. Use the same inbox datasource for every operation in the callback. */
    public <T> T withLock(InboxKey key, Function<Position, T> write) {
        return writes.execute(status -> {
            var position = lock(key);
            if (position == null) {
                create(key, status);
                position = lock(key);
                if (position == null) throw new IllegalStateException("Missing inbox after creation");
            }
            return write.apply(position);
        });
    }

    private Position lock(InboxKey key) {
        return position(key, true);
    }

    private Position position(InboxKey key, boolean lock) {
        return jdbc.query("""
                select high_water, high_marker, replay_floor, floor_marker from inbox
                where realm=? and kind=? and name=?
                """ + (lock ? " for update" : ""), (rs, n) -> new Position(rs.getLong(1), rs.getObject(2, UUID.class),
                rs.getLong(3), rs.getObject(4, UUID.class)), key.realm(), key.kind().name(), key.name())
                .stream().findFirst().orElse(null);
    }

    /** Establish the durable genesis if a subscription precedes the first delivery. */
    public Position current(InboxKey key) {
        var current = position(key, false);
        return current != null ? current : withLock(key, Function.identity());
    }

    /** Reads an inbox at one position in a single transaction. */
    public <T> T snapshot(InboxKey key, Function<Position, T> read) {
        current(key);
        return snapshots.execute(status -> read.apply(position(key, false)));
    }

    /** Returns the marker of an event. */
    public Optional<UUID> marker(InboxKey key, long sequence) {
        return jdbc.query("""
                select marker from inbox_event where realm=? and kind=? and name=? and seq=?
                """, (rs, n) -> rs.getObject(1, UUID.class), key.realm(), key.kind().name(), key.name(), sequence)
                .stream().findFirst();
    }

    /** An event's position within the range that can be replayed. */
    public record Lookup(long highWater, long floor, Long sequence) {}

    /** Resolve a verified marker and the pruning boundary in a single committed read. */
    public Optional<Lookup> lookup(InboxKey key, UUID marker) {
        return jdbc.query("""
                select i.high_water, i.replay_floor, case when i.floor_marker=? then i.replay_floor else e.seq end
                from inbox i left join inbox_event e
                  on e.realm=i.realm and e.kind=i.kind and e.name=i.name and e.marker=?
                where i.realm=? and i.kind=? and i.name=?
                """, (rs, n) -> new Lookup(rs.getLong(1), rs.getLong(2), rs.getObject(3, Long.class)),
                marker, marker, key.realm(), key.kind().name(), key.name()).stream().findFirst();
    }

    /** An event, with its marker and the message it is about. */
    public record Entry(long sequence, UUID marker, String type, UUID messageId) {}

    /** Return positions for every change, withholding even the type and message ID of private changes. */
    public List<Entry> after(InboxKey key, String viewer, long sequence, int limit) {
        return jdbc.query("""
                select seq, marker, case when viewer is null or viewer=? then event_type end,
                       case when viewer is null or viewer=? then message_id end
                from inbox_event where realm=? and kind=? and name=? and seq>? order by seq limit ?
                """, (rs, n) -> new Entry(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getObject(4, UUID.class)), viewer, viewer, key.realm(), key.kind().name(), key.name(), sequence, limit);
    }

    private void create(InboxKey key, TransactionStatus status) {
        var genesis = UUID.randomUUID();
        String insert = "insert into inbox (realm, kind, name, high_marker, floor_marker) values (?, ?, ?, ?, ?)";
        Object[] values = {key.realm(), key.kind().name(), key.name(), genesis, genesis};
        String database = jdbc.execute((ConnectionCallback<String>) connection ->
                connection.getMetaData().getDatabaseProductName());
        if ("PostgreSQL".equals(database)) {
            // A unique violation can log the recipient even if the transaction recovers.
            jdbc.update(insert + " on conflict (realm, kind, name) do nothing", values);
            return;
        }

        // Default H2 mode lacks ON CONFLICT. Preserve the winning row and its markers.
        Object savepoint = status.createSavepoint();
        try {
            jdbc.update(insert, values);
        } catch (DuplicateKeyException concurrentCreation) {
            status.rollbackToSavepoint(savepoint);
        }
        status.releaseSavepoint(savepoint);
    }

    /** Call only inside withLock. Viewer controls privacy, actor identifies a shared acknowledgment. */
    void append(InboxKey key, InboxEvent event, String actor) {
        UUID marker = UUID.randomUUID();
        int changed = jdbc.update("""
                update inbox set high_water=?, high_marker=?
                where realm=? and kind=? and name=? and high_water=?
                """, event.sequence(), marker, key.realm(), key.kind().name(), key.name(), event.sequence() - 1);
        if (changed != 1) throw new IllegalStateException("Invalid inbox sequence");
        jdbc.update("""
                insert into inbox_event (realm, kind, name, seq, marker, message_id, event_type, viewer, actor, event_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, key.realm(), key.kind().name(), key.name(), event.sequence(), marker,
                event.messageId(), event.type(), event.viewer(), actor, Timestamp.from(event.at()));
    }
}
