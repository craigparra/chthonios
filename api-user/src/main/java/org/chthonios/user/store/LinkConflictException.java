package org.chthonios.user.store;

/** The external account is already held by another subject's verified or suspended link. */
public class LinkConflictException extends RuntimeException {
    /** Creates the failure for an external account that is already linked to someone. */
    public LinkConflictException() {
        super("External account is already linked");
    }
}
