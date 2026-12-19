package org.chthonios.user.spi;

/** A read-only view of one directory. A source never writes to the system behind it. */
public interface DirectorySource {
    /** Returns the name of this source instance. */
    String name();
    /** Reads every person and group of a realm. Throws when the source cannot be read completely. */
    DirectoryScan scan(String realm) throws SourceUnavailableException;
}
