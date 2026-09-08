CREATE TYPE image_type AS ENUM (
    'COVER',
    'GALLERY'
    );

CREATE TABLE product_images
(
    id         UUID PRIMARY KEY      DEFAULT gen_random_uuid(),
    product_id UUID         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    type       image_type   NOT NULL,

    file_name  VARCHAR      NOT NULL,
    file_type  VARCHAR      NOT NULL,

    alt_text   VARCHAR(255) NOT NULL,
    sort_order INTEGER      NOT NULL DEFAULT 0 CHECK (sort_order >= 0),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uq_product_images_one_cover
    ON product_images (product_id)
    WHERE type = 'COVER';

CREATE INDEX idx_product_images_gallery
    ON product_images (product_id, sort_order)
    WHERE type = 'GALLERY';