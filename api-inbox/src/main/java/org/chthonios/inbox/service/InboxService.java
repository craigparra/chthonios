package org.chthonios.inbox.service;

import org.chthonios.core.model.inbox.InboxPage;
import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxRetention;
import org.chthonios.inbox.store.InboxStore;
import org.chthonios.inbox.store.Interactions;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/** Callers supply the authorized key and authenticated viewer or service identity. */
@Service
public class InboxService {
    /** What a caller can do with a message. */
    public enum Action { DELIVER, READ, SEEN, DISMISS, RESTORE, ACKNOWLEDGE }

    private final InboxStore store;
    private final Interactions interactions;
    private final InboxRetention.Policy policy;

    /** Creates the service over its stores and retention policy. */
    public InboxService(InboxStore store, Interactions interactions, InboxRetention.Policy policy) {
        this.store = store;
        this.interactions = interactions;
        this.policy = policy;
    }

    /** Delivers a notification and returns its receipt. Delivering it again creates another message. */
    public InboxReceipt deliver(InboxKey key, Notification message, String source) {
        requireIdentity(source);
        return store.deliver(key, message, source, policy.messages(key));
    }

    /** Participates in the caller's transaction when paging a consistent snapshot. */
    public InboxPage list(InboxKey key, String viewer, Long before, int limit) {
        requireIdentity(viewer);
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("Invalid inbox page size");
        return interactions.list(key, viewer, before, limit);
    }

    /** Returns a message as one viewer sees it. */
    public Optional<InboxView> get(InboxKey key, String viewer, UUID id) {
        requireIdentity(viewer);
        return interactions.get(key, viewer, id);
    }

    /** Missing, inaccessible and expired IDs all raise NoSuchElementException. */
    public InboxView act(InboxKey key, String viewer, UUID id, Action action) {
        requireIdentity(viewer);
        if (action == null || action == Action.READ || action == Action.DELIVER) {
            throw new IllegalArgumentException("Invalid interaction");
        }
        return interactions.act(key, viewer, id, action);
    }

    private static void requireIdentity(String identity) {
        if (identity == null || identity.isBlank()) throw new IllegalArgumentException("Missing identity");
    }
}
