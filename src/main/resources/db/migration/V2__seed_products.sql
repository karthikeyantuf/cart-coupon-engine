INSERT INTO products (id, name, unit_price, available_inventory, created_at, updated_at)
VALUES
    (1, 'Mechanical Keyboard', 120.00, 10, NOW(), NOW()),
    (2, 'Wireless Mouse', 45.50, 15, NOW(), NOW()),
    (3, 'USB-C Hub', 35.00, 8, NOW(), NOW()),
    (4, '4K Monitor', 399.99, 2, NOW(), NOW()),
    (5, 'Desk Mat', 25.00, 20, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

SELECT setval(pg_get_serial_sequence('products', 'id'), COALESCE((SELECT MAX(id) FROM products), 1), true);
