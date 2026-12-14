CREATE TABLE refresh_families
(
    id             VARCHAR(43) PRIMARY KEY,
    current_digest VARCHAR(43),
    idle_expires   BIGINT NOT NULL,
    expires_at     BIGINT NOT NULL,
    payload        TEXT NOT NULL
);

CREATE INDEX refresh_by_expiry ON refresh_families (expires_at);

-- Keep spent digests until the family's fixed deadline, even after revocation.
CREATE TABLE refresh_tokens
(
    digest    VARCHAR(43) PRIMARY KEY,
    family_id VARCHAR(43) NOT NULL REFERENCES refresh_families (id) ON DELETE CASCADE
);

CREATE INDEX refresh_by_family ON refresh_tokens (family_id);
