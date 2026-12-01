DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'iam_blue') THEN
        CREATE ROLE iam_blue WITH LOGIN PASSWORD '${iam.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'iam_green') THEN
        CREATE ROLE iam_green WITH LOGIN PASSWORD '${iam.password.green}';
    END IF;
END
$$;

CREATE DATABASE iam WITH OWNER = iam_blue;
GRANT ALL PRIVILEGES ON DATABASE iam TO iam_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "iam.public"); they must be run while connected to the iam database.
