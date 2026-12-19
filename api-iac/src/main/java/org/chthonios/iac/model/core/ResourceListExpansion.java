package org.chthonios.iac.model.core;

import org.chthonios.core.lang.BadRequestException;

/** A named same-kind relationship and the number of steps to follow from the seed list. */
public record ResourceListExpansion(String name, int depth) {
    /** Requires a relation name and a depth from 0 to 3. */
    public void validate() throws BadRequestException {
        if (name == null || name.isBlank()) throw new BadRequestException("expand requires a relation name.");
        if (depth < 0 || depth > 3) throw new BadRequestException("depth must be between 0 and 3.");
    }
}
