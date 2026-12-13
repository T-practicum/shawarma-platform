--liquibase formatted sql

--changeset shawarma:20261204090000-shared-refresh-sessions
CREATE TABLE refresh_sessions (
    id UUID PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE CASCADE,
    employee_id BIGINT REFERENCES employees(id) ON DELETE CASCADE,
    current_token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    absolute_expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT chk_refresh_sessions_owner CHECK (num_nonnulls(user_id, employee_id) = 1),
    CONSTRAINT chk_refresh_sessions_expiration CHECK (expires_at <= absolute_expires_at)
);

CREATE TABLE refresh_session_tokens (
    token_hash VARCHAR(64) PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES refresh_sessions(id) ON DELETE CASCADE
);

CREATE INDEX idx_refresh_sessions_expires_at ON refresh_sessions(expires_at);
CREATE INDEX idx_refresh_sessions_user_id ON refresh_sessions(user_id) WHERE user_id IS NOT NULL;
CREATE INDEX idx_refresh_sessions_employee_id ON refresh_sessions(employee_id) WHERE employee_id IS NOT NULL;
CREATE INDEX idx_refresh_session_tokens_session_id ON refresh_session_tokens(session_id);
--rollback DROP TABLE refresh_session_tokens;
--rollback DROP TABLE refresh_sessions;
