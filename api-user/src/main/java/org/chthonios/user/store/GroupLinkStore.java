package org.chthonios.user.store;

import org.chthonios.user.directory.DirectoryMerger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;

/** Group delivery channels, one per group and link instance. Groups compare as the directory compares them. */
@Component
public class GroupLinkStore {
    private static final int ATTEMPTS = 3;
    private static final RowMapper<GroupLinkRecord> ROWS = (rs, row) -> new GroupLinkRecord(
            rs.getString("realm"), rs.getString("group_name"), rs.getString("instance"), rs.getString("target"),
            rs.getString("asserted_by"), rs.getTimestamp("asserted_at").toInstant());

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    /** Creates the store, detecting whether the database is PostgreSQL. */
    public GroupLinkStore(@Qualifier("userJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())));
    }

    /** Set the group's channel on the instance, replacing any earlier one. */
    public GroupLinkRecord put(GroupLinkRecord record) {
        String key = DirectoryMerger.key(record.group());
        for (int attempt = 1; ; attempt++) {
            int updated = jdbc.update("""
                    update user_group_links set group_name = ?, target = ?, asserted_by = ?, asserted_at = ?
                    where realm = ? and group_key = ? and instance = ?
                    """, record.group(), record.target(), record.assertedBy(), Timestamp.from(record.assertedAt()),
                    record.realm(), key, record.instance());
            if (updated > 0) return record;
            try {
                int inserted = jdbc.update("insert into user_group_links (realm, group_name, group_key, instance,"
                                + " target, asserted_by, asserted_at) values (?, ?, ?, ?, ?, ?, ?)"
                                + (postgres ? " on conflict do nothing" : ""),
                        record.realm(), record.group(), key, record.instance(), record.target(), record.assertedBy(),
                        Timestamp.from(record.assertedAt()));
                if (inserted > 0) return record;
            } catch (DuplicateKeyException raced) {
                // The winner's row is there now; update it on the next pass.
            }
            if (attempt == ATTEMPTS) throw new IllegalStateException("Group link write contended");
        }
    }

    /** Removes a group's channel. Returns whether it existed. */
    public boolean remove(String realm, String group, String instance) {
        return jdbc.update("delete from user_group_links where realm = ? and group_key = ? and instance = ?",
                realm, DirectoryMerger.key(group), instance) > 0;
    }

    /** Returns a group's channels, by provider instance. */
    public List<GroupLinkRecord> find(String realm, String group) {
        return jdbc.query("select realm, group_name, instance, target, asserted_by, asserted_at"
                        + " from user_group_links where realm = ? and group_key = ? order by instance",
                ROWS, realm, DirectoryMerger.key(group));
    }
}
