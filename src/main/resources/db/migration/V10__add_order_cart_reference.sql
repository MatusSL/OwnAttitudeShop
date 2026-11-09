-- Historical orders cannot reliably be matched to their original carts.
-- Leave their reference NULL; new orders should supply the cart they snapshot.
ALTER TABLE orders
    ADD COLUMN cart_id UUID;

ALTER TABLE orders
    ADD CONSTRAINT fk_orders_cart_id
        FOREIGN KEY (cart_id) REFERENCES carts (id);

CREATE INDEX idx_orders_cart_id ON orders (cart_id);
