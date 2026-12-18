-- A stable ID tells a database user from a later user of the same name. The default is volatile, so each user who
-- already exists gets their own ID as the column is added, and every insert generates one. One statement, with no
-- separate backfill, also suits CockroachDB, which cannot write to a column added in the same transaction.
ALTER TABLE realm_users ADD COLUMN user_id UUID NOT NULL DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX realm_users_user_id ON realm_users (realm, user_id);
