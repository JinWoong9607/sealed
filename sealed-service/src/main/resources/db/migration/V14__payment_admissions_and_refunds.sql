CREATE TABLE payment_admissions (
    gift_id BIGINT PRIMARY KEY REFERENCES sealed_gifts(id) ON DELETE CASCADE,
    token UUID NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed BOOLEAN NOT NULL DEFAULT false
);

CREATE TABLE mock_pg_refunds (
    payment_id UUID PRIMARY KEY REFERENCES mock_pg_receipts(payment_id),
    refunded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX refund_recovery ON payments(updated_at, id) WHERE status='REFUND_PENDING';
