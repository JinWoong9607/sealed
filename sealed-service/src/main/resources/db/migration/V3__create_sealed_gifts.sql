CREATE TABLE sealed_gifts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sender_id BIGINT NOT NULL CHECK (sender_id > 0),
    recipient_id BIGINT NOT NULL CHECK (recipient_id > 0),
    title TEXT NOT NULL,
    content TEXT NOT NULL,
    reveal_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    canceled_at TIMESTAMPTZ,
    idempotency_key TEXT NOT NULL,
    request_hash TEXT NOT NULL,
    UNIQUE (sender_id, idempotency_key),
    CHECK (created_at < reveal_at),
    CHECK (canceled_at IS NULL OR canceled_at < reveal_at)
);

CREATE INDEX sealed_sent ON sealed_gifts (sender_id, created_at DESC, id DESC);
CREATE INDEX sealed_received ON sealed_gifts (recipient_id, created_at DESC, id DESC);
