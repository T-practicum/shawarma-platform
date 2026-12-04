--liquibase formatted sql

--changeset shawarma:20261204134000-k2-place-coordinates
ALTER TABLE places
    ADD COLUMN latitude NUMERIC(9,6),
    ADD COLUMN longitude NUMERIC(9,6),
    ADD CONSTRAINT chk_places_coordinates CHECK (
        num_nonnulls(latitude, longitude) IN (0, 2)
        AND latitude BETWEEN -90 AND 90
        AND longitude BETWEEN -180 AND 180
    );
--rollback ALTER TABLE places DROP CONSTRAINT chk_places_coordinates, DROP COLUMN latitude, DROP COLUMN longitude;
