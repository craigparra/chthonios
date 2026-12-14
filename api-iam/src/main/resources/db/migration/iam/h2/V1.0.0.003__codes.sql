CREATE TABLE browser_codes
(
    code_digest VARCHAR(43) PRIMARY KEY,
    expires_at  BIGINT NOT NULL,
    payload     TEXT NOT NULL
);

CREATE INDEX browser_codes_by_expiry ON browser_codes (expires_at);

-- A separate row for each approved combination. Never combine two smaller approvals.
CREATE TABLE browser_consents
(
    approval_digest VARCHAR(43) PRIMARY KEY,
    owner_digest    VARCHAR(43) NOT NULL,
    scopes          TEXT NOT NULL
);

CREATE INDEX browser_consents_by_owner ON browser_consents (owner_digest);
