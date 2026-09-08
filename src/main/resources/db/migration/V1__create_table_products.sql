CREATE TYPE product_category AS ENUM (
    'TSHIRT',
    'HOODIE',
    'SWEATPANTS',
    'CAP',
    'HAT',
    'ACCESSORY'
    );

CREATE TYPE product_size AS ENUM (
    'SMALL',
    'MEDIUM',
    'LARGE',
    'XLARGE',
    'XXLARGE'
    );

CREATE TABLE products
(
    id          UUID PRIMARY KEY          DEFAULT gen_random_uuid(),
    name        VARCHAR(200)     NOT NULL CHECK (length(trim(name)) > 0),
    price       NUMERIC(12, 2)   NOT NULL CHECK ( price >= 0 ),
    size        product_size     NOT NULL,
    weight      NUMERIC(10, 2)   NOT NULL CHECK ( weight >= 0 ),
    stock       INTEGER          NOT NULL CHECK ( stock >= 0 ),
    description TEXT             NOT NULL,
    category    product_category NOT NULL,
    created_at  TIMESTAMPTZ      NOT NULL DEFAULT CURRENT_TIMESTAMP
);
