UPDATE outbox SET
    status = CASE WHEN published_at IS NULL THEN 'PENDING' ELSE 'PUBLISHED' END,
    next_attempt_at = coalesce(last_failed_at, occurred_at),
    aggregate_sequence = CASE WHEN event_type IN ('SealedGiftCanceled','SealedGiftRevealed') THEN 2 ELSE 1 END
WHERE status IS NULL;
