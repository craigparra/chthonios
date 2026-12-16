package org.chthonios.iac.service.scope;

import org.chthonios.knative.model.Publication;

/** Private, immutable delivery envelope. Never retain a credential or a live exchange. */
record ScopeIntent(Address destination, String connection, String endpointDigest, Publication event) {
    @Override public String toString() { return "ScopeIntent[redacted]"; }
}
