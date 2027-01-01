package com.roqhrcl.sealed;

import com.roqhrcl.sealed.gift.GiftService;
import com.roqhrcl.sealed.gift.ScheduleGift;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "outbox.relay.enabled=false",
        "reveal.enabled=false",
        "payment.refund.enabled=false",
        "payment.reconcile.enabled=false",
        "payment.queue.enabled-sweep=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ChatApiTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mvc;
    @Autowired GiftService gifts;
    @Autowired JdbcTemplate db;

    private long giftId;

    @BeforeEach
    void setup() {
        db.update("DELETE FROM sealed_gifts");
        db.update("DELETE FROM outbox");
        giftId = gifts.schedule(7, "chat-gift", new ScheduleGift(8, "gift", "secret", Instant.now().plusSeconds(3600))).id();
    }

    private long openRoom(long userId) throws Exception {
        String body = mvc.perform(post("/api/gifts/" + giftId + "/chat/room")
                        .with(jwt().jwt(j -> j.subject(Long.toString(userId)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.giftId").value(giftId))
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).get("id").asLong();
    }

    private JsonNode sendMessage(long roomId, long senderId, String clientMsgId, String content) throws Exception {
        var result = mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject(Long.toString(senderId))))
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(java.util.Map.of("clientMsgId", clientMsgId, "content", content))))
                .andReturn().getResponse();
        assertThat(result.getStatus()).isIn(200, 201);
        return JSON.readTree(result.getContentAsString());
    }

    @Test
    void nonParticipantRejectedWith403OnRoomSendAndQuery() throws Exception {
        mvc.perform(post("/api/gifts/" + giftId + "/chat/room")
                        .with(jwt().jwt(j -> j.subject("9"))))
                .andExpect(status().isForbidden());

        long roomId = openRoom(7);
        assertThat(openRoom(8)).isEqualTo(roomId);

        mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject("9")))
                        .contentType("application/json")
                        .content("{\"clientMsgId\":\"m-unauth\",\"content\":\"intruder\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject("9"))))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/gifts/999999/chat/room")
                        .with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject("7")))
                        .contentType("application/json")
                        .content("{\"clientMsgId\":\" \",\"content\":\"hello\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/chat/rooms/" + roomId + "/messages")
                        .with(jwt().jwt(j -> j.subject("7")))
                        .contentType("application/json")
                        .content("{\"clientMsgId\":\"m1\",\"content\":\"   \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void idempotentRepeatedAndConcurrentSameClientMsgIdReturnsSameSeqWithoutDuplicatesOrGaps() throws Exception {
        long roomId = openRoom(7);

        JsonNode first = sendMessage(roomId, 7, "dup-seq-1", "hello");
        JsonNode replay = sendMessage(roomId, 7, "dup-seq-1", "hello");
        assertThat(first.get("seq").asLong()).isEqualTo(1L);
        assertThat(replay.get("seq").asLong()).isEqualTo(1L);
        assertThat(replay.get("id").asLong()).isEqualTo(first.get("id").asLong());
        assertThat(db.queryForObject("SELECT count(*) FROM chat_messages WHERE room_id = ?", Integer.class, roomId))
                .isEqualTo(1);

        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var barrier = new CyclicBarrier(threads);
            List<Callable<JsonNode>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return sendMessage(roomId, 7, "race-dup", "same-msg");
                });
            }
            List<Future<JsonNode>> futures = pool.invokeAll(tasks);
            List<Long> seqs = new ArrayList<>();
            for (var future : futures) {
                seqs.add(future.get(10, TimeUnit.SECONDS).get("seq").asLong());
            }
            assertThat(seqs).containsOnly(2L);
        } finally {
            pool.shutdownNow();
        }

        assertThat(db.queryForObject("SELECT count(*) FROM chat_messages WHERE room_id = ?", Integer.class, roomId))
                .isEqualTo(2);
        assertThat(db.queryForObject("SELECT last_seq FROM chat_rooms WHERE id = ?", Long.class, roomId))
                .isEqualTo(2L);

        // Next distinct message must get seq=3 (no seq gap burned by concurrent retries)
        JsonNode third = sendMessage(roomId, 7, "after-dup", "next");
        assertThat(third.get("seq").asLong()).isEqualTo(3L);

        // Same clientMsgId from the other participant is distinct by (room_id, sender_id, client_msg_id)
        JsonNode otherSenderSameClientId = sendMessage(roomId, 8, "dup-seq-1", "reply");
        assertThat(otherSenderSameClientId.get("seq").asLong()).isEqualTo(4L);
    }

    @Test
    void concurrentMultiThreadedSendsProduceStrictContiguousMonotonicSequence() throws Exception {
        long roomId = openRoom(7);
        int count = 20;
        var pool = Executors.newFixedThreadPool(count);
        try {
            var barrier = new CyclicBarrier(count);
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int idx = i;
                long sender = (i % 2 == 0) ? 7L : 8L;
                tasks.add(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return sendMessage(roomId, sender, "burst-" + idx, "msg-" + idx).get("seq").asLong();
                });
            }
            List<Long> returnedSeqs = new ArrayList<>();
            for (var future : pool.invokeAll(tasks)) {
                returnedSeqs.add(future.get(15, TimeUnit.SECONDS));
            }
            Collections.sort(returnedSeqs);
            List<Long> expected = IntStream.rangeClosed(1, count).mapToLong(Long::valueOf).boxed().toList();
            assertThat(returnedSeqs).isEqualTo(expected);

            List<Long> storedSeqs = db.queryForList(
                    "SELECT seq FROM chat_messages WHERE room_id = ? ORDER BY seq ASC", Long.class, roomId);
            assertThat(storedSeqs).isEqualTo(expected);
            assertThat(db.queryForObject("SELECT last_seq FROM chat_rooms WHERE id = ?", Long.class, roomId))
                    .isEqualTo((long) count);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void afterSeqRecoveryReturnsOnlyMissingRangeAndInitialFetchReturnsLatestAscending() throws Exception {
        long roomId = openRoom(7);
        for (int i = 1; i <= 10; i++) {
            long sender = (i % 2 == 1) ? 7L : 8L;
            sendMessage(roomId, sender, "m-" + i, "body-" + i);
        }

        // Initial entry without afterSeq returns latest N messages in ascending seq order
        String initialBody = mvc.perform(get("/api/chat/rooms/" + roomId + "/messages")
                        .param("limit", "4")
                        .with(jwt().jwt(j -> j.subject("8"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode initial = JSON.readTree(initialBody);
        assertThat(seqsOf(initial.get("messages"))).containsExactly(7L, 8L, 9L, 10L);
        assertThat(initial.get("nextCursor").asLong()).isEqualTo(10L);

        // Reconnect / multi-device catch-up after seq=4 with limit=3 -> [5, 6, 7]
        String page1Body = mvc.perform(get("/api/chat/rooms/" + roomId + "/messages")
                        .param("afterSeq", "4")
                        .param("limit", "3")
                        .with(jwt().jwt(j -> j.subject("8"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode page1 = JSON.readTree(page1Body);
        assertThat(seqsOf(page1.get("messages"))).containsExactly(5L, 6L, 7L);
        assertThat(page1.get("nextCursor").asLong()).isEqualTo(7L);

        // Next catch-up page -> [8, 9, 10]
        String page2Body = mvc.perform(get("/api/chat/rooms/" + roomId + "/messages")
                        .param("afterSeq", "7")
                        .param("limit", "10")
                        .with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode page2 = JSON.readTree(page2Body);
        assertThat(seqsOf(page2.get("messages"))).containsExactly(8L, 9L, 10L);
        assertThat(page2.get("nextCursor").asLong()).isEqualTo(10L);

        // Already caught up -> empty messages, cursor preserved
        String caughtUpBody = mvc.perform(get("/api/chat/rooms/" + roomId + "/messages")
                        .param("afterSeq", "10")
                        .param("limit", "10")
                        .with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode caughtUp = JSON.readTree(caughtUpBody);
        assertThat(caughtUp.get("messages").size()).isZero();
        assertThat(caughtUp.get("nextCursor").asLong()).isEqualTo(10L);
    }

    private List<Long> seqsOf(JsonNode array) {
        List<Long> seqs = new ArrayList<>();
        for (JsonNode node : array) {
            seqs.add(node.get("seq").asLong());
        }
        return seqs;
    }
}
