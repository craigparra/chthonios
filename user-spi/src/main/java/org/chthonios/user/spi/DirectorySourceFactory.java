package org.chthonios.user.spi;

/** One source type. Creation validates local settings without contacting the backend. */
public interface DirectorySourceFactory {
    String type();
    DirectorySource create(SourceConfiguration config);
}
