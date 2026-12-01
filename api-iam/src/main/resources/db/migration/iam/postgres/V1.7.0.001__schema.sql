CREATE TABLE tokens
(
    Id         VARCHAR(512) NOT NULL,
    Subject    VARCHAR(256) NOT NULL,
    Name       VARCHAR(256) NOT NULL,
    Digest     VARCHAR(1024) NOT NULL,
    Expires    BIGINT NOT NULL,
    Revoked    BOOLEAN NOT NULL,
    PRIMARY KEY (Id)
);

CREATE TABLE token_roles
(
    Id         VARCHAR(512) NOT NULL,
    Role       VARCHAR(256) NOT NULL,
    PRIMARY KEY (Id, Role)
);

CREATE TABLE token_audience
(
    Id         VARCHAR(512) NOT NULL,
    Url       VARCHAR(256) NOT NULL,
    PRIMARY KEY (Id, Url)
);