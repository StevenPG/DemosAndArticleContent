CREATE TABLE IF NOT EXISTS orders (
    run_date DATE           NOT NULL,
    order_id BIGINT         NOT NULL,
    customer VARCHAR(100)   NOT NULL,
    amount   NUMERIC(10, 2) NOT NULL
);

CREATE TABLE IF NOT EXISTS daily_report (
    run_date    DATE   NOT NULL,
    order_count BIGINT NOT NULL,
    batch       VARCHAR(20) NOT NULL
);
