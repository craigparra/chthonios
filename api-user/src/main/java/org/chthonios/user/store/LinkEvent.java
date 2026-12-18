package org.chthonios.user.store;

import java.time.Instant;

/** One audit entry. The external ID appears only as its SHA-256 hex digest. */
public record LinkEvent(long sequence, String realm, String subject, String instance, String action,
                        String actor, String externalDigest, Instant at) {}
