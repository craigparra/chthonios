CREATE USER IF NOT EXISTS datastore_blue WITH PASSWORD '${datastore.password.blue}';
CREATE USER IF NOT EXISTS datastore_green WITH PASSWORD '${datastore.password.green}';
CREATE DATABASE IF NOT EXISTS datastore WITH OWNER = datastore_blue;
GRANT ALL ON DATABASE datastore to datastore_green WITH GRANT OPTION;
show databases;