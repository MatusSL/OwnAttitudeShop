DROP INDEX idx_product_images_back_cover;

CREATE UNIQUE INDEX idx_product_images_back_cover
    ON product_images (product_id)
    WHERE type = 'BACK_COVER';