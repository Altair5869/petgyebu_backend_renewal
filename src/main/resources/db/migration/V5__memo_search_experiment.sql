CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX ix_expenses_memo_trgm ON expenses USING gin (memo gin_trgm_ops);

CREATE TABLE search_outbox (
    id bigserial PRIMARY KEY,
    expense_id bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    processed_at timestamptz
);

CREATE INDEX ix_search_outbox_pending ON search_outbox (id) WHERE processed_at IS NULL;
