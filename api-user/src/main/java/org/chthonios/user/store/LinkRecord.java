package org.chthonios.user.store;

import java.time.Instant;

/** A verified link between a directory principal and an account at an external instance. */
public record LinkRecord(String realm, String subject, String anchor, String instance, String externalId,
                         String method, String status, Instant verifiedAt, String assertedBy) {}
