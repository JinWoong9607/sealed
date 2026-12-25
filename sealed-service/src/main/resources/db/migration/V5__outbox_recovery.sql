ALTER TABLE outbox ADD COLUMN last_failed_at TIMESTAMPTZ;

CREATE INDEX outbox_retry_order ON outbox (COALESCE(last_failed_at, occurred_at), id)
    WHERE published_at IS NULL;

CREATE VIEW outbox_backlog AS
SELECT count(*) AS pending,
       count(*) FILTER (WHERE last_error IS NOT NULL) AS failed,
       min(occurred_at) AS oldest_pending_at,
       coalesce(max(attempts), 0) AS max_attempts
FROM outbox WHERE published_at IS NULL;
