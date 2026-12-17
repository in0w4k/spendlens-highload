CREATE TABLE shared_debts (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    friend_name VARCHAR(64) NOT NULL,
    total_owed NUMERIC(14, 2) NOT NULL,
    total_repaid NUMERIC(14, 2) NOT NULL,
    remaining_balance NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    status VARCHAR(24) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_shared_debts_user_friend UNIQUE (user_id, friend_name)
);

CREATE INDEX idx_shared_debts_user_status ON shared_debts (user_id, status);

CREATE TABLE repayments (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    friend_name VARCHAR(64) NOT NULL,
    amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    note VARCHAR(256),
    repaid_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_repayments_user_repaid_at ON repayments (user_id, repaid_at DESC);

CREATE TABLE processed_events (
    event_id VARCHAR(64) PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);
