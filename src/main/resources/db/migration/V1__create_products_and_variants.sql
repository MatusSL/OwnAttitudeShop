CREATE TABLE products (
      id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
      slug VARCHAR(160) NOT NULL UNIQUE,
      name VARCHAR(200) NOT NULL CHECK (length(trim(name)) > 0),
      description TEXT,
      active BOOLEAN NOT NULL DEFAULT TRUE,
      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE product_variants (
      id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
      product_id UUID NOT NULL
          REFERENCES products(id)
              ON DELETE RESTRICT,

      sku VARCHAR(80) NOT NULL UNIQUE,
      size_code VARCHAR(20) NOT NULL
          CHECK (length(trim(size_code)) > 0),
      color_name VARCHAR(80) NOT NULL
          CHECK (length(trim(color_name)) > 0),

      price NUMERIC(12, 2) NOT NULL
          CHECK (price >= 0),
      stock_quantity INTEGER NOT NULL DEFAULT 0
          CHECK (stock_quantity >= 0),

      active BOOLEAN NOT NULL DEFAULT TRUE,
      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

      UNIQUE (product_id, size_code, color_name)
);

CREATE INDEX idx_product_variants_product_id
    ON product_variants(product_id);