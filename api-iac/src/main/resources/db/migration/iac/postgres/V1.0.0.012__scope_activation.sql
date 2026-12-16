-- Last migration marker and the configuration shared by protected writers.
ALTER TABLE scope_runtime ADD COLUMN writer_config VARCHAR(64);
ALTER TABLE scope_instance ADD COLUMN failure_reason VARCHAR(32);
ALTER TABLE scope_runtime ADD COLUMN overflows BIGINT NOT NULL DEFAULT 0;
-- Materialise reference membership in dependency order after the resource
-- scan. A negative stage is complete. Replay starts only after this pass.
ALTER TABLE scope_checkpoint ADD COLUMN reference_stage INTEGER NOT NULL DEFAULT -1;
ALTER TABLE scope_checkpoint ADD COLUMN source_cursor VARCHAR(512);
ALTER TABLE scope_runtime ADD COLUMN writer_protocol VARCHAR(32) NOT NULL DEFAULT 'scope-v1';
