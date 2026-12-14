ALTER TABLE tokens ADD COLUMN provider VARCHAR(255);
ALTER TABLE tokens ADD COLUMN identity_id VARCHAR(43);
ALTER TABLE tokens ADD COLUMN evidence_id VARCHAR(43);
ALTER TABLE tokens ADD COLUMN evidence_exp BIGINT;

-- Keep the original binding for listing and revocation after expired evidence has been pruned.
ALTER TABLE tokens ADD CONSTRAINT token_evidence_binding CHECK (
    (provider IS NULL AND identity_id IS NULL AND evidence_id IS NULL AND evidence_exp IS NULL)
    OR (provider IS NOT NULL AND identity_id IS NOT NULL AND evidence_id IS NOT NULL AND evidence_exp IS NOT NULL
        AND scopes_from_audience = FALSE AND expires <= evidence_exp * 1000)
);
