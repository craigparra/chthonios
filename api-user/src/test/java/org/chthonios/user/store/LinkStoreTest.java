package org.chthonios.user.store;

import org.chthonios.user.conf.UserDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class LinkStoreTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    @Test
    void uniqueAndAudited() throws Exception {
        verifyStore(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    }

    private static LinkRecord link(String subject, String externalId) {
        return new LinkRecord("default", subject, subject + "-anchor", "gitlab", externalId, "oauth", "verified",
                NOW, subject, null);
    }

    static void verifyStore(DataSource ds) throws Exception {
        new UserDatabase().userFlyway(ds);
        var jdbc = new JdbcTemplate(ds);
        var store = new LinkStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

        var alice101 = link("alice", "101");
        assertEquals(alice101, store.put(alice101, "admin"));
        assertThrows(LinkConflictException.class, () -> store.put(link("bob", "101"), "admin"));
        assertEquals("alice", store.holder("default", "gitlab", "101").orElseThrow().subject());
        assertEquals(List.of(alice101), store.find("default", "alice"));
        assertEquals(alice101, store.find("default", "alice", "gitlab").orElseThrow());

        assertTrue(store.status("default", "alice", "gitlab", "revoked", "admin"));
        assertFalse(store.status("default", "nobody", "gitlab", "revoked", "admin"));
        var bob101 = link("bob", "101");
        assertEquals(bob101, store.put(bob101, "admin"));
        assertEquals("bob", store.holder("default", "gitlab", "101").orElseThrow().subject());
        assertTrue(store.find("default", "alice").isEmpty());

        // A suspended link still holds its external ID.
        assertTrue(store.status("default", "bob", "gitlab", "suspended", "admin"));
        assertThrows(LinkConflictException.class, () -> store.put(link("erin", "101"), "admin"));
        assertEquals("bob", store.holder("default", "gitlab", "101").orElseThrow().subject());
        assertTrue(store.status("default", "bob", "gitlab", "verified", "admin"));
        assertThrows(IllegalArgumentException.class, () -> store.status("default", "bob", "gitlab", "revoke", "admin"));
        assertThrows(IllegalArgumentException.class, () ->
                store.put(new LinkRecord("default", "frank", "a", "gitlab", "303", "oauth", "pending", NOW, null, null),
                        "x"));
        var oauth = new LinkRecord("default", "gina", "gina-anchor", "github", "404", "oauth", "verified", NOW, null,
                null);
        store.put(oauth, "gina");
        assertEquals(oauth, store.find("default", "gina", "github").orElseThrow());
        store.remove("default", "gina", "github", "gina");

        // An ID no provider issues is refused before it reaches an index.
        for (String huge : List.of("x".repeat(256), "x".repeat(64 * 1024))) {
            assertThrows(IllegalArgumentException.class, () -> store.put(link("jack", huge), "admin"));
        }
        assertTrue(store.find("default", "jack").isEmpty());

        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CountDownLatch(1);
            List<Future<Object>> race = new ArrayList<>();
            for (var who : List.of("carol", "dave")) {
                race.add(pool.submit(() -> {
                    gate.await();
                    try {
                        return store.put(link(who, "202"), who);
                    } catch (LinkConflictException lost) {
                        return lost;
                    }
                }));
            }
            gate.countDown();
            int winners = 0, losers = 0;
            for (var f : race) {
                var outcome = f.get(20, TimeUnit.SECONDS);
                if (outcome instanceof LinkRecord) winners++;
                else if (outcome instanceof LinkConflictException) losers++;
            }
            assertEquals(1, winners);
            assertEquals(1, losers);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(List.of("put", "revoke", "released", "replace", "suspend", "verified", "put", "remove", "put"),
                store.events("default").stream().map(LinkEvent::action).toList());
        // The previous holder's trail records that its revoked row went, by digest only.
        var released = store.events("default").get(2);
        assertEquals("alice", released.subject());
        assertEquals("gitlab", released.instance());
        assertEquals("admin", released.actor());
        assertEquals(store.events("default").getFirst().externalDigest(), released.externalDigest());
        assertEquals("bob", store.events("default").get(3).subject());
        var digest = store.events("default").getFirst().externalDigest();
        assertEquals(64, digest.length());
        assertFalse(eventsText(jdbc).contains("101"));
        assertFalse(eventsText(jdbc).contains("202"));

        assertTrue(store.remove("default", "bob", "gitlab", "admin"));
        assertFalse(store.remove("default", "bob", "gitlab", "admin"));
        assertEquals("remove", store.events("default").getLast().action());

        // One person may own many accounts: owner links do not hold the person's subject exclusively.
        var build = owner("svc-build");
        var deploy = owner("svc-deploy");
        assertEquals(build, store.put(build, "admin"));
        assertEquals(deploy, store.put(deploy, "admin"));
        assertEquals(build, store.find("default", "svc-build", "owner").orElseThrow());
        assertTrue(store.holder("default", "owner", "alice").isEmpty());

        // A conditional suspension happens once, and only while the link is as the reader saw it.
        assertFalse(store.suspendVerified(new LinkRecord("default", "svc-build", "svc-build-anchor", "owner", "alice",
                "admin", "verified", NOW, "admin", "corp:other"), "guard"));
        assertTrue(store.suspendVerified(build, "guard"));
        assertFalse(store.suspendVerified(build, "guard"));
        assertEquals("suspended", store.find("default", "svc-build", "owner").orElseThrow().status());
        var plain = link("hank", "505");
        store.put(plain, "admin");
        assertTrue(store.suspendVerified(plain, "guard"));
        assertEquals("suspended", store.find("default", "hank", "gitlab").orElseThrow().status());

        // Subjects compare case-insensitively; the row keeps the latest spelling.
        var ivy = new LinkRecord("default", "Ivy", "ivy-anchor", "gitlab", "606", "admin", "verified", NOW, "admin",
                null);
        store.put(ivy, "admin");
        assertEquals(ivy, store.find("default", "IVY", "gitlab").orElseThrow());
        assertEquals(List.of(ivy), store.find("default", "ivy"));
        var respelled = new LinkRecord("default", "iVY", "ivy-anchor", "gitlab", "606", "admin", "verified", NOW,
                "admin", null);
        assertEquals(respelled, store.put(respelled, "admin"));
        assertEquals(List.of(respelled), store.find("default", "Ivy"));
        assertTrue(store.suspendVerified(ivy, "guard"));
        assertTrue(store.status("default", "ivy", "gitlab", "revoked", "admin"));
        assertTrue(store.remove("default", "IVY", "gitlab", "admin"));
        assertTrue(store.find("default", "ivy").isEmpty());
        // Owner links held by differently-cased spellings of one subject are still one row.
        store.put(new LinkRecord("default", "SVC-BUILD", "svc-build-anchor", "owner", "alice", "admin", "verified",
                NOW, "admin", "corp:alice-anchor"), "admin");
        assertEquals("SVC-BUILD", store.find("default", "svc-build", "owner").orElseThrow().subject());
    }

    private static LinkRecord owner(String subject) {
        return new LinkRecord("default", subject, subject + "-anchor", "owner", "alice", "admin", "verified", NOW,
                "admin", "corp:alice-anchor");
    }

    static String eventsText(JdbcTemplate jdbc) {
        return String.join("|", jdbc.query("select realm, subject, instance, action, actor, external_digest from user_link_events", (rs, row) -> {
            var all = new StringBuilder();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) all.append(rs.getString(i)).append(',');
            return all.toString();
        }));
    }
}
