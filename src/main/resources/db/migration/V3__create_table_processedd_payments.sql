CREATE TABLE processed_requests
(
    id              UUID PRIMARY KEY     DEFAULT gen_random_uuid(),
    idempotency_key VARCHAR     NOT NULL UNIQUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
)