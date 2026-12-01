DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'iac_blue') THEN
        CREATE ROLE iac_blue WITH LOGIN PASSWORD '${iac.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'iac_green') THEN
        CREATE ROLE iac_green WITH LOGIN PASSWORD '${iac.password.green}';
    END IF;
END
$$;

CREATE DATABASE iac WITH OWNER = iac_blue;
GRANT ALL PRIVILEGES ON DATABASE iac TO iac_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "iac.public"); they must be run while connected to the iac database.
