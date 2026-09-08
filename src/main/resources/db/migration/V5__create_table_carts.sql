CREATE TYPE cart_status AS ENUM (
    'ACTIVE',
    'CHECKED_OUT',
    'ABANDONED'
    );

CREATE TABLE carts
(
    id         UUID PRIMARY KEY     DEFAULT gen_random_uuid(),
    user_id    UUID        NOT NULL REFERENCES users (id),
    status     cart_status NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'CHECKED_OUT', 'ABANDONED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uq_active_cart_per_user
    ON carts (user_id)
    WHERE status = 'ACTIVE';
