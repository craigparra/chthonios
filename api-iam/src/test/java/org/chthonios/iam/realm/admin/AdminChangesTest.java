package org.chthonios.iam.realm.admin;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.oauth.Caller;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.user.DbSource;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminChangesTest {

    private static final String ADD = "insert into realm_group_members (realm, group_name, username_key) "
            + "values ('default', 'team', 'bob')";

    private final GroupService groups = new GroupService(Duration.ofMinutes(5), 1000);
    private HikariDataSource database;
    private JdbcTemplate jdbc;
    private Realm realm;
    private Caller admin;
    private CapturedLog log;

    @BeforeEach
    void setUp() {
        database = IamTestDatabase.migrated();
        jdbc = new JdbcTemplate(database);
        DbSource db = new DbSource(jdbc, "default");
        realm = new Realm("default", "http://localhost/realms/default", "RS256", PasswordForToken.EVERYONE,
                new UserChain(List.of(db)), List.of(db));
        admin = new Caller(realm, "head", false, Set.of(), Set.of(), null, null, null);
        log = new CapturedLog(AdminChanges.class);
    }

    @AfterEach
    void close() {
        log.close();
        database.close();
    }

    @Test
    void groupsReadJustBeforeTheCommitAreForgotten() {
        JdbcTemplate reading = new JdbcTemplate(new BeforeCommit(database,
                () -> assertEquals(Set.of(), groups.groups(realm, "bob"))));
        new AdminChanges(reading, groups).change(admin, "test", "team", () -> reading.update(ADD));
        assertEquals(Set.of("team"), groups.groups(realm, "bob"));
    }

    @Test
    void aChangeThatLosesARaceStartsAgain() {
        AtomicInteger runs = new AtomicInteger();
        int added = new AdminChanges(jdbc, groups).change(admin, "test", "team", () -> {
            if (jdbc.queryForObject("select count(*) from realm_group_members", Integer.class) > 0) {
                return 0;
            }
            if (runs.incrementAndGet() == 1) {
                elsewhere(ADD);
            }
            return jdbc.update(ADD);
        });
        assertEquals(0, added);
        assertEquals(1, runs.get());
        assertEquals(List.of("test 'team' in realm 'default' by 'head'"), log.all());
    }

    @Test
    void aChangeThatKeepsLosingIsAnOutageAndChangesNothing() {
        assertThrows(SourceUnavailableException.class, () -> new AdminChanges(jdbc, groups).change(admin, "test",
                "team", () -> {
                    jdbc.update(ADD);
                    throw new DuplicateKeyException("again");
                }));
        assertEquals(0, jdbc.queryForObject("select count(*) from realm_group_members", Integer.class));
        assertEquals(List.of(), log.all());
    }

    private void elsewhere(String sql) {
        try (Connection connection = database.getConnection()) {
            connection.createStatement().executeUpdate(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Runs something each time a transaction is about to commit. */
    private static final class BeforeCommit extends DelegatingDataSource {

        private final Runnable before;

        private BeforeCommit(HikariDataSource target, Runnable before) {
            super(target);
            this.before = before;
        }

        @Override
        public Connection getConnection() throws SQLException {
            Connection connection = super.getConnection();
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("commit")) {
                            before.run();
                        }
                        try {
                            return method.invoke(connection, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }
}
