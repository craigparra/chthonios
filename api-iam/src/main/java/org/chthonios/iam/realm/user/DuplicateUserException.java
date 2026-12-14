package org.chthonios.iam.realm.user;

/**
 * A source knows a username but cannot tell whose it is, because several of its entries have it. Nobody may use the name
 * then: to ask a later source would let someone else take it over.
 *
 * @since 1.0.0
 */
public class DuplicateUserException extends RuntimeException {

    /**
     * @param message which source found the entries
     */
    public DuplicateUserException(String message) {
        super(message);
    }
}
