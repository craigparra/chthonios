package org.chthonios.message.transport.im;

import java.util.List;

/** A message addressed to one or more channels, in delivery order. */
public record InstantMessage(List<String> to, String content) {
    /** Requires at least one channel, and content. */
    public InstantMessage {
        if (to == null || to.isEmpty() || to.stream().anyMatch(channel ->
                channel == null || channel.isBlank() || channel.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Expected IM channels");
        }
        if (content == null || content.isBlank()) throw new IllegalArgumentException("Expected IM content");
        to = List.copyOf(to);
    }

    @Override public String toString() { return "InstantMessage"; }
}
