CREATE TABLE IF NOT EXISTS sku_stock (
    sku_id VARCHAR(64) PRIMARY KEY,
    available INT NOT NULL
);

CREATE TABLE IF NOT EXISTS seckill_orders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    sku_id VARCHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS seckill_idempotency (
    request_id VARCHAR(64) PRIMARY KEY,
    order_id BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS seckill_user_quota (
    user_id VARCHAR(64) NOT NULL,
    sku_id VARCHAR(64) NOT NULL,
    PRIMARY KEY (user_id, sku_id)
);
