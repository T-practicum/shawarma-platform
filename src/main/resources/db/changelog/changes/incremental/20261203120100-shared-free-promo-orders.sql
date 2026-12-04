--liquibase formatted sql

--changeset shawarma:20261203120100-shared-free-promo-orders
ALTER TABLE orders
    DROP CONSTRAINT chk_orders_total_amount,
    ADD CONSTRAINT chk_orders_total_amount CHECK (total_amount > 0 OR (total_amount = 0 AND promo_code_id IS NOT NULL));

ALTER TABLE promo_codes
    DROP CONSTRAINT chk_promo_codes_discount,
    ADD CONSTRAINT chk_promo_codes_discount CHECK (
        scale(discount_value) <= 2 AND discount_value > 0 AND discount_value <= 99999999.99
        AND (discount_type = 'FIXED' OR (discount_type = 'PERCENT' AND discount_value <= 100))
    );

--rollback ALTER TABLE promo_codes DROP CONSTRAINT chk_promo_codes_discount, ADD CONSTRAINT chk_promo_codes_discount CHECK (scale(discount_value) <= 2 AND discount_value > 0 AND discount_value <= 99999999.99 AND (discount_type = 'FIXED' OR (discount_type = 'PERCENT' AND discount_value < 100)));
--rollback ALTER TABLE orders DROP CONSTRAINT chk_orders_total_amount, ADD CONSTRAINT chk_orders_total_amount CHECK (total_amount > 0);
