package org.chthonios.user.store;

import org.chthonios.user.conf.UserDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GroupLinkStoreTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    @Test
    void groupLinks() throws Exception {
        verifyStore(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    }

    private static GroupLinkRecord link(String realm, String group, String instance, String target) {
        return new GroupLinkRecord(realm, group, instance, target, "admin", NOW);
    }

    static void verifyStore(DataSource ds) throws Exception {
        new UserDatabase().userFlyway(ds);
        var store = new GroupLinkStore(new JdbcTemplate(ds));

        var ops = link("default", "Ops", "slack", "C1");
        assertEquals(ops, store.put(ops));
        var chat = link("default", "Ops", "teams", "T1");
        store.put(chat);
        assertEquals(List.of(ops, chat), store.find("default", "ops"));

        // Replace, whatever the capitals.
        var moved = link("default", "OPS", "slack", "C2");
        store.put(moved);
        assertEquals(List.of("C2", "T1"), store.find("default", "Ops").stream().map(GroupLinkRecord::target).toList());
        assertEquals("OPS", store.find("default", "Ops").getFirst().group());

        // Confined to the realm and the group.
        assertTrue(store.find("other", "Ops").isEmpty());
        assertTrue(store.find("default", "Dev").isEmpty());
        store.put(link("other", "Ops", "slack", "C9"));

        assertTrue(store.remove("default", "ops", "slack"));
        assertFalse(store.remove("default", "ops", "slack"));
        assertEquals(List.of(chat), store.find("default", "Ops"));
        assertEquals(1, store.find("other", "Ops").size());
        assertFalse(chat.toString().contains("T1"));

        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CountDownLatch(1);
            var futures = List.of("A", "B").stream().map(t -> pool.submit(() -> {
                gate.await();
                return store.put(link("default", "Race", "slack", t));
            })).toList();
            gate.countDown();
            for (var f : futures) f.get(20, TimeUnit.SECONDS);
            assertEquals(1, store.find("default", "Race").size());
        } finally {
            pool.shutdownNow();
        }
    }
}
