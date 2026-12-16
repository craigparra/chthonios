package org.chthonios.iac.service.scope;

import org.chthonios.core.lang.UnauthorisedAccessException;

/** Uniform failure for unavailable continuity, including private or stale input. */
final class RestartTraversal extends UnauthorisedAccessException {
    RestartTraversal() { super("Restart scope traversal"); }
}
