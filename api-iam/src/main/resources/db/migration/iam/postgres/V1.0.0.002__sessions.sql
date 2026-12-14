-- Deadlines are exclusive UTC epoch milliseconds. Only IAM's opaque cookie can authenticate a session.
CREATE TABLE browser_sessions
(
    id             VARCHAR(43)  PRIMARY KEY,
    realm          VARCHAR(64)  NOT NULL,
    subject        VARCHAR(512) NOT NULL,
    handle_digest  VARCHAR(43)  NOT NULL UNIQUE,
    remembered     BOOLEAN      NOT NULL,
    created_at     BIGINT       NOT NULL,
    idle_expires   BIGINT       NOT NULL,
    expires_at     BIGINT       NOT NULL,
    CHECK (idle_expires <= expires_at)
);

CREATE INDEX browser_sessions_by_subject ON browser_sessions (realm, subject, id);
CREATE INDEX browser_sessions_by_expiry ON browser_sessions (idle_expires);

CREATE TABLE browser_attempts
(
    state_digest   VARCHAR(43) PRIMARY KEY,
    realm          VARCHAR(64) NOT NULL,
    binding_digest VARCHAR(43) NOT NULL,
    expires_at     BIGINT      NOT NULL,
    payload        TEXT        NOT NULL
);

CREATE INDEX browser_attempts_by_expiry ON browser_attempts (expires_at);
CREATE INDEX browser_attempts_by_realm ON browser_attempts (realm, expires_at);
