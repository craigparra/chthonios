package org.chthonios.iac.service.scope;

import org.chthonios.core.lang.UnauthorisedAccessException;

/** Never disclose a binding, referenced address or failed identity. */
final class UnavailablePolicy extends UnauthorisedAccessException {
    UnavailablePolicy() { super("Scope access denied"); }
}
