package org.chthonios.user.store;

import org.chthonios.user.directory.DirectoryMerger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;

/**
 * One versioned preference document per person. Subjects compare as the directory compares them. Writes are
 * optimistic: the caller names the version it read, and 0 means it read nothing. The document is never put in an
 * exception or a log.
 */
@Component
public class PreferenceStore {
    private static final int ATTEMPTS = 3;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** What is stored for a subject: the writer's anchor, the version, and the document. */
    public record Stored(String anchor, long version, JsonNode document) {
    }

    private record Row(String anchor, long version) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean postgres;

    public PreferenceStore(@Qualifier("userJdbcTemplate") JdbcTemplate jdbc, @Qualifier("userClock") Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())));
    }

    public Optional<Stored> read(String realm, String subject) {
        return jdbc.query("select anchor, version, document from user_preferences where realm = ? and subject_key = ?",
                (rs, row) -> new Stored(rs.getString("anchor"), rs.getLong("version"),
                        JSON.readTree(rs.getString("document"))), realm, key(subject)).stream().findFirst();
    }

    /**
     * Store the document and return its new version. Version 0 creates the row, or replaces one written under a
     * different anchor (an earlier person's); it conflicts with a row under the same anchor. Any other version must
     * be the stored one under the same anchor. Otherwise throws {@link VersionConflictException}.
     */
    public long write(String realm, String subject, String anchor, long expectedVersion, JsonNode document) {
        String text = JSON.writeValueAsString(document);
        Timestamp now = Timestamp.from(clock.instant());
        if (expectedVersion != 0) {
            return update(realm, subject, anchor, expectedVersion, text, now);
        }
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            var stored = current(realm, subject);
            if (stored.isEmpty()) {
                if (insert(realm, subject, anchor, text, now)) return 1;
            } else if (stored.get().anchor().equals(anchor)) {
                throw new VersionConflictException();
            } else if (replace(realm, subject, stored.get(), anchor, text, now)) {
                return 1;
            }
            // Another writer got in between the read and the write; look again.
        }
        throw new VersionConflictException();
    }

    private long update(String realm, String subject, String anchor, long expected, String text, Timestamp now) {
        int updated = jdbc.update("""
                update user_preferences set subject = ?, version = ?, document = ?, updated_at = ?
                where realm = ? and subject_key = ? and anchor = ? and version = ?
                """, subject, expected + 1, text, now, realm, key(subject), anchor, expected);
        if (updated == 0) throw new VersionConflictException();
        return expected + 1;
    }

    private boolean replace(String realm, String subject, Row seen, String anchor, String text, Timestamp now) {
        return jdbc.update("""
                update user_preferences set subject = ?, anchor = ?, version = 1, document = ?, updated_at = ?
                where realm = ? and subject_key = ? and anchor = ? and version = ?
                """, subject, anchor, text, now, realm, key(subject), seen.anchor(), seen.version()) > 0;
    }

    private boolean insert(String realm, String subject, String anchor, String text, Timestamp now) {
        try {
            // PostgreSQL logs a unique violation; on conflict do nothing keeps the server log quiet.
            return jdbc.update("insert into user_preferences (realm, subject, subject_key, anchor, version, document,"
                            + " updated_at) values (?, ?, ?, ?, 1, ?, ?)" + (postgres ? " on conflict do nothing" : ""),
                    realm, subject, key(subject), anchor, text, now) > 0;
        } catch (DuplicateKeyException raced) {
            return false;
        }
    }

    private Optional<Row> current(String realm, String subject) {
        return jdbc.query("select anchor, version from user_preferences where realm = ? and subject_key = ?",
                (rs, row) -> new Row(rs.getString("anchor"), rs.getLong("version")), realm, key(subject))
                .stream().findFirst();
    }

    public boolean delete(String realm, String subject) {
        return jdbc.update("delete from user_preferences where realm = ? and subject_key = ?", realm, key(subject)) > 0;
    }

    private static String key(String subject) {
        return DirectoryMerger.key(subject);
    }
}
