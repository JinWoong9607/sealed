-- Same generated rows, V1 vs V2. Isolated DB only, roll back benchmark writes.
BEGIN;
CREATE TEMP TABLE fixture AS
SELECT CASE WHEN i<=20000 THEN 8 ELSE i%1000+100 END AS recipient_id,
       i AS gift_id, 'SealedGiftRevealed' AS notification_type, gen_random_uuid() AS source_event_id,
       CASE WHEN i%10<>0 THEN now() END AS read_at FROM generate_series(1,100000) i;
CREATE TEMP TABLE baseline (LIKE notifications INCLUDING ALL EXCLUDING INDEXES);
ALTER TABLE baseline ADD PRIMARY KEY(id), ADD UNIQUE(recipient_id,gift_id,notification_type);
CREATE TEMP TABLE candidate (LIKE notifications INCLUDING ALL);
EXPLAIN (ANALYZE,BUFFERS) INSERT INTO baseline(recipient_id,gift_id,notification_type,source_event_id,read_at) SELECT * FROM fixture;
EXPLAIN (ANALYZE,BUFFERS) INSERT INTO candidate(recipient_id,gift_id,notification_type,source_event_id,read_at) SELECT * FROM fixture;
SELECT relname,pg_indexes_size(oid) AS bytes FROM pg_class WHERE relname IN ('baseline','candidate');
ANALYZE baseline;
ANALYZE candidate;
EXPLAIN (ANALYZE,BUFFERS) UPDATE baseline SET read_at=clock_timestamp() WHERE id<=10000 AND id%10=0;
EXPLAIN (ANALYZE,BUFFERS) UPDATE candidate SET read_at=clock_timestamp() WHERE id<=10000 AND id%10=0;
ROLLBACK;
\connect sealed_db
BEGIN;
CREATE TEMP TABLE v5 (LIKE outbox INCLUDING ALL EXCLUDING INDEXES);
CREATE INDEX v5_retry_order ON v5(coalesce(last_failed_at,occurred_at),id) WHERE published_at IS NULL;
CREATE TEMP TABLE current_rows (LIKE outbox INCLUDING ALL);
INSERT INTO v5(event_id,aggregate_id,event_type,topic,payload,occurred_at,published_at,status,next_attempt_at,aggregate_sequence,attempts)
SELECT gen_random_uuid(),i::text,'test','test','{}',now()-interval '1 day',
 CASE WHEN i>10000 THEN now() END,CASE WHEN i>10000 THEN 'PUBLISHED' ELSE 'PENDING' END,
 CASE WHEN i<=1000 THEN now() ELSE now()+interval '1 hour' END,1,0 FROM generate_series(1,100000) i;
INSERT INTO current_rows OVERRIDING SYSTEM VALUE SELECT * FROM v5;
ANALYZE v5;
ANALYZE current_rows;
EXPLAIN (ANALYZE,BUFFERS) SELECT * FROM v5 WHERE published_at IS NULL
 ORDER BY coalesce(last_failed_at,occurred_at),id LIMIT 100 FOR UPDATE SKIP LOCKED;
EXPLAIN (ANALYZE,BUFFERS) SELECT o.id FROM current_rows o
 WHERE o.status='PENDING' AND o.next_attempt_at<=statement_timestamp()
 AND NOT EXISTS(SELECT 1 FROM current_rows p WHERE p.topic=o.topic AND p.aggregate_id=o.aggregate_id
   AND p.status IN ('PENDING','CLAIMED') AND p.aggregate_sequence<o.aggregate_sequence)
 AND NOT EXISTS(SELECT 1 FROM current_rows c WHERE c.topic=o.topic AND c.aggregate_id=o.aggregate_id AND c.status='CLAIMED')
 ORDER BY o.next_attempt_at,o.id LIMIT 100 FOR UPDATE OF o SKIP LOCKED;
ROLLBACK;
