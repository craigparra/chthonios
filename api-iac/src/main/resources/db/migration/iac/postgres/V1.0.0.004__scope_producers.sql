CREATE TABLE scope_producer (
    policy_name VARCHAR(1100) NOT NULL,
    instance UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE,
    PRIMARY KEY(policy_name,instance)
);
CREATE INDEX scope_producer_instance ON scope_producer(instance);
CREATE TABLE scope_index_field (
    api_version VARCHAR(512) NOT NULL, kind VARCHAR(512) NOT NULL, namespace VARCHAR(512) NOT NULL,
    instance UUID NOT NULL REFERENCES scope_instance ON DELETE CASCADE, field_name TEXT NOT NULL,
    scalar_type VARCHAR(16) NOT NULL
);
CREATE INDEX scope_index_field_lookup ON scope_index_field(api_version,kind,namespace);
CREATE INDEX scope_index_field_instance ON scope_index_field(instance);
CREATE TABLE scope_runtime (
    singleton INTEGER PRIMARY KEY CHECK(singleton=1),
    producer_version VARCHAR(128) NOT NULL
);
INSERT INTO scope_runtime VALUES (1,'initial');
