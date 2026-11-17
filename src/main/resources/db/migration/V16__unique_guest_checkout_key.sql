CREATE UNIQUE INDEX uk_orders_guest_idempotency_key
    ON orders (idempotency_key) WHERE user_id IS NULL;
