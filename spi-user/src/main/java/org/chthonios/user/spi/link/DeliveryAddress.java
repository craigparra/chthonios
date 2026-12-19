package org.chthonios.user.spi.link;

import java.util.Objects;

/** Where a message for a linked account goes: the transport, the provider instance that sends it, and the target. */
public record DeliveryAddress(String transport, String providerInstance, String target) {
    /** Requires a transport, provider instance and target. */
    public DeliveryAddress {
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(providerInstance, "providerInstance");
        Objects.requireNonNull(target, "target");
    }

    @Override public String toString() { return "DeliveryAddress"; }
}
