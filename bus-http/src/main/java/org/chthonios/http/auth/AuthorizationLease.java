package org.chthonios.http.auth;

/** Identity distinguishes successive grants even if their header values are identical. */
public final class AuthorizationLease {
    private final String authorization;

    /** Creates a lease on an authorisation header value. */
    public AuthorizationLease(String authorization) {
        this.authorization = authorization;
    }

    /** A null value leaves the resolved static headers untouched. */
    public String authorization() { return authorization; }

    @Override public String toString() { return "AuthorizationLease[redacted]"; }
}
