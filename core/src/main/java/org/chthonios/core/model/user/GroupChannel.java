package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Where a message for a group can go: a transport, the provider instance that delivers it (null for mail) and the
 * target address. A target is an address and is never logged.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GroupChannel(String group, String transport, String provider, String target) {
    @Override
    public String toString() {
        return "GroupChannel[group=" + group + ", transport=" + transport + ", provider=" + provider + "]";
    }
}
