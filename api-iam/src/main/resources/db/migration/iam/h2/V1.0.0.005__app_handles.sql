-- A realm logout or expiry cleanup removes every child reference.
CREATE TABLE browser_app_handles
(
    handle_digest VARCHAR(43) PRIMARY KEY,
    session_id    VARCHAR(43) NOT NULL REFERENCES browser_sessions(id) ON DELETE CASCADE,
    application   TEXT NOT NULL,
    machine       TEXT NOT NULL,
    audience      TEXT NOT NULL,
    issuer        TEXT NOT NULL,
    callback      TEXT NOT NULL
);

CREATE INDEX browser_app_parent ON browser_app_handles (session_id);
