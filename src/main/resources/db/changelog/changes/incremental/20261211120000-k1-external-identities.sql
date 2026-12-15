--liquibase formatted sql

--changeset shawarma:20261211120000-k1-external-identities
ALTER TABLE users ALTER COLUMN phone DROP NOT NULL, ALTER COLUMN password_hash DROP NOT NULL;

CREATE TABLE customer_external_identities (
    issuer VARCHAR(128) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (issuer, subject)
);
CREATE INDEX idx_customer_external_identities_user ON customer_external_identities(user_id);
