package org.chthonios.http.auth;

import java.io.IOException;

/** Authentication state for one configured HTTP adapter. */
public interface BackendAuthentication {
    BackendAuthentication NONE = new BackendAuthentication() {
        private final AuthorizationLease empty = new AuthorizationLease(null);

        @Override public AuthorizationLease acquire(long deadlineNanos) { return empty; }
        @Override public void rejected(AuthorizationLease used) {}
    };

    /** Acquire inside the backend call, bounded by an absolute System.nanoTime() deadline. */
    AuthorizationLease acquire(long deadlineNanos) throws IOException, InterruptedException;

    /** A 401 concerns only the lease used for that request. */
    void rejected(AuthorizationLease used);
}
