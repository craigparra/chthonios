package org.chthonios.user.spi;

import java.util.List;

/** A full read of one source for one realm. */
public record DirectoryScan(List<SourcePrincipal> principals, List<SourceGroup> groups) {
    /** Copies the people and groups. */
    public DirectoryScan {
        principals = List.copyOf(principals);
        groups = List.copyOf(groups);
    }

    @Override public String toString() { return "DirectoryScan"; }
}
