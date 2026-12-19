package org.chthonios.user.spi;

import java.util.Objects;
import java.util.Set;

/** A named group. Members are the subjects of all transitive members. */
public record SourceGroup(String name, String mail, Set<String> members) {
    /** Requires a name and copies the members. */
    public SourceGroup {
        Objects.requireNonNull(name, "name");
        members = Set.copyOf(members);
    }

    @Override public String toString() { return "SourceGroup"; }
}
