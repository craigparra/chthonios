package org.chthonios.message.spi;

import java.util.List;

/** Validate the provider's fields and plan ordered, independent deliveries without external effects. */
@FunctionalInterface
public interface MessageProvider<T> {
    List<Delivery> prepare(T message, ProviderContext context);
}
