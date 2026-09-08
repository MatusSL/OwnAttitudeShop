CREATE TABLE processed_requests
(
    id         UUID PRIMARY KEY     DEFAULT gen_random_uuid(),
    key        VARCHAR,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
)