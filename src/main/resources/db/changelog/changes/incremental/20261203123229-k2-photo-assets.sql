--liquibase formatted sql

--changeset shawarma:20261203123229-k2-photo-assets
ALTER TABLE menu_items ADD CONSTRAINT uq_menu_items_place_id_id UNIQUE (place_id, id);

CREATE TABLE media_assets (
    id UUID PRIMARY KEY,
    place_id BIGINT NOT NULL REFERENCES places(id) ON DELETE RESTRICT,
    menu_item_id BIGINT,
    cover_place_id BIGINT GENERATED ALWAYS AS (CASE WHEN menu_item_id IS NULL THEN place_id END) STORED,
    uploaded_by_employee_id BIGINT NOT NULL REFERENCES employees(id) ON DELETE RESTRICT,
    object_key VARCHAR(1024) NOT NULL UNIQUE,
    content_type VARCHAR(30) NOT NULL,
    size_bytes BIGINT NOT NULL,
    width INTEGER NOT NULL,
    height INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_media_assets_menu_item FOREIGN KEY (place_id, menu_item_id) REFERENCES menu_items(place_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_media_assets_cover_place_id_id UNIQUE (cover_place_id, id),
    CONSTRAINT uq_media_assets_menu_item_id_id UNIQUE (menu_item_id, id),
    CONSTRAINT chk_media_assets_object_key CHECK (octet_length(object_key) BETWEEN 1 AND 1024),
    CONSTRAINT chk_media_assets_content_type CHECK (content_type IN ('image/jpeg', 'image/png')),
    CONSTRAINT chk_media_assets_dimensions CHECK (size_bytes > 0 AND width > 0 AND height > 0),
    CONSTRAINT chk_media_assets_status CHECK (status IN ('PENDING', 'READY', 'DELETE_PENDING'))
);

CREATE INDEX idx_media_assets_cleanup ON media_assets (status, updated_at)
    WHERE status IN ('PENDING', 'DELETE_PENDING');

ALTER TABLE places
    ADD COLUMN photo_id UUID,
    ADD CONSTRAINT fk_places_photo FOREIGN KEY (id, photo_id) REFERENCES media_assets(cover_place_id, id) ON DELETE RESTRICT;

ALTER TABLE menu_items
    ADD COLUMN photo_id UUID,
    ADD CONSTRAINT fk_menu_items_photo FOREIGN KEY (id, photo_id) REFERENCES media_assets(menu_item_id, id) ON DELETE RESTRICT;

--rollback ALTER TABLE menu_items DROP COLUMN photo_id;
--rollback ALTER TABLE places DROP COLUMN photo_id;
--rollback DROP TABLE media_assets;
--rollback ALTER TABLE menu_items DROP CONSTRAINT uq_menu_items_place_id_id;
