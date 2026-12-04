--liquibase formatted sql

--changeset shawarma:20261204090100-shared-expire-revoked-refresh-sessions
UPDATE refresh_sessions
SET expires_at = revoked_at
WHERE revoked_at < expires_at;
--rollback empty
