package org.chthonios.message.spi;

import java.util.List;

/** A transport's declared message fields and pure validation and normalization step. */
public interface MessageTransport<T> {
    /** Returns the transport's name. */
    String name();
    /** Returns the type of message that the transport produces. */
    Class<T> attributes();
    /** Returns the fields that the transport accepts. */
    List<Field> fields();

    /**
     * @return non-null normalized transport attributes
     * @throws IllegalArgumentException for invalid caller input only. Other runtime failures are internal errors.
     */
    T resolve(MessageContext input);
}
