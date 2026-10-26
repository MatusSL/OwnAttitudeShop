ALTER TABLE orders ADD COLUMN idempotency_key UUID;

UPDATE orders
SET idempotency_key = gen_random_uuid()
WHERE idempotency_key IS NULL;

ALTER TABLE orders
    ALTER COLUMN idempotency_key SET NOT NULL;

ALTER TABLE orders
    ADD CONSTRAINT uk_orders_user_id_idempotency_key
        UNIQUE (user_id, idempotency_key);
