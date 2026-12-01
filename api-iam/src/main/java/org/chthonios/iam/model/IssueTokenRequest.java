package org.chthonios.iam.model;

import java.util.List;

/**
 * <p>DTO for issuing a token</p>
 *
 * @param name     a human-readable label for the personal access token
 * @param audience list of audience URLs to which the token grants access
 * @param roles    list of roles to embed in the token (must be a subset of the authorising token's roles)
 * @param expires  optional epoch-millisecond expiry; defaults to the configured TTL when {@code null}
 * @since 1.0.0
 */
public record IssueTokenRequest(
    String name,
    List<String> audience,
    List<String> roles,
    Long expires
) {}
