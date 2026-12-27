-- Existing reservations have already emitted sequence 1.
ALTER TABLE sealed_gifts ADD COLUMN payment_pending BOOLEAN NOT NULL DEFAULT false;

CREATE INDEX payment_recovery ON payments(updated_at, id)
    WHERE status IN ('UNKNOWN', 'PROCESSING');

-- Independent mock provider receipt. The merchant transaction must never roll it back.
CREATE TABLE mock_pg_receipts (
    payment_id UUID PRIMARY KEY,
    amount BIGINT NOT NULL CHECK (amount > 0),
    outcome TEXT NOT NULL CHECK (outcome IN ('PAID', 'FAILED'))
);

-- V12 attempts remain valid without an HTTP request. Only new API calls claim a sender key.
CREATE TABLE payment_requests (
    sender_id BIGINT NOT NULL CHECK (sender_id > 0),
    idempotency_key TEXT NOT NULL,
    fingerprint BYTEA NOT NULL CHECK (octet_length(fingerprint) = 32),
    payment_id UUID NOT NULL UNIQUE REFERENCES payments(id) ON DELETE CASCADE,
    PRIMARY KEY (sender_id, idempotency_key)
);
