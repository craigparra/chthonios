package org.chthonios.core.model.bom;

/**
 * Represents the Bill of Materials (bom) or attestation information for a deployment context,
 * including the service audience, host (or container), build and deployment CI/CD details.
 *
 * @since 1.0.0
 */

public record Version (

    String audience,
    String host,
    Build build,
    Deployment deployment) {}
