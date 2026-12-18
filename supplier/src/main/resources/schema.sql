CREATE TABLE IF NOT EXISTS products (
    id BIGINT PRIMARY KEY, supplier VARCHAR(90), name VARCHAR(120),
    price NUMERIC(12,2) NOT NULL, stock INTEGER NOT NULL CHECK(stock >= 0)
);
INSERT INTO products VALUES (1,'North Farm','Apples',125.50,90),
                            (2,'Dairy','Milk',89.90,42)
ON CONFLICT (id) DO NOTHING;
