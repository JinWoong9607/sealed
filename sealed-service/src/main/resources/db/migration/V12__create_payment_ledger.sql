CREATE TABLE payments (
    id UUID PRIMARY KEY,
    gift_id BIGINT NOT NULL REFERENCES sealed_gifts(id),
    idempotency_key TEXT NOT NULL CHECK (btrim(idempotency_key) <> ''),
    amount BIGINT NOT NULL CHECK (amount > 0),
    status TEXT NOT NULL CHECK (status IN (
        'PROCESSING', 'UNKNOWN', 'FAILED', 'PAID', 'REFUND_PENDING', 'REFUNDED'
    )),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (gift_id, idempotency_key)
);

-- A refund does not make the same gift payable again.
CREATE UNIQUE INDEX payments_one_non_failed_per_gift
    ON payments (gift_id) WHERE status <> 'FAILED';
