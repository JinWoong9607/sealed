package com.roqhrcl.notification;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/notifications")
class NotificationController {
    private final JdbcTemplate db;

    NotificationController(JdbcTemplate db) {
        this.db = db;
    }

    record Item(long id, long giftId, String notificationType, Instant createdAt, Instant readAt) {}
    record Unread(long count) {}

    @GetMapping
    List<Item> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) Long beforeId,
                    @RequestParam(defaultValue = "20") int limit) {
        if (limit < 1 || limit > 100 || (beforeId != null && beforeId < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return db.query("""
                SELECT id, gift_id, notification_type, created_at, read_at
                FROM notifications WHERE recipient_id = ? AND (?::bigint IS NULL OR id < ?)
                ORDER BY id DESC LIMIT ?
                """, (rs, n) -> {
            var read = rs.getTimestamp("read_at");
            return new Item(rs.getLong("id"), rs.getLong("gift_id"), rs.getString("notification_type"),
                    rs.getTimestamp("created_at").toInstant(), read == null ? null : read.toInstant());
        }, Long.parseLong(jwt.getSubject()), beforeId, beforeId, limit);
    }

    @GetMapping("/unread-count")
    Unread unread(@AuthenticationPrincipal Jwt jwt) {
        return new Unread(db.queryForObject("""
                SELECT count(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL
                """, Long.class, Long.parseLong(jwt.getSubject())));
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        int rows = db.update("""
                UPDATE notifications SET read_at = coalesce(read_at, clock_timestamp())
                WHERE id = ? AND recipient_id = ?
                """, id, Long.parseLong(jwt.getSubject()));
        if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
