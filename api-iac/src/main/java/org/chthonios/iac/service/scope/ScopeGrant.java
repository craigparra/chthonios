package org.chthonios.iac.service.scope;

import java.util.Objects;

/** Intent only. Admission resolves both named endpoints and captures the source revision. */
record ScopeGrant(Address source, Address recipient, String namespace, boolean follows, boolean onward) {
    ScopeGrant {
        Objects.requireNonNull(source);
        namespace = ScopeTypes.namespace(namespace);
        ScopeTypes.require(recipient == null || recipient.namespace().equals(namespace), "Recipient mismatch");
        ScopeTypes.require(!source.namespace().equals(namespace), "Expected a namespace crossing");
    }

    ScopeGrant(Address source, Address recipient) {
        this(source, recipient, false, false);
    }

    ScopeGrant(Address source, Address recipient, boolean follows, boolean onward) {
        this(source, recipient, recipient.namespace(), follows, onward);
    }

    /** Creates a grant to every scope in a namespace. */
    static ScopeGrant namespace(Address source, String namespace, boolean follows, boolean onward) {
        return new ScopeGrant(source, null, namespace, follows, onward);
    }
}
