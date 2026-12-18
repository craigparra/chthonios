-- A stable ID tells a database user from a later user of the same name. Users who already exist get one here, and
-- every insert generates its own.
ALTER TABLE realm_users ADD COLUMN user_id UUID;
UPDATE realm_users SET user_id = RANDOM_UUID() WHERE user_id IS NULL;
ALTER TABLE realm_users ALTER COLUMN user_id SET DEFAULT RANDOM_UUID();
ALTER TABLE realm_users ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE realm_users ADD CONSTRAINT realm_users_user_id UNIQUE (realm, user_id);
