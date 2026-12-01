package org.chthonios.core.model.auth;

import java.util.List;

/**
 * Represents the authenticated identity, scope (which service audiences are granted) and roles (permissions)
 * of an authenticated subject (user or service).
 *
 * @since 1.0.0
 */

public record AuthenticationDetails(

    String subject,
    List<String> audience,
    List<String> roles,

    long expires
) {}
