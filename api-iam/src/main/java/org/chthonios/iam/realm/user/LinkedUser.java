package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.Provider;

import java.time.Instant;
import java.util.Set;

/**
 * A verified external identity. Only the stable link and account identifiers are exposed to callers.
 *
 * @since 1.0.0
 */
public final class LinkedUser {
    private final String id;
    private final String realm;
    private final String provider;
    private final String subject;
    final Provider settings;
    final ExternalIdentities.Binding binding;
    final Set<String> snapshot;
    final Instant authenticated;

    LinkedUser(String id, String realm, String provider, String subject, Provider settings,
               ExternalIdentities.Binding binding, Set<String> snapshot, Instant authenticated) {
        this.authenticated = authenticated;
        this.id = id;
        this.realm = realm;
        this.provider = provider;
        this.subject = subject;
        this.settings = settings;
        this.binding = binding;
        this.snapshot = snapshot;
    }

    /** @return stable opaque external identity ID */
    public String id() { return id; }

    /** @return the authenticating realm */
    public String realm() { return realm; }

    /** @return registration key within the realm */
    public String provider() { return provider; }

    /** @return canonical realm subject */
    public String subject() { return subject; }
}
