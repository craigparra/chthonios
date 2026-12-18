DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'inbox_blue') THEN
        CREATE ROLE inbox_blue WITH LOGIN PASSWORD '${inbox.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'inbox_green') THEN
        CREATE ROLE inbox_green WITH LOGIN PASSWORD '${inbox.password.green}';
    END IF;
END
$$;

CREATE DATABASE inbox WITH OWNER = inbox_blue;
GRANT ALL PRIVILEGES ON DATABASE inbox TO inbox_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "inbox.public"); they must be run while connected to the inbox database.
