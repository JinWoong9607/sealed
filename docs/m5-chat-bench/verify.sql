-- M5 Chat DB Integrity Verification SQL
-- Verifies:
--   1. Every room has COUNT(chat_messages) == MAX(seq) == chat_rooms.last_seq (0 gaps, 0 missing)
--   2. Duplicate (room_id, seq) rows == 0
--   3. Duplicate (room_id, sender_id, client_msg_id) rows == 0
--   4. Per-room contiguous sequence check: MIN(seq) == 1 (for non-empty rooms) and COUNT(DISTINCT seq) == MAX(seq)

WITH room_stats AS (
    SELECT
        r.id AS room_id,
        r.last_seq,
        COUNT(m.id) AS msg_count,
        COALESCE(MIN(m.seq), 0) AS min_seq,
        COALESCE(MAX(m.seq), 0) AS max_seq,
        COUNT(DISTINCT m.seq) AS distinct_seq
    FROM chat_rooms r
    LEFT JOIN chat_messages m ON m.room_id = r.id
    GROUP BY r.id, r.last_seq
),
dup_seq AS (
    SELECT COUNT(*) AS cnt
    FROM (
        SELECT room_id, seq FROM chat_messages GROUP BY room_id, seq HAVING COUNT(*) > 1
    ) t
),
dup_client_msg AS (
    SELECT COUNT(*) AS cnt
    FROM (
        SELECT room_id, sender_id, client_msg_id
        FROM chat_messages
        GROUP BY room_id, sender_id, client_msg_id
        HAVING COUNT(*) > 1
    ) t
)
SELECT
    COUNT(*) AS total_rooms,
    COALESCE(SUM(msg_count), 0) AS total_messages,
    COUNT(*) FILTER (
        WHERE msg_count <> last_seq
           OR msg_count <> max_seq
           OR msg_count <> distinct_seq
           OR (msg_count > 0 AND min_seq <> 1)
    ) AS rooms_with_seq_gap_or_mismatch,
    (SELECT cnt FROM dup_seq) AS dup_room_seq_groups,
    (SELECT cnt FROM dup_client_msg) AS dup_client_msg_id_groups
FROM room_stats;
