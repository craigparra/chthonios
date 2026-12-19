DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notify_blue') THEN
        CREATE ROLE notify_blue WITH LOGIN PASSWORD '${notify.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'notify_green') THEN
        CREATE ROLE notify_green WITH LOGIN PASSWORD '${notify.password.green}';
    END IF;
END
$$;

CREATE DATABASE notify WITH OWNER = notify_blue;
GRANT ALL PRIVILEGES ON DATABASE notify TO notify_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "notify.public"); they must be run while connected to the notify database.
