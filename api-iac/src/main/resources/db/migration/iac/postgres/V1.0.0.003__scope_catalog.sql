CREATE TABLE scope_definition (
    instance UUID PRIMARY KEY REFERENCES scope_instance ON DELETE CASCADE,
    compiled TEXT NOT NULL, input_count INTEGER NOT NULL,
    approved_by TEXT, approved_coverage TEXT,
    eligible BOOLEAN NOT NULL DEFAULT FALSE, forwardable BOOLEAN NOT NULL DEFAULT FALSE
);

-- A null downstream denotes an exact namespace grant. For a named grant
-- the foreign key binds the recipient's instance, never its current spelling.
ALTER TABLE scope_grant ALTER COLUMN downstream DROP NOT NULL;
ALTER TABLE scope_grant ADD COLUMN recipient_namespace VARCHAR(512) NOT NULL;
ALTER TABLE scope_grant ADD COLUMN follows BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE scope_grant ADD COLUMN onward BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX scope_grant_namespace ON scope_grant(upstream, recipient_namespace);
ALTER TABLE scope_grant ADD COLUMN binding_namespace VARCHAR(512) NOT NULL;
ALTER TABLE scope_grant ADD COLUMN binding_name VARCHAR(512) NOT NULL;
CREATE UNIQUE INDEX scope_grant_binding ON scope_grant(binding_namespace, binding_name);
