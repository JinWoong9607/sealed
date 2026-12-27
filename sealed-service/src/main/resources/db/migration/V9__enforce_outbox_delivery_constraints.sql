-- Stop legacy relays and finish deploying sequence-aware writers before this cutover.
DROP TRIGGER outbox_bridge ON outbox;
DROP FUNCTION outbox_legacy_write();
ALTER TABLE outbox
    ALTER COLUMN next_attempt_at SET NOT NULL,
    ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN aggregate_sequence SET NOT NULL,
    ADD CHECK (aggregate_sequence > 0 AND attempts >= 0),
    ADD CHECK (status IN ('PENDING','CLAIMED','PUBLISHED','QUARANTINED')),
    ADD CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL)),
    ADD CHECK ((status = 'QUARANTINED') = (quarantined_at IS NOT NULL)),
    ADD CHECK (CASE WHEN status = 'CLAIMED'
        THEN claim_token IS NOT NULL AND claimed_at IS NOT NULL AND lease_until IS NOT NULL AND lease_until > claimed_at
        ELSE claim_token IS NULL AND claimed_at IS NULL AND lease_until IS NULL END);
