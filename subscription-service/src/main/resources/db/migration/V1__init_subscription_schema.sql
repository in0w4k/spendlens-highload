CREATE TABLE subscriptions (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    merchant VARCHAR(128) NOT NULL,
    amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    billing_cycle_days INT NOT NULL,
    occurrences_count INT NOT NULL,
    last_charged_date DATE NOT NULL,
    next_charge_date DATE NOT NULL,
    status VARCHAR(24) NOT NULL,
    CONSTRAINT uq_subscriptions_user_merchant UNIQUE (user_id, merchant)
);

CREATE TABLE expense_occurrences (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    merchant_normalized VARCHAR(128) NOT NULL,
    amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_occurrences_user_merchant ON expense_occurrences (user_id, merchant_normalized);

CREATE TABLE processed_events (
    event_id VARCHAR(64) PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);
