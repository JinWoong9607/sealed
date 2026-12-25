CREATE TABLE processed_event (
    consumer        VARCHAR(100)    NOT NULL,
    event_id        UUID            NOT NULL,
    processed_at    TIMESTAMPTZ     NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
CREATE TABLE notifications (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    recipient_id BIGINT NOT NULL CHECK (recipient_id > 0),
    gift_id BIGINT NOT NULL CHECK (gift_id > 0),
    notification_type TEXT NOT NULL,
    source_event_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    read_at TIMESTAMPTZ,
    UNIQUE (recipient_id, gift_id, notification_type)
);
