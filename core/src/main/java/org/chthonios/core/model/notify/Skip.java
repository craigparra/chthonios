package org.chthonios.core.model.notify;

import java.util.Set;

/** A transport that was not tried for a recipient, and why. */
public record Skip(String transport, String reason) {
    /** The transport of a skip that covers every transport, such as an opt-out. */
    public static final String ALL = "all";

    private static final Set<String> REASONS = Set.of("no-address", "opted-out", "no-verified-link", "lookup-failed");

    /** Requires a transport and a known reason. */
    public Skip {
        if (transport == null || transport.isBlank() || reason == null || !REASONS.contains(reason)) {
            throw new IllegalArgumentException("Invalid skip");
        }
    }
}
