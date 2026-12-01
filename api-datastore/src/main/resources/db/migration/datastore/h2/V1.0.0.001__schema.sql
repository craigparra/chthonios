CREATE TABLE namespace_datastore
(
    Id          VARCHAR(512)  NOT NULL,
    Namespace   VARCHAR(1024) NOT NULL,
    Data        BLOB          NOT NULL,
    PRIMARY KEY (Id, Namespace)
);

CREATE TABLE namespace_sequence
(
    Namespace   VARCHAR(1024) NOT NULL,
    Type        VARCHAR(1024) NOT NULL,
    Data        VARCHAR(4096) NOT NULL,
    PRIMARY KEY (Namespace, Type)
);

CREATE TABLE namespace_digest
(
    Namespace   VARCHAR(1024) NOT NULL,
    Digest      VARCHAR(512)  NOT NULL,
    PRIMARY KEY (Namespace, Digest)
);
