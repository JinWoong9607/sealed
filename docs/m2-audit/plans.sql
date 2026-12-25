-- psql, disposable PostgreSQL only. Run on sealed_db after V4+.
CREATE SCHEMA audit;
SET search_path = audit;
CREATE UNLOGGED TABLE sealed_gifts (LIKE public.sealed_gifts INCLUDING ALL);
INSERT INTO sealed_gifts(sender_id, recipient_id, title, content, reveal_at, created_at, idempotency_key, request_hash, reveal_event_recorded_at)
SELECT 1, 2, 'test','test', now()-interval '1 day', now()-interval '2 days', i::text,'x',
       CASE WHEN i>10000 THEN now() END FROM generate_series(1,100000) i;
ALTER INDEX audit.sealed_gifts_reveal_at_id_idx RENAME TO sealed_pending_reveal;
ANALYZE sealed_gifts;
EXPLAIN (ANALYZE, BUFFERS) SELECT id, recipient_id, reveal_at FROM sealed_gifts
 WHERE canceled_at IS NULL AND reveal_event_recorded_at IS NULL AND reveal_at<=statement_timestamp()
 ORDER BY reveal_at,id LIMIT 100 FOR UPDATE SKIP LOCKED;
SELECT delta, at_time<=statement_timestamp() AS eligible, at_time>clock_timestamp() AS cancel
FROM (SELECT delta,statement_timestamp()+delta*interval '1 second' at_time FROM generate_series(-1,1) delta) t;
\connect notify_db
BEGIN;
CREATE TEMP TABLE notifications (LIKE public.notifications INCLUDING ALL);
INSERT INTO notifications(recipient_id,gift_id,notification_type,source_event_id,read_at)
SELECT CASE WHEN i<=20000 THEN 8 ELSE i%1000+100 END,i,'SealedGiftRevealed',gen_random_uuid(),
 CASE WHEN i%10<>0 THEN now() END FROM generate_series(1,100000) i;
ANALYZE notifications;
PREPARE listing(bigint,bigint,int) AS SELECT id,gift_id,notification_type,created_at,read_at
FROM notifications WHERE recipient_id=$1 AND ($2::bigint IS NULL OR id<$2) ORDER BY id DESC LIMIT $3;
EXPLAIN (ANALYZE,BUFFERS) EXECUTE listing(8,NULL,20);
EXPLAIN (ANALYZE,BUFFERS) EXECUTE listing(101,90000,20);
EXPLAIN (ANALYZE,BUFFERS) SELECT count(*) FROM notifications WHERE recipient_id=8 AND read_at IS NULL;
EXPLAIN (ANALYZE,BUFFERS) UPDATE notifications SET read_at=coalesce(read_at,clock_timestamp()) WHERE id=10 AND recipient_id=8;
ROLLBACK;
