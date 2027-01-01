CREATE TABLE chat_rooms (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gift_id BIGINT NOT NULL UNIQUE REFERENCES sealed_gifts(id) ON DELETE CASCADE,
    last_seq BIGINT NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE chat_messages (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id BIGINT NOT NULL REFERENCES chat_rooms(id) ON DELETE CASCADE,
    seq BIGINT NOT NULL CHECK (seq > 0),
    sender_id BIGINT NOT NULL CHECK (sender_id > 0),
    client_msg_id VARCHAR(128) NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    -- uq_chat_messages_room_seq creates the B-tree index on (room_id, seq) used for both uniqueness and range scans.
    CONSTRAINT uq_chat_messages_room_seq UNIQUE (room_id, seq),
    CONSTRAINT uq_chat_messages_idempotency UNIQUE (room_id, sender_id, client_msg_id)
);
