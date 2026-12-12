--liquibase formatted sql

--changeset shawarma:20261212120000-k1-messenger-owner
CREATE UNIQUE INDEX uq_customer_messenger_owner
    ON customer_external_identities (issuer, user_id, split_part(subject, ':', 1))
    WHERE subject LIKE 'telegram:%' OR subject LIKE 'max:%';
