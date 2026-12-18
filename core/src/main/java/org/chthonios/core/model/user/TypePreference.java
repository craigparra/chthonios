package org.chthonios.core.model.user;

import java.util.List;

/** A person's choice for one notification type: the channels in order of preference, or an opt-out. */
public record TypePreference(List<ChannelChoice> channels, boolean optOut) {
    public TypePreference {
        channels = channels == null ? List.of() : List.copyOf(channels);
    }
}
