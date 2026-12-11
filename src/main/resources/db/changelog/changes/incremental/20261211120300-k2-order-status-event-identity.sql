--liquibase formatted sql

--changeset shawarma:20261211120300-k2-order-status-event-identity
ALTER TABLE order_status_events
    ADD COLUMN event_uuid UUID NOT NULL DEFAULT gen_random_uuid() UNIQUE;
