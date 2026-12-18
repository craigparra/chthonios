package org.chthonios.message.spi;

/** A JSON field, an optional header alias and its Java value type. */
public record Field(String name, String alias, Class<?> type) {
    public Field {
        if (name == null || name.isBlank() || alias != null && alias.isBlank() || type == null) {
            throw new IllegalArgumentException("Invalid message field declaration");
        }
    }
}
