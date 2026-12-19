package org.chthonios.http.auth;

import java.util.Map;

/** Spring-discovered factory for one backend authentication type. */
public interface AuthenticationFactory {
    /** Returns the name that settings use for this kind of authentication. */
    String type();

    /** Validate immutable settings (excluding type) and create fresh adapter state without acquiring credentials. */
    BackendAuthentication create(Map<String, String> settings);
}
