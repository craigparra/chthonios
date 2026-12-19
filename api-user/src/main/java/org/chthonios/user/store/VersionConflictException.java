package org.chthonios.user.store;

/** The stored version or anchor is not the one the writer expected. */
public class VersionConflictException extends RuntimeException {
    /** Creates the failure for a change based on an old version. */
    public VersionConflictException() {
        super("Version conflict");
    }
}
