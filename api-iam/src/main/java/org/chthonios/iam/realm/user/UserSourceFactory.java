package org.chthonios.iam.realm.user;

/**
 * Supplies the source a realm names in its {@code sources}. A source named by no factory stops IAM from starting.
 *
 * @since 1.0.0
 */
public interface UserSourceFactory {

    /**
     * @return the name realms list the source under
     */
    String name();

    /**
     * Makes the source for one realm.
     *
     * @param realm the realm's name
     * @return the source
     */
    UserSource create(String realm);
}
