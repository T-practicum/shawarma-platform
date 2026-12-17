--liquibase formatted sql

--changeset shawarma:20261217090000-shared-promo-once-per-user
ALTER TABLE promo_codes ADD COLUMN once_per_user BOOLEAN NOT NULL DEFAULT FALSE;

--rollback ALTER TABLE promo_codes DROP COLUMN once_per_user;
