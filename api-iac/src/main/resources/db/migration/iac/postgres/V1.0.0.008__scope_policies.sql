-- Keep broken references by identity. Neither removing a policy nor replacing
-- a scope at the old name may silently remove or redirect an obligation.
CREATE TABLE scope_policy (
    instance UUID PRIMARY KEY,
    namespace VARCHAR(512) NOT NULL, name VARCHAR(512) NOT NULL,
    inputs TEXT NOT NULL,
    UNIQUE(namespace, name)
);
CREATE TABLE scope_policy_binding (
    instance UUID PRIMARY KEY,
    namespace VARCHAR(512) NOT NULL, name VARCHAR(512) NOT NULL,
    policy UUID NOT NULL,
    UNIQUE(namespace, name)
);
-- One row per rule. The original bucket's UUID distinguishes rules that
-- share every lookup key but differ in their transition conditions.
ALTER TABLE scope_policy_bucket RENAME COLUMN policy_id TO rule_id;
ALTER TABLE scope_policy_bucket ADD COLUMN binding UUID NOT NULL REFERENCES scope_policy_binding ON DELETE CASCADE;
ALTER TABLE scope_policy_bucket ADD COLUMN target_name VARCHAR(512) NOT NULL;
ALTER TABLE scope_policy_bucket ADD COLUMN compiled TEXT NOT NULL;
CREATE INDEX scope_policy_target ON scope_policy_bucket(api_version,kind,verb,namespace,target_name);
CREATE INDEX scope_policy_rules ON scope_policy_bucket(binding);

-- One operation can include several separately authorised declaration changes.
CREATE TABLE scope_admin_audit (
    event_id UUID PRIMARY KEY, operation_id VARCHAR(512) NOT NULL,
    issued_at BIGINT NOT NULL, actor TEXT NOT NULL, verb VARCHAR(128) NOT NULL,
    api_version VARCHAR(512) NOT NULL, kind VARCHAR(512) NOT NULL,
    namespace VARCHAR(512) NOT NULL, name VARCHAR(512) NOT NULL
);
CREATE INDEX scope_admin_operation ON scope_admin_audit(operation_id);
