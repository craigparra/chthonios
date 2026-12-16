-- Private acknowledgement only. Never store the handle, caller credentials or request body.
CREATE TABLE scope_receipt (
    operation_id VARCHAR(512) PRIMARY KEY, issued_at BIGINT NOT NULL,
    request_digest VARCHAR(64) NOT NULL, permissions TEXT NOT NULL
);
CREATE INDEX scope_alias_range ON scope_policy_alias(api_version, spelling, canonical_kind);
