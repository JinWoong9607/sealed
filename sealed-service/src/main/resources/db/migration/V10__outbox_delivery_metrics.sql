CREATE OR REPLACE VIEW outbox_backlog AS
SELECT count(*) AS pending,
       count(*) FILTER (WHERE last_error IS NOT NULL) AS failed,
       min(occurred_at) AS oldest_pending_at,
       coalesce(max(attempts), 0) AS max_attempts,
       count(*) FILTER (WHERE status='PENDING' AND next_attempt_at<=statement_timestamp()) AS ready,
       count(*) FILTER (WHERE status='PENDING' AND next_attempt_at>statement_timestamp()) AS retry_waiting,
       count(*) FILTER (WHERE status='CLAIMED') AS claimed,
       count(*) FILTER (WHERE status='CLAIMED' AND lease_until<=statement_timestamp()) AS expired_claims,
       count(*) FILTER (WHERE status='QUARANTINED') AS quarantined,
       min(next_attempt_at) FILTER (WHERE status='PENDING' AND next_attempt_at<=statement_timestamp()) AS oldest_ready_at
FROM outbox WHERE published_at IS NULL;
