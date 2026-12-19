package org.chthonios.iac.service.publication;

import org.chthonios.iac.model.core.DestinationRef;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** A generation covers one load. Invalidation and competing reads supersede every earlier load. */
@Component
public class PublicationDirectory {
    /** Tells which deployment connections are configured. */
    @FunctionalInterface
    public interface Connections {
        /** Returns whether a connection with this name is configured. */
        boolean isConfigured(String name);
    }

    private static final Logger log = LoggerFactory.getLogger(PublicationDirectory.class);
    private final PublicationSettings settings;
    private final PublicationRules rules;
    private final Connections connections;
    private final Callable<List<Resource>> read;
    private final LongSupplier nanoTime;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("publication-refresh").inheritInheritableThreadLocals(false).factory());
    private boolean running;
    private boolean queued;
    private long generation;
    private long started;
    private PublicationSnapshot current;
    private boolean active = true;

    /** Creates the directory, reading destinations and policies from the IAC database. */
    @Autowired
    public PublicationDirectory(PublicationSettings settings, PublicationRules rules, Optional<Connections> connections,
                                @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, DatabaseResourceRepository repository) {
        this(settings, rules, connections.orElse(name -> false), () -> read(jdbc, repository), System::nanoTime);
    }

    PublicationDirectory(PublicationSettings settings, PublicationRules rules, Connections connections,
                         Callable<List<Resource>> read, LongSupplier nanoTime) {
        this.settings = settings;
        this.rules = rules;
        this.connections = connections;
        this.read = read;
        this.nanoTime = nanoTime;
    }

    private static List<Resource> read(JdbcTemplate jdbc, DatabaseResourceRepository repository) throws Exception {
        // A single statement across all namespaces (including SQL '') avoids pagination and mixed revisions.
        // A refresh inside a writer's transaction must never install its uncommitted state.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Publication refresh requires committed state");
        }
        var rows = jdbc.queryForList("""
                select id, api_version, kind_val, namespace_val, name_val, labels, annotations, spec
                from resources where api_version = 'iac.chthonios.org/v1'
                and kind in ('resourcepublicationpolicy', 'resourcepublicationpolicybinding', 'cloudeventdestination')
                """);
        var resources = new ArrayList<Resource>(rows.size());
        for (var row : rows) resources.add(repository.mapRowToResource(row));
        return resources;
    }

    /** Discards the current snapshot. A refresh already running is ignored when it finishes. */
    public synchronized void invalidate() {
        generation++;
        current = null;
    }

    /** Drop immediately on the commit thread. Keep at most one follow-up read pending during a burst. */
    public synchronized void configurationChanged() {
        invalidate();
        if (running && !queued) {
            queued = true;
            worker.execute(() -> {
                synchronized (this) {
                    queued = false;
                }
                refresh();
            });
        }
    }

    /** Stops refreshing and discards the snapshot. */
    public synchronized void stop() {
        running = false;
        worker.shutdownNow();
        invalidate();
    }

    /** Starts or stops selecting destinations when this instance gains or loses leadership, then refreshes. */
    public void leadershipChanged(boolean leader) {
        synchronized (this) {
            if (worker.isShutdown()) return;
            running = true;
            active = leader;
            invalidate();
        }
        // Followers also need a fresh directory for explicit requests.
        refresh();
    }

    /**
     * Loads a new snapshot. A failed load leaves the directory without one, and a newer refresh replaces an older one.
     */
    public void refresh() {
        long ticket;
        long start;
        synchronized (this) {
            if (worker.isShutdown()) return;
            ticket = ++generation;
            start = nanoTime.getAsLong();
        }
        PublicationSnapshot loaded = null;
        try {
            loaded = new PublicationSnapshot(read.call(), rules, settings, connections);
        } catch (Exception failure) {
            log.warn("Publication refresh failed ({})", failure.getClass().getSimpleName());
        }
        synchronized (this) {
            if (ticket != generation) return;
            current = loaded;
            started = start;
        }
    }

    private boolean fresh() {
        return current != null && nanoTime.getAsLong() - started < settings.getMaxAge().toNanos();
    }

    /**
     * Returns the connection for a destination. Fails when the destination is unknown or the snapshot is out of date.
     */
    public synchronized String resolve(DestinationRef target) {
        String connection = target != null && fresh() ? current.resolve(target) : null;
        if (connection == null) throw new IllegalStateException("Publication destination unavailable");
        return connection;
    }

    /**
     * Returns the destinations and connections that policies select for a change. Returns none unless this instance is
     * active with a fresh snapshot.
     */
    public synchronized Map<DestinationRef, String> select(Resource resource, String verb) {
        if (!active || settings.getMode() == PublicationSettings.Mode.DISABLED || !fresh()) return Map.of();
        return current.select(resource, verb);
    }
}
