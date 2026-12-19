package org.chthonios.notify.plan;

/** One channel to try for a recipient: the transport, the provider instance (null for mail and sms) and the address. */
public record PlannedChannel(String transport, String provider, String target) {
    /** Addresses are never logged. */
    @Override public String toString() { return "PlannedChannel[transport=" + transport + ", provider=" + provider + "]"; }
}
