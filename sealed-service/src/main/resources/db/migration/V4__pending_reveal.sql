ALTER TABLE sealed_gifts ADD COLUMN reveal_event_recorded_at TIMESTAMPTZ;

CREATE INDEX sealed_pending_reveal ON sealed_gifts (reveal_at, id)
    WHERE canceled_at IS NULL AND reveal_event_recorded_at IS NULL;
