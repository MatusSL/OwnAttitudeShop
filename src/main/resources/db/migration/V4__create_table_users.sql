CREATE TYPE role AS ENUM (
    'ADMIN',
    'USER'
    );

CREATE TABLE users
(
    id            UUID PRIMARY KEY     DEFAULT gen_random_uuid(),
    display_name  VARCHAR     NOT NULL,
    password_hash VARCHAR     NOT NULL,
    email         VARCHAR     NOT NULL,
    role          role        NOT NULL DEFAULT 'USER',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_email UNIQUE (email)
)