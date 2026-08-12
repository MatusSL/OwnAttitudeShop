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

CREATE TABLE products (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(200) NOT NULL CHECK (length(trim(name)) > 0),
    size product_size NOT NULL,
    price NUMERIC(12, 2) NOT NULL CHECK ( price >= 0 ),
    description TEXT,
    category product_category NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE product_images (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    product_id UUID NOT NULL

    REFERENCES products(id)
        ON DELETE CASCADE,

    image_key TEXT NOT NULL,

    alt_text VARCHAR(255),

    sort_order INT NOT NULL DEFAULT 0,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_product_images_product_id
    ON product_images(product_id);