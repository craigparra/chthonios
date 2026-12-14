package org.chthonios.iam.realm.browser;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.browser.AttemptStore.Attempt;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class AttemptStoreTest {

    private static final BrowserSecrets KEYS = new BrowserSecrets("test passphrase");
    private final HikariDataSource db = IamTestDatabase.migrated();
    private final JdbcTemplate jdbc = new JdbcTemplate(db);

    @AfterEach
    void close() {
        db.close();
    }

    private AttemptStore at(long seconds) {
        return new AttemptStore(jdbc, Clock.fixed(Instant.ofEpochSecond(seconds), ZoneOffset.UTC), KEYS);
    }

    private Attempt tab(String path, String binding) {
        return new Attempt("default", "client", "app", "https://issuer", "private-nonce", "private-verifier",
                "https://callback", path, binding);
    }

    @Test
    void reversedTabsRequireTheirOwnBindingAcrossRestarts() {
        String first = at(0).save(tab("/one", "first-cookie"));
        String second = at(1).save(tab("/two", "second-cookie"));
        assertEquals(32, Base64.getUrlDecoder().decode(first).length);
        assertTrue(at(2).consume(first, "second-cookie").isEmpty());
        assertEquals("/two", at(2).consume(second, "second-cookie").orElseThrow().localPath());
        var row = jdbc.queryForMap("select * from browser_attempts");
        for (String secret : new String[]{first, "first-cookie", "private-nonce", "private-verifier", "/one"}) {
            assertFalse(row.toString().contains(secret));
        }
        var restarted = new AttemptStore(jdbc, Clock.fixed(Instant.ofEpochSecond(299), ZoneOffset.UTC),
                new BrowserSecrets("test passphrase"));
        var result = restarted.consume(first, "first-cookie").orElseThrow();
        assertEquals("/one", result.localPath());
        assertEquals("private-verifier", result.verifier());
        assertEquals(Instant.ofEpochSecond(300), result.expiresAt());
        assertFalse(result.toString().contains("private"));
        assertTrue(at(299).consume(first, "first-cookie").isEmpty());
    }

    @Test
    void expiryIsExclusiveAndCleanupLeavesLiveTabs() {
        String first = at(0).save(tab("/one", "cookie"));
        String second = at(1).save(tab("/two", "cookie"));
        assertTrue(at(300).consume(first, "cookie").isEmpty());
        assertEquals(1, at(300).cleanup());
        assertTrue(at(300).consume(second, "cookie").isPresent());
    }

    @Test
    void ciphertextCannotBeSubstitutedBetweenTabs() {
        String first = at(0).save(tab("/one", "cookie"));
        String second = at(1).save(tab("/two", "cookie"));
        jdbc.update("update browser_attempts set payload = (select payload from browser_attempts where state_digest=?) "
                + "where state_digest=?", BrowserSecrets.digest(second), BrowserSecrets.digest(first));
        assertTrue(at(2).consume(first, "cookie").isEmpty());
    }

    @Test
    void concurrentConsumesAcrossTwoStores() throws Exception {
        String state = at(0).save(tab("/one", "cookie"));
        var barrier = new CyclicBarrier(2);
        Callable<Integer> consume = () -> {
            var store = at(1);
            barrier.await();
            return store.consume(state, "cookie").isPresent() ? 1 : 0;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(consume);
            var second = pool.submit(consume);
            assertEquals(1, first.get() + second.get());
        }
    }
}
