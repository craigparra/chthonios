package org.chthonios.message.spi;

import java.util.List;

/** A transport's declared message fields and pure validation and normalization step. */
public interface MessageTransport<T> {
    String name();
    Class<T> attributes();
    List<Field> fields();
    T resolve(MessageContext input);
}
