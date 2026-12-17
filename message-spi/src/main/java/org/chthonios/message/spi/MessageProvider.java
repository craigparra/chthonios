package org.chthonios.message.spi;

import java.util.List;

/** Validate the provider's fields and plan ordered, independent deliveries without external effects. */
@FunctionalInterface
public interface MessageProvider<T> {
    /**
     * @return a non-null, nonempty list of non-null prepared units
     * @throws IllegalArgumentException for invalid caller input only. Other runtime failures are internal errors.
     */
    List<Delivery> prepare(T message, ProviderContext context);
}
