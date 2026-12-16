-- A job survives process death. The active pointer, checked against partition
-- epochs, remains the only authority for reads while a replacement builds.
ALTER TABLE scope_instance ADD COLUMN building_generation UUID;
ALTER TABLE scope_instance ADD COLUMN recovery_state VARCHAR(16) NOT NULL DEFAULT 'Invalid';
ALTER TABLE scope_instance ADD COLUMN failures INTEGER NOT NULL DEFAULT 0;
ALTER TABLE scope_instance ADD COLUMN check_at BIGINT NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX scope_building ON scope_instance(building_generation);
CREATE INDEX scope_recovery_due ON scope_instance(check_at,instance);

ALTER TABLE scope_checkpoint ADD COLUMN producer_version VARCHAR(128) NOT NULL;
ALTER TABLE scope_checkpoint ADD COLUMN watermark BIGINT NOT NULL DEFAULT 0;
ALTER TABLE scope_checkpoint ADD COLUMN page_size INTEGER;
ALTER TABLE scope_checkpoint ADD COLUMN scanned BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE scope_checkpoint ADD COLUMN original_count INTEGER NOT NULL DEFAULT 0;

-- Copy on first mutation after snapshot registration. SQL NULL means the
-- identity did not exist at the boundary, distinct from a missing copy.
CREATE TABLE scope_original (
    generation UUID NOT NULL REFERENCES scope_generation ON DELETE CASCADE,
    resource_id VARCHAR(512) NOT NULL, image_data TEXT,
    PRIMARY KEY(generation,resource_id)
);

-- Generation ownership is independent of the checkpoint so abandoned shadow
-- inputs can be collected even after deletion of the root instance.
CREATE TABLE scope_shadow (
    generation UUID PRIMARY KEY REFERENCES scope_generation ON DELETE CASCADE,
    owner_generation UUID NOT NULL
);
CREATE INDEX scope_shadow_owner ON scope_shadow(owner_generation);
CREATE TABLE scope_retired (
    generation UUID PRIMARY KEY REFERENCES scope_generation ON DELETE CASCADE
);
