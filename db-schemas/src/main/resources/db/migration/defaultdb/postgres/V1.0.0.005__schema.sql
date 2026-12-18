DO
$$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'user_blue') THEN
        CREATE ROLE user_blue WITH LOGIN PASSWORD '${user.password.blue}';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'user_green') THEN
        CREATE ROLE user_green WITH LOGIN PASSWORD '${user.password.green}';
    END IF;
END
$$;

-- "user" is a reserved word in PostgreSQL, so the name is always quoted here. A JDBC URL names it plainly (/user).
CREATE DATABASE "user" WITH OWNER = user_blue;
GRANT ALL PRIVILEGES ON DATABASE "user" TO user_green WITH GRANT OPTION;

-- Schema-level default privileges cannot be set across databases in PostgreSQL
-- (there is no "user".public); they must be run while connected to the user database.
