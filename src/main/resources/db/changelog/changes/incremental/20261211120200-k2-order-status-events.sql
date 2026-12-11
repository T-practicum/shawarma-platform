--liquibase formatted sql

--changeset shawarma:20261211120200-k2-order-status-events
CREATE TABLE order_status_event_cursor (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    last_event_id BIGINT NOT NULL CHECK (last_event_id >= 0)
);
INSERT INTO order_status_event_cursor (id, last_event_id) VALUES (1, 0);

CREATE TABLE order_status_events (
    event_id BIGINT PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id),
    status VARCHAR(30) NOT NULL CHECK (status IN ('COOKING', 'READY', 'COMPLETED', 'CANCELLED')),
    occurred_at TIMESTAMPTZ NOT NULL,
    cancellation_reason VARCHAR(50),
    CHECK ((status = 'CANCELLED') = (cancellation_reason IS NOT NULL))
);
CREATE INDEX idx_order_status_events_order ON order_status_events(order_id);
