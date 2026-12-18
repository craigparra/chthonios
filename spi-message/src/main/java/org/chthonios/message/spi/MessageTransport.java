package org.chthonios.message.spi;

import java.util.List;

/** A transport's declared message fields and pure validation and normalization step. */
public interface MessageTransport<T> {
    String name();
    Class<T> attributes();
    List<Field> fields();

    /**
     * @return non-null normalized transport attributes
     * @throws IllegalArgumentException for invalid caller input only. Other runtime failures are internal errors.
     */
    T resolve(MessageContext input);
}
