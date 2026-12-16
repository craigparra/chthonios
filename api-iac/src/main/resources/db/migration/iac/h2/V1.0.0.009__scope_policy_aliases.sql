-- Deploy once under the configuration fence. A false marker prevents a
-- writer from mistaking an incomplete projection for an absent alias.
ALTER TABLE scope_runtime ADD COLUMN aliases_ready BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE scope_policy_alias (
    api_version VARCHAR(512) NOT NULL, spelling VARCHAR(512) NOT NULL,
    resource_id VARCHAR(512) NOT NULL, canonical_kind VARCHAR(512) NOT NULL,
    PRIMARY KEY(api_version, spelling, resource_id)
);
CREATE INDEX scope_policy_alias_owner ON scope_policy_alias(resource_id);
CREATE INDEX scope_alias_bootstrap ON resources(api_version, kind, id);
