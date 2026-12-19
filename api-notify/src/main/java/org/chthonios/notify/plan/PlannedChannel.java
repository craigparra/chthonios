package org.chthonios.notify.plan;

/**
 * One channel to try for a recipient: the transport, the provider instance (null when none was named, for the
 * configured default) and the address. Channels that differ only in provider instance are distinct.
 */
public record PlannedChannel(String transport, String provider, String target) {
    /** Addresses are never logged. */
    @Override public String toString() { return "PlannedChannel[transport=" + transport + ", provider=" + provider + "]"; }
}
