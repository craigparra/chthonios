package org.chthonios.iam.realm.key;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

/** Counts the connections one instance takes, and lets a test hold or refuse each of them. */
final class HookedDataSource extends DelegatingDataSource {

    interface Hook {
        void before(int connection) throws Exception;
    }

    private final AtomicInteger connections = new AtomicInteger();
    private volatile Hook hook = connection -> { };

    HookedDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        try {
            hook.before(connections.incrementAndGet());
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new SQLException(e);
        }
        return super.getConnection();
    }

    /** Starts the count again and calls the hook with 1 for the next connection. */
    void hook(Hook next) {
        connections.set(0);
        hook = next;
    }

    void down() {
        hook(connection -> {
            throw new SQLException("down");
        });
    }

    void up() {
        hook(connection -> { });
    }

    int connections() {
        return connections.get();
    }
}
