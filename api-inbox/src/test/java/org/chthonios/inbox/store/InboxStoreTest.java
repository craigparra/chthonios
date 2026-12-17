package org.chthonios.inbox.store;

import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.conf.InboxDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.chthonios.inbox.store.InboxKey.Kind.NAMED;
import static org.chthonios.inbox.store.InboxKey.Kind.PERSONAL;
import static org.junit.jupiter.api.Assertions.*;

class InboxStoreTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:34:56.123456Z");
    private static final Instant EXPIRES = NOW.plusSeconds(600);
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Notification VALUE = new Notification("hello", "title",
            JsonMapper.builder().build().readTree("{\"priority\":2}"));

    @Test
    void createOnDeliveryAndRollback() throws Exception {
        DataSource ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID());
        try (var keepAlive = ds.getConnection()) {
            verifyStore(ds);
        }
    }

    @Test
    void deliverySnapshotsStructuredDataAndRedactsLogValues() {
        var json = JsonMapper.builder().build().createObjectNode().put("author", "sender");
        var notification = new Notification("body", "title", json);
        json.removeAll();
        assertEquals("sender", notification.data().get("author").asString());
        ((ObjectNode) notification.data()).removeAll();
        assertEquals("sender", notification.data().get("author").asString());
        assertFalse(notification.toString().contains("body"));
        assertFalse(new InboxKey("one", PERSONAL, "alice").toString().contains("alice"));
    }

    static void verifyStore(DataSource ds) throws Exception {
        var db = new InboxDatabase();
        db.inboxFlyway(ds);
        db.inboxFlyway(ds);
        var jdbc = db.inboxJdbcTemplate(ds);
        var store = new InboxStore(jdbc, CLOCK);
        var alice = new InboxKey("one", PERSONAL, "alice");
        var named = new InboxKey("one", NAMED, "alice");
        var other = new InboxKey("two", PERSONAL, "alice");

        var genesis = store.withLock(named, position -> position);
        assertEquals(0, genesis.highWater());
        assertEquals(genesis.floorMarker(), genesis.highMarker());
        assertNotNull(genesis.highMarker());
        var id = store.insert(alice, VALUE, "verified", EXPIRES).id();
        store.insert(named, new Notification("named", null, null), "verified", EXPIRES);
        store.insert(other, VALUE, "verified", EXPIRES);
        var distinctInboxKeys = Set.copyOf(jdbc.query("select realm, kind, name from inbox",
                (rs, n) -> new InboxKey(rs.getString(1), InboxKey.Kind.valueOf(rs.getString(2)), rs.getString(3))));
        assertEquals(3, distinctInboxKeys.size());
        assertEquals(Set.of(alice, named, other), distinctInboxKeys);
        assertEquals(List.of(1L, 1L, 1L), jdbc.queryForList("select high_water from inbox", Long.class));
        var marker = jdbc.queryForObject("""
                select m.*, e.marker, e.event_type, e.viewer, e.event_at
                from inbox_message m join inbox_event e using (realm, kind, name, message_id, seq)
                where m.realm='one' and m.kind='PERSONAL' and m.name='alice'
                """, (rs, n) -> {
            assertEquals(id, rs.getObject("message_id", UUID.class));
            assertEquals(1, rs.getLong("seq"));
            assertEquals("hello", rs.getString("content"));
            assertEquals("title", rs.getString("subject"));
            assertEquals("{\"priority\":2}", rs.getString("data_json"));
            assertEquals("verified", rs.getString("source"));
            assertEquals(NOW, rs.getTimestamp("created_at").toInstant());
            assertEquals(EXPIRES, rs.getTimestamp("expires_at").toInstant());
            assertEquals("message.received", rs.getString("event_type"));
            assertNull(rs.getString("viewer"));
            assertEquals(NOW, rs.getTimestamp("event_at").toInstant());
            return rs.getObject("marker", UUID.class);
        });
        assertEquals(genesis.floorMarker(), store.withLock(named, position -> position).floorMarker());
        var before = store.withLock(alice, position -> position);
        assertEquals(0, before.replayFloor());
        assertNotNull(before.floorMarker());
        assertNotEquals(before.floorMarker(), marker);
        assertEquals(marker, before.highMarker());

        // Reject the next event at the database boundary, after inserting the message.
        jdbc.execute("alter table inbox_event add constraint reject_next check (seq < 2)");
        assertThrows(DataIntegrityViolationException.class, () -> store.insert(alice, VALUE, "verified", EXPIRES));
        jdbc.execute("alter table inbox_event drop constraint reject_next");
        assertEquals(before, store.withLock(alice, position -> position));
        assertEquals(3, jdbc.queryForObject("select count(*) from inbox_message", Integer.class));
        assertEquals(3, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));

        raceFirstDelivery(jdbc);
        assertConsistentHistory(jdbc);
    }

    static void assertConsistentHistory(JdbcTemplate jdbc) {
        int orphanEvents = jdbc.queryForObject("""
                select count(*) from inbox_event e left join inbox_message m using (realm, kind, name, message_id, seq)
                where m.created_at is null
                """, Integer.class);
        int orphanMessages = jdbc.queryForObject("""
                select count(*) from inbox_message m left join inbox_event e using (realm, kind, name, message_id, seq)
                where e.event_at is null
                """, Integer.class);
        assertEquals(0, orphanEvents);
        assertEquals(0, orphanMessages);
    }

    private static void raceFirstDelivery(JdbcTemplate jdbc) throws Exception {
        var ready = new CountDownLatch(2);
        var key = new InboxKey("one", PERSONAL, "bob");
        Callable<InboxReceipt> deliver = () -> {
            var replica = new InboxStore(jdbc, CLOCK);
            var tx = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
            return tx.execute(status -> {
                // Both connections must be checked out before either attempts first delivery.
                ready.countDown();
                try {
                    assertTrue(ready.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return replica.insert(key, VALUE, "verified", EXPIRES);
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(deliver);
            var second = pool.submit(deliver);
            assertNotEquals(first.get(15, TimeUnit.SECONDS).id(), second.get(15, TimeUnit.SECONDS).id());
        }
        var committedSequences = jdbc.queryForList(
                "select seq from inbox_event where name='bob' order by seq", Long.class);
        assertEquals(List.of(1L, 2L), committedSequences);
        assertEquals(2, jdbc.queryForObject("select high_water from inbox where name='bob'", Integer.class));
        assertEquals(2, jdbc.queryForObject(
                "select count(distinct marker) from inbox_event where name='bob'", Integer.class));
    }
}
