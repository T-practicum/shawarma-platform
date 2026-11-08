--liquibase formatted sql

--changeset shawarma:20261107123843-shared-dev-fixtures context:@dev
-- Данные для отдельной dev-базы. Пароль всех учётных записей: shawarma-dev.
WITH dev_password AS (
    SELECT '$argon2id$v=19$m=12288,t=3,p=1$FF7PfbZUO8DeR5k6Vc7qmw$ZG3BIYAp6Vh9E+9DcHRc7Ay2+yGglcsCwtgTKH/iybg' AS hash
), new_places AS (
    INSERT INTO places (name, address, status, rating, opening_time, closing_time, created_at)
    VALUES
        ('у Вуза', 'Учебный адрес, 1', 'OPEN', 4.5, '09:00', '23:00', TIMESTAMPTZ '2026-01-15 07:00:00+00'),
        ('у Т-Хаба', 'Учебный адрес, 2', 'OPEN', 4.8, '10:00', '22:00', TIMESTAMPTZ '2026-01-15 07:00:00+00')
    RETURNING id, name
), new_employees AS (
    INSERT INTO employees (place_id, username, password_hash, full_name, role, is_active, created_at)
    SELECT p.id, 'dev_' || CASE p.name WHEN 'у Вуза' THEN 'vuz' ELSE 'hub' END || '_' || e.login,
           d.hash, e.full_name, e.role, TRUE, TIMESTAMPTZ '2026-01-15 07:00:00+00'
    FROM new_places p CROSS JOIN dev_password d
    CROSS JOIN (VALUES ('cook', 'Тестовый повар', 'COOK'),
                       ('manager', 'Тестовый менеджер', 'MANAGER')) AS e(login, full_name, role)
    RETURNING id
), new_menu AS (
    INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
    SELECT p.id, m.name, 'Блюдо для разработки', m.price, m.category, m.available, m.archived, m.cooking_time
    FROM new_places p
    CROSS JOIN (VALUES
        ('Шаурма классическая', 250.00, 'SHAWARMA', TRUE, FALSE, 10),
        ('Морс', 80.00, 'DRINKS', FALSE, FALSE, 1),
        ('Старая закуска', 100.00, 'SNACKS', FALSE, TRUE, 5)
    ) AS m(name, price, category, available, archived, cooking_time)
    RETURNING id, place_id, name, base_price, is_available
), new_modifiers AS (
    INSERT INTO modifiers (menu_item_id, name, price, type, is_available)
    SELECT m.id, v.name, v.price, v.type, v.available
    FROM new_menu m
    CROSS JOIN (VALUES ('Соус', 0.10, 'ADDON', TRUE),
                       ('Без лука', 0.00, 'EXCLUSION', TRUE),
                       ('Сыр', 30.00, 'ADDON', FALSE)) AS v(name, price, type, available)
    WHERE m.is_available
    RETURNING id
), new_user AS (
    INSERT INTO users (phone, password_hash, name, created_at)
    SELECT '+79000000001', hash, 'Тестовый клиент', TIMESTAMPTZ '2026-01-15 07:00:00+00'
    FROM dev_password
    RETURNING id, name
), new_orders AS (
    INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, order_type, created_at)
    SELECT u.id, u.name, p.id, CASE p.name WHEN 'у Вуза' THEN 500.20 ELSE 250.00 END,
           'ACCEPTED', 'PICKUP', TIMESTAMPTZ '2026-01-15 08:00:00+00'
    FROM new_user u CROSS JOIN new_places p
    RETURNING id, place_id, total_amount
)
INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal, modifiers_snapshot)
SELECT o.id, m.id, m.name, m.base_price, CASE p.name WHEN 'у Вуза' THEN 2 ELSE 1 END, o.total_amount,
       CASE p.name WHEN 'у Вуза' THEN
           '[{"type":"ADDON","name":"Соус","price":0.10},{"type":"EXCLUSION","name":"Без лука","price":0.00}]'::jsonb
           ELSE NULL END
FROM new_orders o JOIN new_places p ON p.id = o.place_id
JOIN new_menu m ON m.place_id = o.place_id AND m.is_available;
