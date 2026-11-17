-- Account ownership is optional; buyer details belong to the order itself.
ALTER TABLE orders ALTER COLUMN user_id DROP NOT NULL;

-- Orders exist before Stripe collects these details. Historical orders also
-- lack a checkout snapshot, so these columns must remain nullable.
-- Do not backfill from current profiles: they may differ from the original buyer.
ALTER TABLE orders
    ADD COLUMN buyer_name VARCHAR(255),
    ADD COLUMN buyer_email VARCHAR(320),
    ADD COLUMN buyer_phone VARCHAR(50),
    ADD COLUMN shipping_name VARCHAR(255),
    ADD COLUMN shipping_address_line1 VARCHAR(255),
    ADD COLUMN shipping_address_line2 VARCHAR(255),
    ADD COLUMN shipping_city VARCHAR(255),
    ADD COLUMN shipping_state VARCHAR(255),
    ADD COLUMN shipping_postal_code VARCHAR(20),
    ADD COLUMN shipping_country VARCHAR(2);
