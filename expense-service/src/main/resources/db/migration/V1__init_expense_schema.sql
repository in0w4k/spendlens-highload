CREATE TABLE expenses (
    id BIGSERIAL NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    category VARCHAR(32) NOT NULL,
    merchant VARCHAR(128) NOT NULL,
    description VARCHAR(512) NOT NULL,
    raw_text VARCHAR(512),
    shared_with_csv VARCHAR(512),
    personal_share NUMERIC(14, 2),
    debtor_shares JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

CREATE TABLE expenses_2026_10 PARTITION OF expenses
    FOR VALUES FROM ('2026-10-01 00:00:00+00') TO ('2026-11-01 00:00:00+00');

CREATE TABLE expenses_2026_11 PARTITION OF expenses
    FOR VALUES FROM ('2026-11-01 00:00:00+00') TO ('2026-12-01 00:00:00+00');

CREATE TABLE expenses_2026_12 PARTITION OF expenses
    FOR VALUES FROM ('2026-12-01 00:00:00+00') TO ('2027-01-01 00:00:00+00');

CREATE TABLE expenses_2027_01 PARTITION OF expenses
    FOR VALUES FROM ('2027-01-01 00:00:00+00') TO ('2027-02-01 00:00:00+00');

CREATE TABLE expenses_default PARTITION OF expenses DEFAULT;

CREATE INDEX idx_expenses_user_created ON expenses (user_id, created_at DESC);
CREATE INDEX idx_expenses_user_cat_created ON expenses (user_id, category, created_at DESC);
CREATE INDEX idx_expenses_debtor_shares_gin ON expenses USING GIN (debtor_shares);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    aggregate_id VARCHAR(64) NOT NULL,
    topic VARCHAR(64) NOT NULL,
    partition_key VARCHAR(64) NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending ON outbox_events (created_at) WHERE status = 'PENDING';

CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    response_body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
