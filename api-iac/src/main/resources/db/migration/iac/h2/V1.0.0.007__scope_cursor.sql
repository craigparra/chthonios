-- Never send scan positions, omitted flags or access fingerprints to clients.
CREATE TABLE scope_cursor (
    handle_hash VARCHAR(64) PRIMARY KEY,
    expires_at BIGINT NOT NULL,
    last_scanned VARCHAR(512) NOT NULL,
    omitted BOOLEAN NOT NULL,
    signature VARCHAR(64) NOT NULL
);
CREATE INDEX scope_cursor_expiry ON scope_cursor(expires_at);
