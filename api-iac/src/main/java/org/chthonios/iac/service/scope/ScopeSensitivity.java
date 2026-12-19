package org.chthonios.iac.service.scope;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** Called for continuing members after eliminating no-ops and identical maintenance writes. */
record ScopeSensitivity(ScopeDefinition definition) {
    /** Returns whether a change to a resource matters to a scope, by the fields and indexes it declares. */
    boolean changed(Image before, Image after) {
        var type = before.address().type();
        if (!type.equals(after.address().type()) || !before.id().equals(after.id())) return true;
        for (var sensitivity : definition.sensitivity()) {
            if (!type.equals(sensitivity.type())) continue;
            var oldBody = before.body();
            var newBody = after.body();
            boolean changed = false;
            for (var path : sensitivity.paths()) changed |= !read(oldBody, path).equals(read(newBody, path));
            for (var index : sensitivity.indexes()) changed |= !before.index(index).equals(after.index(index));
            return changed;
        }
        return true;
    }

    private static JsonNode read(JsonNode node, List<String> segments) {
        for (var segment : segments) node = node.path(segment);
        return node;
    }
}
