package org.chthonios.user.link;

/** The identity provider vouches for no account of the subject's at the link instance. */
public class NoVouchedIdentityException extends RuntimeException {
    /** Creates the failure for a person whose directory vouches for no external account. */
    public NoVouchedIdentityException() {
        super("No vouched identity");
    }
}
