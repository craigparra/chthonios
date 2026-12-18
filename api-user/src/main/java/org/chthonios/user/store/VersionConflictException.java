package org.chthonios.user.store;

/** The stored version or anchor is not the one the writer expected. */
public class VersionConflictException extends RuntimeException {
    public VersionConflictException() {
        super("Version conflict");
    }
}
