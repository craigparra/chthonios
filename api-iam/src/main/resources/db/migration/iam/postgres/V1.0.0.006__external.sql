CREATE TABLE external_identities (
    id VARCHAR(43) PRIMARY KEY,
    realm VARCHAR(255) NOT NULL,
    provider VARCHAR(255) NOT NULL,
    issuer VARCHAR(1024) NOT NULL,
    upstream_digest VARCHAR(43) NOT NULL,
    subject TEXT NOT NULL,
    binding TEXT NOT NULL,
    UNIQUE (realm, issuer, upstream_digest)
);

CREATE TABLE external_evidence (
    version VARCHAR(43) PRIMARY KEY,
    identity_id VARCHAR(43) NOT NULL REFERENCES external_identities(id) ON DELETE CASCADE,
    expires_at BIGINT NOT NULL,
    snapshot TEXT NOT NULL
);

CREATE INDEX evidence_identity ON external_evidence (identity_id);
CREATE INDEX evidence_expiry ON external_evidence (expires_at);
