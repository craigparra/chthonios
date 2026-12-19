package org.chthonios.inbox.stream;

import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.inbox.service.InboxService;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.function.Consumer;

/** Reads an inbox's current messages in pages. */
@Component
public final class SnapshotReader {
    private final InboxStore store;
    private final InboxService service;
    private final Clock clock;
    private final int pageSize;

    /** Creates the reader. The page size must be from 1 to 500. */
    public SnapshotReader(InboxStore store, InboxService service, @Qualifier("inboxClock") Clock clock,
                          @Value("${chthonios.service.inbox.stream.snapshot-page-size:100}") int pageSize) {
        if (pageSize < 1 || pageSize > 500) throw new IllegalArgumentException("Invalid snapshot page size");
        this.store = store;
        this.service = service;
        this.clock = clock;
        this.pageSize = pageSize;
    }

    /** Passes each active message to the sink from one consistent position, and returns that position. */
    InboxStore.Position read(InboxKey key, String viewer, Consumer<InboxView> sink, Runnable checkAccess) {
        return store.snapshot(key, position -> {
            Long before = null;
            do {
                checkAccess.run();
                var page = service.list(key, viewer, before, pageSize);
                for (var view : page.messages()) {
                    if (view.message().expires().isAfter(clock.instant())) sink.accept(view);
                }
                // The byte budget may produce a short page with a continuation.
                before = page.nextBefore();
            } while (before != null);
            return position;
        });
    }
}
