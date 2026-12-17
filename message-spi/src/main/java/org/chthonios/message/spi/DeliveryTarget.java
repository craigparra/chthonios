package org.chthonios.message.spi;

/** Optional safe logical target label. Never include a private address. */
public record DeliveryTarget(String label) {
    @Override public String toString() { return "DeliveryTarget"; }
}
