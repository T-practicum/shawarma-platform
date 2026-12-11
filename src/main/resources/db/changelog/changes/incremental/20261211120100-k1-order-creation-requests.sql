--liquibase formatted sql

--changeset shawarma:20261211120100-k1-order-creation-requests
CREATE TABLE order_creation_requests (
    user_id BIGINT NOT NULL REFERENCES users(id),
    idempotency_key UUID NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, idempotency_key)
);
CREATE INDEX idx_order_creation_requests_order ON order_creation_requests(order_id);
