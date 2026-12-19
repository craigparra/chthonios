package org.chthonios.message.spi;

import java.util.List;

/** One provider type for a transport. Creation validates local settings without contacting the backend. */
public interface MessageProviderFactory<T> {
    /** Returns the name that settings use for this kind of provider. */
    String type();
    /** Returns the name of the transport that the provider serves. */
    String transport();
    /** Returns the type of message that the provider accepts. */
    Class<T> attributes();
    /** Returns the fields that the provider adds to its transport's. */
    List<Field> fields();
    /** Creates a provider instance from its settings. */
    MessageProvider<T> create(ProviderConfiguration config);
}
