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

    private record Stream(UUID generation, long watermark, long cursor, boolean scanned, int originals) {}
    record Batch(List<Change> changes) {}

    void append(List<Change> changes) {
        if (changes.isEmpty()) return;
        var streams = jdbc.query("""
                select i.building_generation,c.watermark,c.capture_cursor,c.scanned,c.original_count
                from scope_checkpoint c join scope_instance i on i.building_generation=c.generation limit ?
                """, (rs, i) -> new Stream(rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3),
                rs.getBoolean(4), rs.getInt(5)), limits.getFanOut() + 1L);
        require(streams.size() <= limits.getFanOut(), "Too many scope captures");
        if (streams.isEmpty()) return;
        boolean overflow = (long) changes.size() * streams.size() > limits.getCapture();
        var data = overflow ? null : JSON.writeValueAsString(new Batch(changes));
        for (var stream : streams) {
            UUID id = stream.generation();
            if (overflow || stream.watermark() - stream.cursor() >= limits.getRetention()) {
                fail(jdbc, id);
                continue;
            }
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
                fail(jdbc, id);
                continue;
            }
            jdbc.update("insert into scope_capture values(?,?,?)", id, stream.watermark() + 1, data);
        }
    }

    private int remember(UUID generation, String id, Image before) {
        if (!jdbc.queryForList("select 1 from scope_original where generation=? and resource_id=?",
                generation, id).isEmpty()) return 0;
        return jdbc.update("""
                insert into scope_original(generation,resource_id,image_data)
                select generation,?,? from scope_checkpoint where generation=? and (scan_cursor is null or scan_cursor<?)
                """, id, before == null ? null : JSON.writeValueAsString(before), generation, id);
    }

    static void retire(JdbcTemplate jdbc, UUID generation) {
        if (generation == null) return;
        jdbc.update("""
                insert into scope_retired select generation from scope_shadow where owner_generation=?
                """, generation);
        jdbc.update("delete from scope_shadow where owner_generation=?", generation);
        jdbc.update("delete from scope_checkpoint where generation=?", generation);
    }

    static void fail(JdbcTemplate jdbc, UUID generation) {
        if (jdbc.update("""
                update scope_instance set building_generation=null,recovery_state='Failed',
                failures=failures+1,check_at=? where building_generation=?
                """, System.currentTimeMillis() + 1000, generation) != 0) retire(jdbc, generation);
    }
}
