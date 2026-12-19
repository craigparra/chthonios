package org.chthonios.message.spi;

/** An immutable prepared unit. Only execute may perform external work, once per unit. */
public interface Delivery {
    /** Returns who the delivery is for. */
    DeliveryTarget target();
    /** Sends the delivery and returns its outcome. */
    DeliveryOutcome execute();
}
