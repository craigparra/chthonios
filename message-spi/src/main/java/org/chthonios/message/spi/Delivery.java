package org.chthonios.message.spi;

/** An immutable prepared unit. Only execute may perform external work, once per unit. */
public interface Delivery {
    DeliveryTarget target();
    DeliveryOutcome execute();
}
