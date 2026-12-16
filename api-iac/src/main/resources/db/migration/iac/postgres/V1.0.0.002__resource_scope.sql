-- ResourceScope implementation state. Only active_generation is readable.
CREATE TABLE scope_instance (
    instance UUID PRIMARY KEY, api_version VARCHAR(512) NOT NULL, kind VARCHAR(512) NOT NULL,
    namespace VARCHAR(512) NOT NULL, name VARCHAR(512) NOT NULL, definition UUID NOT NULL,
    revision UUID NOT NULL, active_generation UUID,
    UNIQUE (api_version, kind, namespace, name)
);
CREATE TABLE scope_generation (
    -- Retired generations outlive a deleted instance until bounded collection.
    -- Only the composite active pointer below can expose a generation.
    generation UUID PRIMARY KEY, instance UUID NOT NULL,
    definition UUID NOT NULL, UNIQUE(instance, definition, generation)
);
ALTER TABLE scope_instance ADD FOREIGN KEY (instance,definition,active_generation)
    REFERENCES scope_generation(instance,definition,generation);
CREATE TABLE scope_fence (fence_key VARCHAR(512) PRIMARY KEY, epoch BIGINT NOT NULL);
INSERT INTO scope_fence VALUES ('configuration', 0);
CREATE TABLE scope_candidate (
    api_version VARCHAR(512) NOT NULL, kind VARCHAR(512) NOT NULL, bucket VARCHAR(512) NOT NULL,
    instance UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE, rule_id INTEGER NOT NULL,
    PRIMARY KEY(api_version,kind,bucket,instance,rule_id)
);
CREATE INDEX scope_candidate_instance ON scope_candidate(instance);
CREATE TABLE scope_dependency (
    upstream UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE,
    downstream UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE,
    PRIMARY KEY(upstream,downstream)
);
CREATE INDEX scope_dependency_inputs ON scope_dependency(downstream,upstream);
CREATE TABLE scope_grant (
    grant_id UUID PRIMARY KEY, upstream UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE,
    downstream UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE, revision UUID NOT NULL
);
CREATE INDEX scope_grant_edge ON scope_grant(upstream,downstream);
CREATE INDEX scope_grant_downstream ON scope_grant(downstream);
CREATE TABLE scope_member (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    resource_id VARCHAR(512) NOT NULL, PRIMARY KEY(generation,resource_id)
);
CREATE INDEX scope_member_inverse ON scope_member(resource_id,generation);
CREATE TABLE scope_join_key (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    target_id VARCHAR(512) NOT NULL, source_id VARCHAR(512) NOT NULL,
    PRIMARY KEY(generation,target_id,source_id)
);
CREATE INDEX scope_join_source ON scope_join_key(generation,source_id,target_id);
CREATE TABLE scope_witness (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    source_id VARCHAR(512) NOT NULL, target_id VARCHAR(512) NOT NULL,
    PRIMARY KEY(generation,source_id,target_id)
);
CREATE INDEX scope_witness_target ON scope_witness(generation,target_id,source_id);
CREATE TABLE scope_capture (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    sequence_no BIGINT NOT NULL, change_data TEXT NOT NULL, PRIMARY KEY(generation,sequence_no)
);
CREATE TABLE scope_checkpoint (
    generation UUID PRIMARY KEY REFERENCES scope_generation ON DELETE CASCADE,
    scan_cursor VARCHAR(512), capture_cursor BIGINT NOT NULL, inputs TEXT NOT NULL
);
CREATE TABLE scope_policy_bucket (
    api_version VARCHAR(512) NOT NULL, kind VARCHAR(512) NOT NULL, verb VARCHAR(128) NOT NULL,
    namespace VARCHAR(512) NOT NULL, policy_id UUID NOT NULL,
    PRIMARY KEY(api_version,kind,verb,namespace,policy_id)
);
CREATE TABLE scope_basis (
    token_hash VARCHAR(128) PRIMARY KEY, issuing_context TEXT NOT NULL,
    expires_at BIGINT NOT NULL, stamps TEXT NOT NULL
);
CREATE INDEX scope_basis_expiry ON scope_basis(expires_at);
CREATE TABLE scope_access_epoch (context_key VARCHAR(512) PRIMARY KEY, epoch UUID NOT NULL);
CREATE TABLE scope_audit (
    operation_id VARCHAR(512) PRIMARY KEY, issued_at BIGINT NOT NULL, record_data TEXT NOT NULL
);
CREATE TABLE scope_intent (
    delivery_id VARCHAR(512) PRIMARY KEY, operation_id VARCHAR(512) NOT NULL REFERENCES scope_audit,
    payload TEXT NOT NULL, delivery_state VARCHAR(64) NOT NULL, due_at BIGINT NOT NULL
);
CREATE INDEX scope_intent_due ON scope_intent(delivery_state,due_at);
