-- Last migration marker and the configuration shared by protected writers.
ALTER TABLE scope_runtime ADD COLUMN writer_config VARCHAR(64);
ALTER TABLE scope_instance ADD COLUMN failure_reason VARCHAR(32);
ALTER TABLE scope_runtime ADD COLUMN overflows BIGINT NOT NULL DEFAULT 0;
ALTER TABLE scope_runtime ADD COLUMN writer_protocol VARCHAR(32) NOT NULL DEFAULT 'scope-v1';
