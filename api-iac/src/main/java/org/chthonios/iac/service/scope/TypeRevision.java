package org.chthonios.iac.service.scope;

import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The lists that every write needs, each with a revision in the database. A change to a list raises its revision in the
 * same transaction, so an operation can tell whether a list loaded by an earlier one is still current.
 */
public enum TypeRevision {
    SCHEMAS("ResourceSchema"),
    KINDS("CustomResourceDefinition"),
    ALIASES("Aliases");

    private final String kind;

    TypeRevision(String kind) { this.kind = kind; }

    /** Returns the list that holds a kind, ignoring case, or empty if none does. */
    public static Optional<TypeRevision> of(String apiVersion, String kind) {
        if (!"iac.chthonios.org/v1".equalsIgnoreCase(apiVersion)) return Optional.empty();
        for (var list : values()) if (list.kind.equalsIgnoreCase(kind)) return Optional.of(list);
        return Optional.empty();
    }

    private String key() { return name().toLowerCase(Locale.ROOT); }

    /** Returns the revision that the current transaction sees. */
    public long read(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select revision from type_revision where list=?", Long.class, key());
    }

    /** Raises the revision. Call it in the transaction that changes the list. */
    void raise(JdbcTemplate jdbc) {
        if (jdbc.update("update type_revision set revision=revision+1 where list=?", key()) != 1)
            throw new IllegalStateException("Missing type revision " + key());
    }
}
