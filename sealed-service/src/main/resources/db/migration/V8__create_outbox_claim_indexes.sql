CREATE INDEX outbox_pending_attempt_idx ON outbox(next_attempt_at,id) WHERE status='PENDING';
CREATE INDEX outbox_expired_lease_idx ON outbox(lease_until,id) WHERE status='CLAIMED';
CREATE INDEX outbox_unfinished_aggregate_idx ON outbox(topic,aggregate_id,aggregate_sequence)
    WHERE status IN ('PENDING','CLAIMED');
CREATE UNIQUE INDEX outbox_one_claim_per_aggregate ON outbox(topic,aggregate_id) WHERE status='CLAIMED';
CREATE UNIQUE INDEX outbox_aggregate_sequence_uq ON outbox(topic,aggregate_id,aggregate_sequence);
