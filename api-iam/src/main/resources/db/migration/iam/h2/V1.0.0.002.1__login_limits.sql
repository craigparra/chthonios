-- Count attempts before calling the directory, including simultaneous requests on other replicas.
CREATE TABLE browser_login_limits
(
    account_digest VARCHAR(43) PRIMARY KEY,
    attempts       INTEGER NOT NULL,
    expires_at     BIGINT NOT NULL
);

CREATE INDEX browser_login_limits_expiry ON browser_login_limits (expires_at);
