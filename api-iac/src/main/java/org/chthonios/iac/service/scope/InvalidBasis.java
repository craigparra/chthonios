package org.chthonios.iac.service.scope;

import org.chthonios.core.lang.UnauthorisedAccessException;

/** No distinction between unavailable, unknown and private inputs on the public path. */
final class InvalidBasis extends UnauthorisedAccessException {
    InvalidBasis() { super("Scope access denied"); }
}
