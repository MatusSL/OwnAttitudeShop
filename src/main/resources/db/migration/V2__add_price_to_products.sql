ALTER TABLE products
ADD COLUMN price NUMERIC(12, 2) NOT NULL CHECK (price >= 0);

ALTER TABLE product_variants
DROP COLUMN price;