package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.DirectoryMapping;

import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Stable directory mapping for an external registration.
 *
 * @since 1.0.0
 */
public final class LdapLink {
    private static final Set<String> MUTABLE = Set.of("mail", "email", "name", "displayname", "preferred_username",
            "username", "samaccountname", "userprincipalname", "upn", "cn", "uid", "given_name", "family_name");

    private LdapLink() {}

    /**
     * @param mapping configured stable claim and immutable attribute
     * @return whether the mapping excludes common mutable aliases and unsafe attribute syntax
     */
    public static boolean valid(DirectoryMapping mapping) {
        return mapping.claim() != null && !mapping.claim().isBlank() && mapping.attribute() != null
                && mapping.attribute().matches("[a-zA-Z][a-zA-Z0-9-]*")
                && !MUTABLE.contains(mapping.attribute().toLowerCase(Locale.ROOT))
                && !MUTABLE.contains(mapping.claim().toLowerCase(Locale.ROOT));
    }

    record Match(RealmUser user, Supplier<Set<String>> groups) {}
}
