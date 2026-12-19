CREATE TABLE products (
    id                  BIGSERIAL PRIMARY KEY,
    name                VARCHAR(255)   NOT NULL,
    unit_price          NUMERIC(12, 2) NOT NULL CHECK (unit_price >= 0),
    available_inventory INT            NOT NULL CHECK (available_inventory >= 0),
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE TABLE carts (
    id         UUID PRIMARY KEY,
    status     VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'CHECKED_OUT')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE cart_items (
    id         BIGSERIAL PRIMARY KEY,
    cart_id    UUID   NOT NULL REFERENCES carts (id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products (id),
    quantity   INT    NOT NULL CHECK (quantity > 0),
    CONSTRAINT uq_cart_items_cart_product UNIQUE (cart_id, product_id)
);

CREATE TABLE orders (
    id              UUID PRIMARY KEY,
    order_number    BIGSERIAL UNIQUE NOT NULL,
    cart_id         UUID UNIQUE      NOT NULL REFERENCES carts (id),
    subtotal        NUMERIC(12, 2)   NOT NULL CHECK (subtotal >= 0),
    discount_amount NUMERIC(12, 2)   NOT NULL CHECK (discount_amount >= 0),
    final_total     NUMERIC(12, 2)   NOT NULL CHECK (final_total >= 0),
    coupon_code     VARCHAR(50),
    status          VARCHAR(20)      NOT NULL CHECK (status IN ('PLACED')),
    created_at      TIMESTAMPTZ      NOT NULL DEFAULT NOW()
);

CREATE TABLE order_items (
    id                    BIGSERIAL PRIMARY KEY,
    order_id              UUID           NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    product_id            BIGINT         NOT NULL REFERENCES products (id),
    product_name_snapshot VARCHAR(255)   NOT NULL,
    unit_price_snapshot   NUMERIC(12, 2) NOT NULL CHECK (unit_price_snapshot >= 0),
    quantity              INT            NOT NULL CHECK (quantity > 0),
    line_total            NUMERIC(12, 2) NOT NULL CHECK (line_total >= 0)
);

CREATE TABLE coupons (
    id                     BIGSERIAL PRIMARY KEY,
    code                   VARCHAR(50) UNIQUE NOT NULL,
    discount_percent       NUMERIC(5, 2)      NOT NULL CHECK (discount_percent > 0 AND discount_percent <= 100),
    milestone_order_number INT UNIQUE         NOT NULL CHECK (milestone_order_number > 0),
    status                 VARCHAR(20)        NOT NULL CHECK (status IN ('AVAILABLE', 'REDEEMED')),
    redeemed_order_id      UUID REFERENCES orders (id),
    created_at             TIMESTAMPTZ        NOT NULL DEFAULT NOW(),
    redeemed_at            TIMESTAMPTZ
);

CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    cart_id         UUID        NOT NULL,
    order_id        UUID        NOT NULL REFERENCES orders (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_cart_items_cart_id ON cart_items (cart_id);
CREATE INDEX idx_order_items_order_id ON order_items (order_id);
CREATE INDEX idx_order_items_product_id ON order_items (product_id);
CREATE INDEX idx_coupons_status ON coupons (status);
CREATE INDEX idx_orders_status ON orders (status);
