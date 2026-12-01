package org.chthonios.iam.model;

import java.util.List;

/**
 * <p>Personal Access Token model</p>
 *
 * @param id       unique identifier of the token record
 * @param subject  the subject (username) to whom this token was issued
 * @param name     human-readable label for the token
 * @param token    the raw {@code pat-} prefixed token value; {@code null} when retrieved from the database
 * @param audience list of audience URLs to which the token grants access
 * @param roles    list of roles embedded in the token
 * @param expires  epoch-millisecond expiry timestamp
 * @param revoked  {@code true} if the token has been explicitly revoked
 * @since 1.0.0
 */
public record PersonalAccessToken(
    String id,
    String subject,
    String name,
    String token,
    List<String> audience,
    List<String> roles,
    long expires,
    boolean revoked
) {}
