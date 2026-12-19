package org.chthonios.message.provider.teams;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Personal-chat conversation IDs by user, in process: at most {@code capacity} entries, least recently used first
 * out, each kept for {@code ttl}. Thread-safe. Keys and values are personal identifiers and are never logged.
 */
final class ChatCache {
    private record Cached(String value, long expires) {}

    private final long ttl;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Cached> entries;

    ChatCache(int capacity, Duration ttl, LongSupplier clock) {
        if (capacity < 1 || ttl.isNegative() || ttl.isZero()) throw new IllegalArgumentException("Invalid chat cache");
        this.ttl = ttl.toNanos();
        this.clock = clock;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                return size() > capacity;
            }
        };
    }

    /** Returns a cached chat, or null when it is missing or has expired. */
    synchronized String get(String key) {
        var entry = entries.get(key);
        if (entry == null) return null;
        if (clock.getAsLong() - entry.expires() >= 0) {
            entries.remove(key);
            return null;
        }
        return entry.value();
    }

    /** Caches a chat for a limited time. */
    synchronized void put(String key, String value) {
        entries.put(key, new Cached(value, clock.getAsLong() + ttl));
    }

    /** Remove the entry only while it still holds {@code value}, so a newer conversation is kept. */
    synchronized void evict(String key, String value) {
        var entry = entries.get(key);
        if (entry != null && entry.value().equals(value)) entries.remove(key);
    }

    @Override public String toString() { return "ChatCache"; }
}
