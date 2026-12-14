CREATE TABLE device_grants
(
    device_digest VARCHAR(43) PRIMARY KEY,
    user_digest   VARCHAR(43) NOT NULL UNIQUE,
    expires_at    BIGINT NOT NULL,
    next_poll     BIGINT NOT NULL,
    interval_ms   BIGINT NOT NULL,
    payload       TEXT NOT NULL
);

CREATE INDEX device_by_expiry ON device_grants (expires_at);
