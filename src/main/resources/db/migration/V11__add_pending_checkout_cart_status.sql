ALTER TYPE cart_status ADD VALUE 'CHECKOUT_PENDING';

-- The enum restricts valid values; the original check listed only three statuses.
ALTER TABLE carts DROP CONSTRAINT carts_status_check;
