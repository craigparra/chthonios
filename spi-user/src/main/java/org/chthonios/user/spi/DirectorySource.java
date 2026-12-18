package org.chthonios.user.spi;

/** A read-only view of one directory. A source never writes to the system behind it. */
public interface DirectorySource {
    String name();
    DirectoryScan scan(String realm) throws SourceUnavailableException;
}
