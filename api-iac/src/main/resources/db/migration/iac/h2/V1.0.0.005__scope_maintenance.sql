-- Each reference generation has one fixed qualified join. Store one row
-- per source and one per witness, without materialising a Cartesian product.
ALTER TABLE scope_join_key RENAME COLUMN target_id TO bucket;
ALTER TABLE scope_join_key ADD COLUMN join_value TEXT NOT NULL;
ALTER TABLE scope_join_key ADD COLUMN source_image TEXT NOT NULL;
CREATE UNIQUE INDEX scope_join_identity ON scope_join_key(generation, source_id);
ALTER TABLE scope_witness RENAME COLUMN source_id TO bucket;
ALTER TABLE scope_witness ADD COLUMN join_value TEXT NOT NULL;
CREATE UNIQUE INDEX scope_witness_identity ON scope_witness(generation, target_id);

-- At snapshot registration, pin every transitive direct-selection partition.
-- An incomplete candidate lookup can then fence the partition in one write.
CREATE TABLE scope_partition (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    fence_key VARCHAR(512) NOT NULL REFERENCES scope_fence,
    epoch BIGINT NOT NULL, PRIMARY KEY(generation, fence_key)
);
CREATE INDEX scope_partition_fence ON scope_partition(fence_key);
INSERT INTO scope_fence VALUES ('partition:all', 0);
