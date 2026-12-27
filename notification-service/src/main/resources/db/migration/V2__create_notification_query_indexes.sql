CREATE INDEX notifications_recipient_id_desc ON notifications(recipient_id, id DESC);
CREATE INDEX notifications_unread_recipient ON notifications(recipient_id) WHERE read_at IS NULL;
