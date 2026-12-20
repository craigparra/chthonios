-- One revision for each list that every write needs. A change to a list raises
-- its revision in the same transaction, so a server can tell whether its copy
-- is current.
CREATE TABLE type_revision (list VARCHAR(32) PRIMARY KEY, revision BIGINT NOT NULL);
INSERT INTO type_revision VALUES ('schemas', 0);
INSERT INTO type_revision VALUES ('kinds', 0);
INSERT INTO type_revision VALUES ('aliases', 0);
