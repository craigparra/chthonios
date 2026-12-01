package org.chthonios.core.model.bom;

/**
 * Represents the complete Bill of Materials (bom) or attestation information for a deployment context.
 *
 * @since 1.0.0
 */
public record Deployment (
        String version,
        String changeset,
        String commitSha,
        String sha256sum,
        String commitRef,
        String timestamp,
        String image,
        String pipeline,
        String cluster,
        String namespace
){ }
