package org.chthonios.core.model.bom;

/**
 * Represents the complete Bill of Materials (bom) or attestation information for a build context.
 *
 * @since 1.0.0
 */
public record Build (
        String version,
        String changeset,
        String commitSha,
        String sha256sum,
        String commitRef,
        String timestamp,
        String image,
        String pipeline
){ }
