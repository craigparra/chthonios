package org.chthonios.inbox.stream;

import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.inbox.service.InboxService;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** The caller authorizes the exact inbox and viewer before entry and again before sending buffered data. */
@Component
public final class InboxFeed {
    /** Reports a cursor that is malformed or belongs to another inbox or viewer. */
    public static final class InvalidCursor extends RuntimeException {}
    /** Reports that events were removed, so the client must take a new snapshot. */
    public static final class ResetRequired extends RuntimeException {}
    /** Reports that streaming is not configured or that a cursor cannot be signed. */
    public static final class Unavailable extends RuntimeException {}

    /** An event for a viewer, with the message as it is now. */
    public record Change(String id, String type, UUID messageId, InboxView view) {
        @Override public String toString() { return "Change[type=" + type + "]"; }
    }

    /** Next includes skipped private positions. Only visible changes carry SSE event IDs. */
    public record Page(List<Change> changes, String next) {
        @Override public String toString() { return "Page[size=" + changes.size() + "]"; }
    }

    private final InboxStore store;
    private final InboxService service;
    private final InboxCursor cursor;
    private final SnapshotReader snapshots;
    private final Clock clock;

    /** Creates the feed over the inbox's stores. */
    public InboxFeed(InboxStore store, InboxService service, InboxCursor cursor, SnapshotReader snapshots,
                     @Qualifier("inboxClock") Clock clock) {
        this.store = store;
        this.service = service;
        this.cursor = cursor;
        this.snapshots = snapshots;
        this.clock = clock;
    }

    /** Fails when streaming is not configured. */
    public void requireAvailable() {
        cursor.requireAvailable();
    }

    /** Returns a cursor for the latest event. */
    public String current(InboxKey key, String viewer) {
        requireAvailable();
        return cursor.sign(key, viewer, store.current(key).highMarker());
    }

    /** Checks that a cursor can be replayed from. */
    public void validate(InboxKey key, String viewer, String after) {
        cursor.decode(after, key, viewer);
    }

    /** Sends every active message and returns a cursor for what follows. */
    public String snapshot(InboxKey key, String viewer, Consumer<InboxView> sink) {
        return snapshot(key, viewer, sink, () -> {});
    }

    /** Sends every active message, checking access before each page. Returns a cursor for what follows. */
    public String snapshot(InboxKey key, String viewer, Consumer<InboxView> sink, Runnable checkAccess) {
        requireAvailable();
        var position = snapshots.read(key, viewer, sink, checkAccess);
        // The snapshot transaction has closed. A concurrent prune must be visible here.
        String boundary = cursor.sign(key, viewer, position.highMarker());
        validate(key, viewer, boundary);
        return boundary;
    }

    /** Returns whether a message has not expired. */
    public boolean active(InboxView view) {
        return view.message().expires().isAfter(clock.instant());
    }

    /** Returns the events after a cursor. Fails when one of them has been removed. */
    public Page replay(InboxKey key, String viewer, String after, int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("Invalid replay page size");
        long sequence = cursor.decode(after, key, viewer);
        String next = after;
        var pending = new ArrayList<Pending>();
        for (var entry : store.after(key, viewer, sequence, limit)) {
            if (entry.sequence() != ++sequence) throw new ResetRequired();
            next = cursor.sign(key, viewer, entry.marker());
            if (entry.type() != null) {
                project(key, viewer, next, entry.type(), entry.messageId()).ifPresent(pending::add);
            }
        }
        // Catch pruning between lookup and poll, including a completely removed suffix.
        validate(key, viewer, after);
        var now = clock.instant();
        return new Page(pending.stream().filter(p -> p.expires().isAfter(now)).map(Pending::change).toList(), next);
    }

    /** Re-read the caller's current state at dispatch, including for a buffered dismissal with no body. */
    public Optional<Change> revalidate(InboxKey key, String viewer, Change change) {
        cursor.verify(change.id(), key, viewer);
        return project(key, viewer, change.id(), change.type(), change.messageId()).map(Pending::change);
    }

    private record Pending(Change change, Instant expires) {}

    private Optional<Pending> project(InboxKey key, String viewer, String id, String type, UUID messageId) {
        if ("message.expired".equals(type)) {
            return Optional.of(new Pending(new Change(id, type, messageId, null), Instant.MAX));
        }
        return service.get(key, viewer, messageId).flatMap(view -> {
            boolean dismissal = "message.dismissed".equals(type);
            if (!dismissal && view.dismissedAt() != null) return Optional.empty();
            var change = new Change(id, type, messageId, dismissal ? null : view);
            return Optional.of(new Pending(change, view.message().expires()));
        });
    }
}
