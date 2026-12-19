package org.chthonios.inbox.store;

import org.chthonios.core.model.inbox.InboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Deletes expired messages and old events. */
@Component
@EnableScheduling
@EnableConfigurationProperties(InboxRetention.Policy.class)
public class InboxRetention {
    private static final Logger LOG = LoggerFactory.getLogger(InboxRetention.class);
    private final JdbcTemplate jdbc;
    private final InboxStore store;
    private final Clock clock;
    private final Policy policy;

    /** Creates the cleanup with its policy. */
    public InboxRetention(@Qualifier("inboxJdbcTemplate") JdbcTemplate jdbc, InboxStore store,
                          @Qualifier("inboxClock") Clock clock, Policy policy) {
        this.jdbc = jdbc;
        this.store = store;
        this.clock = clock;
        this.policy = policy;
    }

    /** How long messages and replay events are kept, with exceptions for named inboxes. */
    @ConfigurationProperties("chthonios.service.inbox.retention")
    public record Policy(@DefaultValue("7d") Duration messages, @DefaultValue("1d") Duration replay,
                         List<Named> named) {
        /** Requires valid durations and no repeated inbox. */
        public Policy {
            validate(messages);
            validate(replay);
            named = named == null ? List.of() : List.copyOf(named);
            var keys = new HashSet<InboxKey>();
            for (var override : named) {
                if (!keys.add(override.key())) throw new IllegalArgumentException("Duplicate named inbox retention");
                if (override.messages() != null) validate(override.messages());
                if (override.replay() != null) validate(override.replay());
            }
        }

        /** Returns how long an inbox keeps its messages. */
        public Duration messages(InboxKey key) {
            for (var override : named) {
                if (override.messages() != null && override.key().equals(key)) return override.messages();
            }
            return messages;
        }

        private static void validate(Duration duration) {
            if (duration == null || !duration.isPositive()) {
                throw new IllegalArgumentException("Invalid inbox retention");
            }
        }
    }

    /** The retention of one named inbox. */
    public record Named(String realm, String name, Duration messages, Duration replay) {
        /** Returns the key of this inbox. */
        InboxKey key() {
            return new InboxKey(realm, InboxKey.Kind.NAMED, name);
        }

        @Override public String toString() {
            return "InboxRetention.Named";
        }
    }

    /** Deletes one batch of expired data at each interval. */
    @Scheduled(initialDelayString = "${chthonios.service.inbox.retention.interval:PT1M}",
               fixedDelayString = "${chthonios.service.inbox.retention.interval:PT1M}")
    void cleanup() {
        try {
            sweep(clock.instant(), 100);
        } catch (RuntimeException failure) {
            LOG.warn("Inbox retention sweep failed");
        }
    }

    /** Returns expired message count. Independently prune up to limit events to avoid starvation. */
    public int sweep(Instant now, int limit) {
        if (limit < 1) throw new IllegalArgumentException("Invalid inbox sweep size");
        var candidates = jdbc.query("""
                select realm, kind, name, message_id from inbox_message
                where expires_at<=? order by expires_at limit ?
                """, (rs, n) -> new Expired(key(rs), rs.getObject("message_id", UUID.class)),
                Timestamp.from(now), limit);
        int removed = 0;
        for (var message : candidates) {
            var key = message.key();
            removed += store.withLock(key, position -> {
                // A concurrent sweeper may already have removed this row and appended its tombstone.
                int count = jdbc.update("""
                        delete from inbox_message where realm=? and kind=? and name=? and message_id=? and expires_at<=?
                        """, key.realm(), key.kind().name(), key.name(), message.id(), Timestamp.from(now));
                if (count == 1) {
                    store.append(key, new InboxEvent(position.highWater() + 1, "message.expired",
                            message.id(), null, now), null);
                }
                return count;
            });
        }
        for (var event : obsolete(now, limit)) prune(event);
        return removed;
    }

    // Match retention in SQL before limiting, so long-lived named events cannot block other inboxes.
    private List<Obsolete> obsolete(Instant now, int limit) {
        var args = new ArrayList<Object>();
        var cases = new StringBuilder();
        Duration shortest = policy.replay();
        for (var override : policy.named()) {
            var replay = override.replay();
            if (replay == null || replay.equals(policy.replay())) continue;
            if (replay.compareTo(shortest) < 0) shortest = replay;
            cases.append(" when kind='NAMED' and realm=? and name=? then cast(? as timestamp with time zone)");
            args.add(override.realm());
            args.add(override.name());
            args.add(Timestamp.from(now.minus(replay)));
        }
        args.addFirst(Timestamp.from(now.minus(shortest)));
        String filter = "";
        if (!cases.isEmpty()) {
            filter = " and event_at <= case" + cases + " else cast(? as timestamp with time zone) end";
            args.add(Timestamp.from(now.minus(policy.replay())));
        }
        args.add(limit);
        return jdbc.query("""
                select realm, kind, name, seq, marker from inbox_event where event_at<=?
                """ + filter + " order by event_at, seq limit ?",
                (rs, n) -> new Obsolete(key(rs), rs.getLong("seq"), rs.getObject("marker", UUID.class)),
                args.toArray());
    }

    private void prune(Obsolete event) {
        var key = event.key();
        store.withLock(key, position -> {
            int count = jdbc.update("""
                    delete from inbox_event where realm=? and kind=? and name=? and seq=? and marker=?
                    """, key.realm(), key.kind().name(), key.name(), event.sequence(), event.marker());
            // Clock skew can put event times out of sequence. Never move the last gap backwards.
            if (count == 1 && event.sequence() > position.replayFloor()) {
                jdbc.update("""
                        update inbox set replay_floor=?, floor_marker=? where realm=? and kind=? and name=?
                        """, event.sequence(), event.marker(), key.realm(), key.kind().name(), key.name());
            }
            return null;
        });
    }

    private static InboxKey key(ResultSet rs) throws SQLException {
        return new InboxKey(rs.getString("realm"), InboxKey.Kind.valueOf(rs.getString("kind")), rs.getString("name"));
    }

    private record Expired(InboxKey key, UUID id) {}
    private record Obsolete(InboxKey key, long sequence, UUID marker) {}
}
