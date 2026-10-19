CREATE TYPE order_status AS ENUM (
    'PENDING_PAYMENT',
    'PAID',
    'CANCELLED'
    );

CREATE TABLE orders
(
    id                 UUID PRIMARY KEY        DEFAULT gen_random_uuid(),
    user_id            UUID           NOT NULL REFERENCES users (id),
    status             order_status   NOT NULL DEFAULT 'PENDING_PAYMENT',
    total              NUMERIC(12, 2) NOT NULL CHECK (total > 0),
    currency           VARCHAR(3)     NOT NULL CHECK (char_length(currency) = 3),
    payment_session_id VARCHAR(255) UNIQUE,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_orders_user_id ON orders (user_id);

CREATE TABLE order_items
(
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     UUID           NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    product_id   UUID           NOT NULL REFERENCES products (id),
    product_name VARCHAR(200)   NOT NULL,
    unit_price   NUMERIC(12, 2) NOT NULL CHECK (unit_price > 0),
    quantity     INTEGER        NOT NULL CHECK (quantity > 0)
);

CREATE INDEX idx_order_items_order_id ON order_items (order_id);
CREATE INDEX idx_order_items_product_id ON order_items (product_id);
