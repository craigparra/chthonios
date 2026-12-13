package org.chthonios.iam.realm;

import org.chthonios.iam.realm.access.RealmStore;
import org.chthonios.iam.realm.user.UserChain;

import java.util.List;

/**
 * One realm: its own users, access rules, signing algorithm and issuer.
 *
 * @param name             the realm's name, as it appears in URLs
 * @param issuer           the {@code iss} of its tokens: the base URL, {@code /realms/} and the name
 * @param algorithm        the JWS algorithm its tokens are signed with
 * @param passwordForToken who may trade a password for a token
 * @param users            where its users come from
 * @param stores           where its groups, grants and clients are kept
 * @since 1.0.0
 */
public record Realm(String name, String issuer, String algorithm, PasswordForToken passwordForToken,
                    UserChain users, List<RealmStore> stores) {

    /** Copies the stores so a realm cannot change after it is made. */
    public Realm {
        stores = List.copyOf(stores);
    }
}
