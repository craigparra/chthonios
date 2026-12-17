package org.chthonios.inbox.store;

import org.chthonios.core.model.inbox.Acknowledgment;
import org.chthonios.core.model.inbox.InboxEvent;
import org.chthonios.core.model.inbox.InboxMessage;
import org.chthonios.core.model.inbox.InboxPage;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.service.InboxService.Action;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

@Component
public class Interactions {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String VIEW = """
            select m.*, i.seen_at, i.dismissed_at, a.actor, a.acknowledged_at
            from inbox_message m
            left join inbox_interaction i on i.realm=m.realm and i.kind=m.kind and i.name=m.name
                and i.message_id=m.message_id and i.viewer=?
            left join inbox_acknowledgment a on a.realm=m.realm and a.kind=m.kind and a.name=m.name
                and a.message_id=m.message_id
            where m.realm=? and m.kind=? and m.name=? and m.expires_at>?
            """;

    private final JdbcTemplate jdbc;
    private final InboxStore store;
    private final Clock clock;

    public Interactions(@Qualifier("inboxJdbcTemplate") JdbcTemplate jdbc, InboxStore store,
                        @Qualifier("inboxClock") Clock clock) {
        this.jdbc = jdbc;
        this.store = store;
        this.clock = clock;
    }

    public InboxPage list(InboxKey key, String viewer, Long before, int limit) {
        long bound = before == null ? Long.MAX_VALUE : before;
        var visible = new ArrayList<InboxView>();
        while (visible.size() <= limit) {
            int wanted = limit + 1 - visible.size();
            var batch = jdbc.query(VIEW + """
                    and i.dismissed_at is null and m.seq<? order by m.seq desc limit ?
                    """, Interactions::view, viewer, key.realm(), key.kind().name(), key.name(),
                    Timestamp.from(clock.instant()), bound, wanted);
            visible.addAll(batch);
            // Waiting for JDBC can expire any row, including rows kept from an earlier batch.
            var now = clock.instant();
            visible.removeIf(view -> !view.message().expires().isAfter(now));
            if (batch.size() < wanted) return new InboxPage(visible, null);
            bound = batch.getLast().message().sequence();
        }
        return new InboxPage(visible.subList(0, limit), visible.get(limit - 1).message().sequence());
    }

    public Optional<InboxView> get(InboxKey key, String viewer, UUID id) {
        return jdbc.query(VIEW + " and m.message_id=?", Interactions::view, viewer, key.realm(),
                key.kind().name(), key.name(), Timestamp.from(clock.instant()), id).stream().findFirst()
                .filter(view -> view.message().expires().isAfter(clock.instant()));
    }

    private static InboxView view(ResultSet row, int index) throws SQLException {
        var data = row.getString("data_json");
        var notification = new Notification(row.getString("content"), row.getString("subject"),
                data == null ? null : JSON.readTree(data));
        var message = new InboxMessage(row.getObject("message_id", UUID.class), row.getLong("seq"),
                notification, row.getString("source"), time(row, "created_at"), time(row, "expires_at"));
        var actor = row.getString("actor");
        var ack = actor == null ? null : new Acknowledgment(actor, time(row, "acknowledged_at"));
        return new InboxView(message, time(row, "seen_at"), time(row, "dismissed_at"), ack);
    }

    private static Instant time(ResultSet row, String column) throws SQLException {
        var value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public InboxView act(InboxKey key, String viewer, UUID id, Action action) {
        return store.withLock(key, position -> {
            var current = get(key, viewer, id).orElseThrow();
            String type = switch (action) {
                case SEEN -> current.seenAt() == null ? "message.seen" : null;
                case DISMISS -> current.dismissedAt() == null ? "message.dismissed" : null;
                case RESTORE -> current.dismissedAt() != null ? "message.restored" : null;
                case ACKNOWLEDGE -> current.acknowledgment() == null ? "message.acknowledged" : null;
                default -> throw new IllegalArgumentException("Invalid interaction");
            };
            if (type == null) return current;

            var now = clock.instant();
            boolean shared = action == Action.ACKNOWLEDGE;
            if (shared) {
                jdbc.update("""
                        insert into inbox_acknowledgment (realm, kind, name, message_id, actor, acknowledged_at)
                        values (?, ?, ?, ?, ?, ?)
                        """, key.realm(), key.kind().name(), key.name(), id, viewer, Timestamp.from(now));
            } else {
                savePersonal(key, viewer, id, action, now);
            }
            store.append(key, new InboxEvent(position.highWater() + 1, type, id, shared ? null : viewer, now),
                    shared ? viewer : null);
            // Return stored timestamp precision and roll back if the item expired during this write.
            return get(key, viewer, id).orElseThrow();
        });
    }

    private void savePersonal(InboxKey key, String viewer, UUID id, Action action, Instant now) {
        String column = action == Action.SEEN ? "seen_at" : "dismissed_at";
        var value = action == Action.RESTORE ? null : Timestamp.from(now);
        int updated = jdbc.update("update inbox_interaction set " + column + "=? " +
                        "where realm=? and kind=? and name=? and message_id=? and viewer=?",
                value, key.realm(), key.kind().name(), key.name(), id, viewer);
        if (updated == 0) {
            jdbc.update("insert into inbox_interaction (realm, kind, name, message_id, viewer, " + column +
                    ") values (?, ?, ?, ?, ?, ?)", key.realm(), key.kind().name(), key.name(), id, viewer, value);
        }
    }
}
