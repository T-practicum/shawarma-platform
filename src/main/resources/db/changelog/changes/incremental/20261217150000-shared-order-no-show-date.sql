--liquibase formatted sql

--changeset shawarma:20261217150000-shared-order-no-show-date
-- Только для новых неявок. Старые отмены не должны ограничивать оформление задним числом.
ALTER TABLE orders ADD COLUMN no_show_date DATE,
    ADD CONSTRAINT chk_orders_no_show_date CHECK (
        no_show_date IS NULL OR
        (status = 'CANCELLED' AND cancellation_reason = 'CLIENT_NO_SHOW' AND ready_at IS NOT NULL)
    );

--rollback ALTER TABLE orders DROP COLUMN no_show_date;
