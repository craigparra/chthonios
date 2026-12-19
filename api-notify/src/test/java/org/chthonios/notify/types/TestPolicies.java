package org.chthonios.notify.types;

import org.chthonios.core.model.user.ChannelChoice;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds policies for tests outside this package; floors keep the order given. */
public final class TestPolicies {
    private TestPolicies() {}

    public static TypePolicy of(String severity, List<ChannelChoice> defaults, List<String> floor) {
        return new TypePolicy(Map.of(severity, defaults), floor.isEmpty() ? Map.of()
                : Map.of(severity, (Set<String>) new LinkedHashSet<>(floor)));
    }
}
