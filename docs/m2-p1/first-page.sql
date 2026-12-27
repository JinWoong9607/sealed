-- Additional diagnostic on an isolated notify_db. Does splitting first page avoid the PK scan?
CREATE TEMP TABLE notifications (LIKE public.notifications INCLUDING ALL);
INSERT INTO notifications(recipient_id,gift_id,notification_type,source_event_id,read_at)
SELECT CASE WHEN i<=20000 THEN 8 ELSE i%1000+100 END,i,'SealedGiftRevealed',gen_random_uuid(),
 CASE WHEN i%10<>0 THEN now() END FROM generate_series(1,100000) i;
ANALYZE notifications;
EXPLAIN (ANALYZE, BUFFERS) SELECT id,gift_id,notification_type,created_at,read_at
FROM notifications WHERE recipient_id=8 ORDER BY id DESC LIMIT 20;
EXPLAIN (ANALYZE, BUFFERS) SELECT n.id,n.gift_id,n.notification_type,n.created_at,n.read_at
FROM (SELECT id FROM notifications WHERE recipient_id=8 ORDER BY id DESC LIMIT 20) page
JOIN notifications n USING (id) WHERE n.recipient_id=8 ORDER BY n.id DESC;
VACUUM ANALYZE notifications;
EXPLAIN (ANALYZE, BUFFERS) SELECT n.id,n.gift_id,n.notification_type,n.created_at,n.read_at
FROM (SELECT id FROM notifications WHERE recipient_id=8 ORDER BY id DESC LIMIT 20) page
JOIN notifications n USING (id) WHERE n.recipient_id=8 ORDER BY n.id DESC;
