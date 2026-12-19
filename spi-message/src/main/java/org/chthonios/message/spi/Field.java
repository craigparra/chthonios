package org.chthonios.message.spi;

/** A JSON field, an optional header alias and its Java value type. */
public record Field(String name, String alias, Class<?> type) {
    /** Requires a name and type. An alias cannot be blank. */
    public Field {
        if (name == null || name.isBlank() || alias != null && alias.isBlank() || type == null) {
            throw new IllegalArgumentException("Invalid message field declaration");
        }
    }
}
