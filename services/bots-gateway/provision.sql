\set ON_ERROR_STOP on
\getenv gateway_password GATEWAY_DB_PASSWORD
SELECT format('CREATE ROLE bots_gateway LOGIN PASSWORD %L', :'gateway_password') WHERE NOT EXISTS (
    SELECT FROM pg_roles WHERE rolname = 'bots_gateway'
) \gexec
SELECT 'CREATE DATABASE bots_gateway OWNER bots_gateway' WHERE NOT EXISTS (
    SELECT FROM pg_database WHERE datname = 'bots_gateway'
) \gexec
