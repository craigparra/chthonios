package org.chthonios.iam.realm;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Every realm this instance serves.
 *
 * @since 1.0.0
 */
public class Realms {

    private final Map<String, Realm> byName = new LinkedHashMap<>();

    /**
     * @param realms the realms to serve
     */
    public Realms(Collection<Realm> realms) {
        realms.forEach(realm -> byName.put(realm.name(), realm));
    }

    /**
     * @param name the realm's name, which is lower case
     * @return the realm, or empty when there is none by that name
     */
    public Optional<Realm> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    /**
     * @return every realm, in the order they were configured
     */
    public Collection<Realm> all() {
        return List.copyOf(byName.values());
    }
}
