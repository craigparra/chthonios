package org.chthonios.message.spi;

/** Accepted, failed or unknown, with only safe references and sanitized diagnostics. */
public record DeliveryOutcome(String status, String reference, String error) {
    @Override public String toString() { return "DeliveryOutcome"; }
}
