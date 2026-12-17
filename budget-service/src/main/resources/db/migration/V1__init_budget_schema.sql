CREATE TABLE budgets (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    monthly_limit NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_budgets_user_category UNIQUE (user_id, category)
);

CREATE INDEX idx_budgets_user_id ON budgets (user_id);

CREATE TABLE spending_stats (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    year_month VARCHAR(7) NOT NULL,
    total_personal_spent NUMERIC(14, 2) NOT NULL,
    tx_count INT NOT NULL,
    average_tx_amount NUMERIC(14, 2) NOT NULL,
    projected_monthly_spend NUMERIC(14, 2) NOT NULL,
    estimated_days_left INT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_spending_stats_user_cat_month UNIQUE (user_id, category, year_month)
);

CREATE INDEX idx_spending_stats_user_month ON spending_stats (user_id, year_month);

CREATE TABLE processed_events (
    event_id VARCHAR(64) PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);
