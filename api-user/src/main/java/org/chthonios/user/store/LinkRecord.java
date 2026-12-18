package org.chthonios.user.store;

import java.time.Instant;

/**
 * A verified link between a directory principal and an account at an external instance. {@code anchor} is the
 * subject's source-qualified anchor when the link was verified; {@code externalAnchor}, for owner links only, is the
 * owning person's, and null otherwise.
 */
public record LinkRecord(String realm, String subject, String anchor, String instance, String externalId,
                         String method, String status, Instant verifiedAt, String assertedBy, String externalAnchor) {}
