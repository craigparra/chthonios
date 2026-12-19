package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** The configuration fence is the enclosing IAC partition lock. A registration
 * gets its own ordered stream so retiring one cursor never truncates another. */
final class ChangeCapture {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final JdbcTemplate jdbc;
    private final ScopeLimits limits;

    ChangeCapture(JdbcTemplate jdbc, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.limits = limits;
    }

    /** Why building a scope's contents failed. */
    enum Failure { RETENTION, REPLAY, ACTIVATION, BUDGET }
    private record Stream(UUID generation, long watermark, long cursor, boolean scanned, int originals) {}
    /** A group of changes captured together. */
    record Batch(List<Change> changes) {}

    /** Records changes for every scope being built, so that the build can catch up. */
    void append(List<Change> changes) {
        if (changes.isEmpty()) return;
        var streams = jdbc.query("""
                select i.building_generation,c.watermark,c.capture_cursor,c.scanned,c.original_count
                from scope_checkpoint c join scope_instance i on i.building_generation=c.generation limit ?
                """, (rs, i) -> new Stream(rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3),
                rs.getBoolean(4), rs.getInt(5)), limits.getFanOut() + 1L);
        require(streams.size() <= limits.getFanOut(), "Too many scope captures");
        if (streams.isEmpty()) return;
        // Root pins already include every transitive direct-selection partition.
        // Index the bounded subscriptions once. No database call per input row.
        var subscriptions = new HashMap<String, Set<Stream>>();
        for (var stream : streams) {
            for (var key : partitions(stream.generation())) {
                subscriptions.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(stream);
            }
        }
        var pending = new LinkedHashMap<Stream, List<Change>>();
        var overflow = new HashSet<Stream>();
        int remaining = limits.getCapture();
        for (var change : changes) {
            var affected = new LinkedHashSet<Stream>();
            for (var side : List.of(change.before(), change.after())) {
                side.map(Image::address).map(ScopeMaintenance::partition)
                        .ifPresent(key -> affected.addAll(subscriptions.getOrDefault(key, Set.of())));
            }
            for (var stream : affected) {
                if (overflow.contains(stream)) continue;
                var batch = pending.computeIfAbsent(stream, ignored -> new ArrayList<>());
                if (remaining == 0 || stream.watermark() - stream.cursor() >= limits.getRetention()) {
                    remaining += batch.size();
                    pending.remove(stream);
                    overflow.add(stream);
                } else {
                    batch.add(change);
                    remaining--;
                }
            }
        }
        overflow.forEach(stream -> fail(jdbc, stream.generation(), Failure.RETENTION));
        pending.forEach(this::append);
    }

    /** Returns the partition keys that a generation depends on. */
    Set<String> partitions(UUID generation) {
        var keys = jdbc.queryForList("""
                select fence_key from scope_partition where generation=? and fence_key<>'partition:all' limit ?
                """, String.class, generation, limits.getWork() + 1L);
        require(keys.size() <= limits.getWork(), "Scope partition limit");
        return Set.copyOf(keys);
    }

    private void append(Stream stream, List<Change> changes) {
        UUID id = stream.generation();
        int count = stream.originals();
        if (!stream.scanned()) {
            // Preserve the first image across the entire transaction, including
            // insert/delete pairs, ID replacements and both sides of a move.
            for (var change : changes) {
                if (change.before().isPresent()) {
                    var old = change.before().get();
                    count += remember(id, old.id(), old);
                }
                if (change.after().isPresent()) count += remember(id, change.after().get().id(), null);
            }
        }
        if (count > limits.getRetention() || jdbc.update("""
                update scope_checkpoint set watermark=watermark+1,original_count=? where generation=?
                """, count, id) != 1) {
            fail(jdbc, id, Failure.RETENTION);
            return;
        }
        jdbc.update("insert into scope_capture values(?,?,?)", id, stream.watermark() + 1,
                JSON.writeValueAsString(new Batch(changes)));
    }

    private int remember(UUID generation, String id, Image before) {
        if (!jdbc.queryForList("select 1 from scope_original where generation=? and resource_id=?",
                generation, id).isEmpty()) return 0;
        return jdbc.update("""
                insert into scope_original(generation,resource_id,image_data)
                select generation,?,? from scope_checkpoint where generation=? and (scan_cursor is null or scan_cursor<?)
                """, id, before == null ? null : JSON.writeValueAsString(before), generation, id);
    }

    /** Retires a generation and removes its build state. */
    static void retire(JdbcTemplate jdbc, UUID generation) {
        if (generation == null) return;
        jdbc.update("""
                insert into scope_retired select generation from scope_shadow where owner_generation=?
                """, generation);
        jdbc.update("delete from scope_shadow where owner_generation=?", generation);
        jdbc.update("delete from scope_checkpoint where generation=?", generation);
    }

    /** Marks a build as failed, schedules another attempt and retires its generation. */
    static void fail(JdbcTemplate jdbc, UUID generation, Failure reason) {
        if (jdbc.update("""
                update scope_instance set building_generation=null,recovery_state='Failed',
                failures=failures+1,check_at=?,failure_reason=? where building_generation=?
                """, System.currentTimeMillis() + 1000, reason.name(), generation) != 0) retire(jdbc, generation);
    }
}
