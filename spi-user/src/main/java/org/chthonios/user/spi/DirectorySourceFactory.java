package org.chthonios.user.spi;

/** One source type. Creation validates local settings without contacting the backend. */
public interface DirectorySourceFactory {
    /** Returns the name that settings use for this kind of source. */
    String type();
    /** Creates a source from its settings. */
    DirectorySource create(SourceConfiguration config);
}
