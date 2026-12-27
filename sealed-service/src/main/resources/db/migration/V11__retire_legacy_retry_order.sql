-- Retain idx_outbox_unpublished for backlog scans.
DROP INDEX outbox_retry_order;
