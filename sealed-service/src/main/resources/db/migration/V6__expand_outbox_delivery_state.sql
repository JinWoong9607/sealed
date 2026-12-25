ALTER TABLE outbox
    ADD COLUMN status varchar(20),
    ADD COLUMN next_attempt_at timestamptz,
    ADD COLUMN claim_token uuid,
    ADD COLUMN claimed_at timestamptz,
    ADD COLUMN lease_until timestamptz,
    ADD COLUMN quarantined_at timestamptz,
    ADD COLUMN aggregate_sequence bigint;

-- Bridge old writers and old acknowledgement updates during the expand phase only.
CREATE FUNCTION outbox_legacy_write() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.status := CASE WHEN NEW.published_at IS NULL THEN 'PENDING' ELSE 'PUBLISHED' END;
    NEW.next_attempt_at := coalesce(NEW.last_failed_at, NEW.occurred_at);
    NEW.aggregate_sequence := coalesce(NEW.aggregate_sequence,
        CASE WHEN NEW.event_type IN ('SealedGiftCanceled','SealedGiftRevealed') THEN 2 ELSE 1 END);
    RETURN NEW;
END $$;
CREATE TRIGGER outbox_bridge BEFORE INSERT OR UPDATE OF published_at, last_failed_at
ON outbox FOR EACH ROW EXECUTE FUNCTION outbox_legacy_write();
