package com.roqhrcl.sealed;

import com.roqhrcl.sealed.gift.GiftService;
import com.roqhrcl.sealed.gift.ScheduleGift;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "outbox.relay.enabled=false",
        "reveal.enabled=false",
        "payment.refund.enabled=false",
        "payment.reconcile.enabled=false",
        "payment.queue.enabled-sweep=false",
        "chat.db.lock-timeout-ms=250",
        "chat.rate-limit.enabled=true",
        "chat.rate-limit.max-requests=3",
        "chat.rate-limit.window-seconds=1"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ChatHardeningTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mvc;
    @Autowired GiftService gifts;
    @Autowired JdbcTemplate db;
    @Autowired PlatformTransactionManager txManager;
    @Autowired StringRedisTemplate redis;

    private long giftId;

    @BeforeEach
    void setup() {
        db.update("DELETE FROM sealed_gifts");
        db.update("DELETE FROM outbox");
        giftId = createGift("hardening-gift-1");
    }

    private long createGift(String key) {
        return gifts.schedule(7, key, new ScheduleGift(8, "gift", "secret", Instant.now().plusSeconds(3600))).id();
    }

    private JsonNode openRoom(long targetGiftId, long userId) throws Exception {
        String body = mvc.perform(post("/api/gifts/" + targetGiftId + "/chat/room")
                        .with(jwt().jwt(j -> j.subject(Long.toString(userId)))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private JsonNode sendMessage(long roomId, long senderId, String clientMsgId, String content) throws Exception {
        var result = mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject(Long.toString(senderId))))
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("clientMsgId", clientMsgId, "content", content))))
                .andExpect(status().isCreated())
                .andReturn().getResponse();
        return JSON.readTree(result.getContentAsString());
    }

    @Test
    void hotRoomLockTimeoutReturns503WithoutBurningSequence() throws Exception {
        long roomId = openRoom(giftId, 7).get("id").asLong();
        JsonNode initial = sendMessage(roomId, 7, "pre-locked-msg", "already-saved");
        assertThat(initial.get("seq").asLong()).isEqualTo(1L);

        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        Future<?> holder = null;
        try {
            holder = pool.submit(() -> {
                var tx = new TransactionTemplate(txManager);
                tx.executeWithoutResult(status -> {
                    db.queryForObject("SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE", Long.class, roomId);
                    locked.countDown();
                    try {
                        release.await(1500, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
            });
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

            // Pre-lock idempotency lookup still succeeds immediately without acquiring the room lock
            mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                            .with(jwt().jwt(j -> j.subject("7")))
                            .contentType("application/json")
                            .content("{\"clientMsgId\":\"pre-locked-msg\",\"content\":\"already-saved\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.seq").value(1));

            // New write by other participant hits SET LOCAL lock_timeout and fails fast with 503 CHAT_LOCK_TIMEOUT
            mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                            .with(jwt().jwt(j -> j.subject("8")))
                            .contentType("application/json")
                            .content("{\"clientMsgId\":\"lock-timeout-1\",\"content\":\"blocked\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CHAT_LOCK_TIMEOUT"));
        } finally {
            release.countDown();
            if (holder != null) {
                holder.get(5, TimeUnit.SECONDS);
            }
            pool.shutdownNow();
        }

        // No sequence gap burned by the timed-out transaction
        assertThat(db.queryForObject("SELECT last_seq FROM chat_rooms WHERE id = ?", Long.class, roomId))
                .isEqualTo(1L);
        assertThat(db.queryForObject("SELECT count(*) FROM chat_messages WHERE room_id = ?", Integer.class, roomId))
                .isEqualTo(1);

        // Retry after lock release succeeds with seq=2 (contiguous, zero gap)
        JsonNode retry = sendMessage(roomId, 8, "lock-timeout-1", "blocked");
        assertThat(retry.get("seq").asLong()).isEqualTo(2L);
    }

    @Test
    void readCursorUsesGreatestPreventsRegressionCalculatesUnreadAndValidatesBounds() throws Exception {
        JsonNode initialRoom = openRoom(giftId, 7);
        long roomId = initialRoom.get("id").asLong();
        assertThat(initialRoom.has("lastReadSeq")).isTrue();
        assertThat(initialRoom.get("lastReadSeq").asLong()).isEqualTo(0L);
        assertThat(initialRoom.get("unreadCount").asLong()).isEqualTo(0L);

        sendMessage(roomId, 7, "r1", "one");
        sendMessage(roomId, 7, "r2", "two");
        sendMessage(roomId, 7, "r3", "three");

        JsonNode beforeRead = openRoom(giftId, 8);
        assertThat(beforeRead.get("lastSeq").asLong()).isEqualTo(3L);
        assertThat(beforeRead.get("lastReadSeq").asLong()).isEqualTo(0L);
        assertThat(beforeRead.get("unreadCount").asLong()).isEqualTo(3L);

        // Advance user 8's read cursor to 2
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastReadSeq").value(2))
                .andExpect(jsonPath("$.unreadCount").value(1));

        JsonNode afterRead = openRoom(giftId, 8);
        assertThat(afterRead.get("lastReadSeq").asLong()).isEqualTo(2L);
        assertThat(afterRead.get("unreadCount").asLong()).isEqualTo(1L);

        // User 7's cursor is independent
        JsonNode senderRoom = openRoom(giftId, 7);
        assertThat(senderRoom.get("lastReadSeq").asLong()).isEqualTo(0L);
        assertThat(senderRoom.get("unreadCount").asLong()).isEqualTo(3L);

        // Out-of-order smaller cursor must NOT regress last_read_seq (GREATEST)
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastReadSeq").value(2))
                .andExpect(jsonPath("$.unreadCount").value(1));

        assertThat(db.queryForObject(
                "SELECT last_read_seq FROM chat_read_cursors WHERE room_id = ? AND user_id = ?",
                Long.class, roomId, 8L)).isEqualTo(2L);

        // Non-participant -> 403
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("9")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":1}"))
                .andExpect(status().isForbidden());

        // Missing room -> 404
        mvc.perform(put("/api/chat/rooms/999999/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":0}"))
                .andExpect(status().isNotFound());

        // Negative lastReadSeq -> 400
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":-1}"))
                .andExpect(status().isBadRequest());

        // Exceeding room last_seq -> 400
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{\"lastReadSeq\":4}"))
                .andExpect(status().isBadRequest());

        // Missing field -> 400
        mvc.perform(put("/api/chat/rooms/" + roomId + "/read")
                        .with(jwt().jwt(j -> j.subject("8")))
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rateLimitReturns429OnExceedAndIsolatesUserRoomAndWindow() throws Exception {
        long room1 = openRoom(giftId, 7).get("id").asLong();
        long gift2 = createGift("hardening-gift-2");
        long room2 = openRoom(gift2, 7).get("id").asLong();

        // First 3 requests in window succeed
        sendMessage(room1, 7, "rl-1", "m1");
        sendMessage(room1, 7, "rl-2", "m2");
        sendMessage(room1, 7, "rl-3", "m3");

        // 4th request within same 1s window is rejected with 429 CHAT_RATE_LIMITED
        mvc.perform(post("/api/chat/rooms/" + room1 + "/messages")
                        .with(jwt().jwt(j -> j.subject("7")))
                        .contentType("application/json")
                        .content("{\"clientMsgId\":\"rl-4\",\"content\":\"m4\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("CHAT_RATE_LIMITED"));

        assertThat(db.queryForObject("SELECT last_seq FROM chat_rooms WHERE id = ?", Long.class, room1))
                .isEqualTo(3L);

        // Isolated by user: user 8 in room1 still allowed
        assertThat(sendMessage(room1, 8, "rl-u8-1", "other-user").get("seq").asLong()).isEqualTo(4L);

        // Isolated by room: user 7 in room2 still allowed
        assertThat(sendMessage(room2, 7, "rl-r2-1", "other-room").get("seq").asLong()).isEqualTo(1L);

        // Window expiration resets counter for user 7 in room1
        String rlKey = "chat:rl:" + room1 + ":7";
        await().atMost(3, TimeUnit.SECONDS).until(() -> !Boolean.TRUE.equals(redis.hasKey(rlKey)));
        assertThat(sendMessage(room1, 7, "rl-after-window", "m5").get("seq").asLong()).isEqualTo(5L);
    }
}
