package org.chthonios.message.spi;

import java.util.List;

/** One provider type for a transport. Creation validates local settings without contacting the backend. */
public interface MessageProviderFactory<T> {
    String type();
    String transport();
    Class<T> attributes();
    List<Field> fields();
    MessageProvider<T> create(ProviderConfiguration config);
}
