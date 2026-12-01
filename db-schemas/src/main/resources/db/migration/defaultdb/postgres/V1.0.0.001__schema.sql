DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'datastore_blue') THEN
        CREATE ROLE datastore_blue WITH LOGIN PASSWORD '${datastore.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'datastore_green') THEN
        CREATE ROLE datastore_green WITH LOGIN PASSWORD '${datastore.password.green}';
    END IF;
END
$$;

CREATE DATABASE datastore WITH OWNER = datastore_blue;
GRANT ALL PRIVILEGES ON DATABASE datastore TO datastore_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "datastore.public"); they must be run while connected to the datastore database.
