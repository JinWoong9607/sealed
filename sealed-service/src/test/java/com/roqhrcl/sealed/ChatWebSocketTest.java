package com.roqhrcl.sealed;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.roqhrcl.sealed.gift.GiftService;
import com.roqhrcl.sealed.gift.ScheduleGift;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "outbox.relay.enabled=false",
                "reveal.enabled=false",
                "payment.refund.enabled=false",
                "payment.reconcile.enabled=false",
                "payment.queue.enabled-sweep=false"
        }
)
@Import(TestcontainersConfiguration.class)
class ChatWebSocketTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static HttpServer jwksServer;
    static RSAKey key;

    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    @Autowired GiftService gifts;
    @Autowired JdbcTemplate db;
    @Autowired RedisConnectionFactory redisConnectionFactory;
    @Autowired SimpUserRegistry userRegistry;

    private long giftId;

    @DynamicPropertySource
    static void registerJwks(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("chat-test-key").generate();
        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/.well-known/jwks.json", exchange -> {
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        jwksServer.start();
        registry.add("auth.jwks-uri",
                () -> "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/.well-known/jwks.json");
    }

    @AfterAll
    static void stopJwks() {
        if (jwksServer != null) jwksServer.stop(0);
    }

    @BeforeEach
    void setup() {
        db.update("DELETE FROM sealed_gifts");
        db.update("DELETE FROM outbox");
        giftId = gifts.schedule(7, "ws-gift", new ScheduleGift(8, "gift", "secret", Instant.now().plusSeconds(3600))).id();
    }

    private String sign(String issuer, String subject, int expiresInSeconds) throws Exception {
        var claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .expirationTime(Date.from(Instant.now().plusSeconds(expiresInSeconds)))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("chat-test-key").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private String tokenFor(long userId) throws Exception {
        return sign("sealed-auth", Long.toString(userId), 300);
    }

    private long openRoom(long userId) throws Exception {
        var response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/gifts/" + giftId + "/chat/room"))
                        .header("Authorization", "Bearer " + tokenFor(userId))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).get("id").asLong();
    }

    private HttpResponse<String> postMessage(long roomId, long userId, String clientMsgId, String content) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/chat/rooms/" + roomId + "/messages"))
                        .header("Authorization", "Bearer " + tokenFor(userId))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                JSON.writeValueAsString(Map.of("clientMsgId", clientMsgId, "content", content))))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void rejectsMissingExpiredTamperedJwtOnConnectAndQueryTokenOnHandshake() throws Exception {
        String valid = tokenFor(7);
        String expired = sign("sealed-auth", "7", -120);
        String wrongIssuer = sign("other-issuer", "7", 300);
        String tampered = valid.substring(0, valid.lastIndexOf('.') + 1) + "AA";

        // Query token on WebSocket handshake URL must be rejected
        assertThatThrownBy(() -> HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat?token=" + valid), new WebSocket.Listener() {})
                .get(5, TimeUnit.SECONDS))
                .isInstanceOf(Exception.class);

        // Missing Authorization header on STOMP CONNECT and STOMP 1.2 alias frame -> rejected
        for (String cmd : java.util.List.of("CONNECT", "STOMP")) {
            try (var missingAuth = StompClient.open(port)) {
                missingAuth.send(cmd + "\naccept-version:1.2\nhost:localhost\n\n\0");
                assertThat(missingAuth.expectRejected()).isTrue();
            }
        }

        // Expired / wrong-issuer / tampered JWT on STOMP CONNECT -> rejected
        for (String badToken : java.util.List.of(expired, wrongIssuer, tampered)) {
            try (var client = StompClient.open(port)) {
                client.send("CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer " + badToken + "\n\n\0");
                assertThat(client.expectRejected()).isTrue();
            }
        }

        // Valid JWT -> CONNECTED
        try (var validClient = StompClient.open(port)) {
            validClient.connect(valid);
        }
    }

    @Test
    void rejectsNonParticipantSubscribeAndClientStompSend() throws Exception {
        long roomId = openRoom(7);

        // Non-participant (user 9) cannot SUBSCRIBE to room topic
        try (var outsider = StompClient.open(port)) {
            outsider.connect(tokenFor(9));
            outsider.send("SUBSCRIBE\nid:sub-outsider\ndestination:/topic/chat/rooms/" + roomId + "\n\n\0");
            assertThat(outsider.expectRejected()).isTrue();
        }

        // Participant cannot persist/send messages via STOMP SEND (write path is REST-only)
        try (var sender = StompClient.open(port)) {
            sender.connect(tokenFor(7));
            sender.send("SEND\ndestination:/topic/chat/rooms/" + roomId + "\ncontent-type:application/json\n\n"
                    + "{\"clientMsgId\":\"ws-send\",\"content\":\"forbidden\"}\0");
            assertThat(sender.expectRejected()).isTrue();
        }
        assertThat(db.queryForObject("SELECT count(*) FROM chat_messages WHERE room_id = ?", Integer.class, roomId))
                .isZero();
    }

    @Test
    void enforcesAllowedOriginsWhitelistAndNegotiatesStompHeartbeat() throws Exception {
        // Non-whitelisted origin must be rejected at WebSocket handshake
        assertThatThrownBy(() -> HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Origin", "http://evil.example.com")
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), new WebSocket.Listener() {})
                .get(5, TimeUnit.SECONDS))
                .isInstanceOf(Exception.class);

        // Whitelisted default origins (3000 + Vite dev 5173 + Vite preview 4173) succeed and negotiate STOMP heartbeat
        for (String origin : java.util.List.of(
                "http://localhost:3000",
                "http://127.0.0.1:3000",
                "http://localhost:5173",
                "http://127.0.0.1:5173",
                "http://localhost:4173",
                "http://127.0.0.1:4173")) {
            try (var client = StompClient.open(port, origin)) {
                String connected = client.connectWithHeartbeat(tokenFor(7), "10000,10000");
                assertThat(connected).contains("heart-beat:10000,10000");
            }
        }

        assertThat(context.getBeansOfType(ThreadPoolTaskScheduler.class))
                .containsKey("chatBrokerTaskScheduler");
    }

    @Test
    void rejectsSubscribeWhenJwtExpiresAfterConnect() throws Exception {
        long roomId = openRoom(7);
        // Use 2s TTL so JWT whole-second exp truncation always leaves >1s headroom for CONNECT on CI runners.
        Instant expiresAt = Instant.now().plusSeconds(2);
        String shortLived = sign("sealed-auth", "7", 2);

        try (var client = StompClient.open(port)) {
            client.connect(shortLived);

            // Wait until wall clock is strictly past the JWT's expiration timestamp
            await().atMost(5, TimeUnit.SECONDS).until(() -> Instant.now().isAfter(expiresAt));

            client.send("SUBSCRIBE\nid:sub-expired\ndestination:/topic/chat/rooms/" + roomId + "\n\n\0");
            assertThat(client.expectRejected()).isTrue();
            assertThat(userRegistry.findSubscriptions(
                    sub -> ("/topic/chat/rooms/" + roomId).equals(sub.getDestination()))).isEmpty();
        }
    }

    @Test
    void broadcastsCommittedMessageViaRedisPubSubToMultipleSessionsAndSkipsRollbackAndDuplicate() throws Exception {
        long roomId = openRoom(7);

        BlockingQueue<String> redisEvents = new LinkedBlockingQueue<>();
        var spyContainer = new RedisMessageListenerContainer();
        spyContainer.setConnectionFactory(redisConnectionFactory);
        MessageListener spyListener = (message, pattern) ->
                redisEvents.offer(new String(message.getBody(), StandardCharsets.UTF_8));
        spyContainer.addMessageListener(spyListener, new ChannelTopic("chat:messages"));
        spyContainer.afterPropertiesSet();
        spyContainer.start();

        try (var senderTab1 = StompClient.open(port);
             var senderTab2 = StompClient.open(port);
             var recipientSession = StompClient.open(port)) {

            senderTab1.connect(tokenFor(7));
            senderTab2.connect(tokenFor(7));
            recipientSession.connect(tokenFor(8));

            senderTab1.subscribe("s1", "/topic/chat/rooms/" + roomId);
            senderTab2.subscribe("s2", "/topic/chat/rooms/" + roomId);
            recipientSession.subscribe("r1", "/topic/chat/rooms/" + roomId);

            String topic = "/topic/chat/rooms/" + roomId;
            await().atMost(5, TimeUnit.SECONDS).until(() ->
                    userRegistry.findSubscriptions(sub -> topic.equals(sub.getDestination())).size() == 3);

            var created = postMessage(roomId, 7, "live-1", "hello-multi-session");
            assertThat(created.statusCode()).isIn(200, 201);
            JsonNode ack = JSON.readTree(created.body());
            assertThat(ack.get("seq").asLong()).isEqualTo(1L);

            // Verify message actually passed through Redis Pub/Sub
            String redisPayload = redisEvents.poll(5, TimeUnit.SECONDS);
            assertThat(redisPayload).isNotNull();
            assertThat(JSON.readTree(redisPayload).get("seq").asLong()).isEqualTo(1L);

            // Verify ALL 3 sessions (same user 2 tabs + other participant) received the broadcast
            for (var session : java.util.List.of(senderTab1, senderTab2, recipientSession)) {
                String frame = session.awaitMessage(5, TimeUnit.SECONDS);
                assertThat(frame).isNotNull();
                JsonNode body = JSON.readTree(StompClient.extractBody(frame));
                assertThat(body.get("roomId").asLong()).isEqualTo(roomId);
                assertThat(body.get("seq").asLong()).isEqualTo(1L);
                assertThat(body.get("senderId").asLong()).isEqualTo(7L);
                assertThat(body.get("clientMsgId").asString()).isEqualTo("live-1");
                assertThat(body.get("content").asString()).isEqualTo("hello-multi-session");
            }

            // Duplicate idempotent POST must NOT emit another Redis/STOMP broadcast
            var duplicate = postMessage(roomId, 7, "live-1", "hello-multi-session");
            assertThat(duplicate.statusCode()).isIn(200, 201);
            assertThat(JSON.readTree(duplicate.body()).get("seq").asLong()).isEqualTo(1L);
            assertThat(redisEvents.poll(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(recipientSession.awaitMessage(300, TimeUnit.MILLISECONDS)).isNull();

            // DB rollback must NOT emit any Redis/STOMP broadcast and must NOT advance last_seq
            db.execute("ALTER TABLE chat_messages ADD CONSTRAINT test_chat_rollback CHECK (content <> 'force-rollback')");
            try {
                var failed = postMessage(roomId, 7, "rollback-msg", "force-rollback");
                assertThat(failed.statusCode()).isEqualTo(500);
                assertThat(redisEvents.poll(300, TimeUnit.MILLISECONDS)).isNull();
                assertThat(recipientSession.awaitMessage(300, TimeUnit.MILLISECONDS)).isNull();
                assertThat(db.queryForObject("SELECT last_seq FROM chat_rooms WHERE id = ?", Long.class, roomId))
                        .isEqualTo(1L);
            } finally {
                db.execute("ALTER TABLE chat_messages DROP CONSTRAINT test_chat_rollback");
            }
        } finally {
            spyContainer.stop();
            spyContainer.destroy();
        }
    }

    static final class StompClient implements AutoCloseable {
        private final WebSocket ws;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Void> closed = new CompletableFuture<>();
        private final StringBuilder buffer = new StringBuilder();

        private StompClient(WebSocket ws) {
            this.ws = ws;
        }

        static StompClient open(int port) throws Exception {
            return open(port, null);
        }

        static StompClient open(int port, String origin) throws Exception {
            var holder = new StompClient[1];
            var ready = new CompletableFuture<Void>();
            var builder = HttpClient.newHttpClient().newWebSocketBuilder();
            if (origin != null) {
                builder.header("Origin", origin);
            }
            WebSocket ws = builder
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), new WebSocket.Listener() {
                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            ready.join();
                            StompClient client = holder[0];
                            synchronized (client.buffer) {
                                client.buffer.append(data);
                                int nul;
                                while ((nul = client.buffer.indexOf("\0")) >= 0) {
                                    String frame = client.buffer.substring(0, nul);
                                    client.buffer.delete(0, nul + 1);
                                    if (!frame.isBlank()) {
                                        client.frames.offer(frame);
                                    }
                                }
                            }
                            webSocket.request(1);
                            return CompletableFuture.completedFuture(null);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            ready.join();
                            holder[0].closed.complete(null);
                            return CompletableFuture.completedFuture(null);
                        }

                        @Override
                        public void onError(WebSocket webSocket, Throwable error) {
                            ready.join();
                            holder[0].closed.complete(null);
                        }
                    })
                    .get(5, TimeUnit.SECONDS);
            holder[0] = new StompClient(ws);
            ready.complete(null);
            return holder[0];
        }

        void send(String rawFrame) throws Exception {
            ws.sendText(rawFrame, true).get(5, TimeUnit.SECONDS);
        }

        void connect(String jwt) throws Exception {
            send("CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer " + jwt + "\n\n\0");
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("Expected STOMP CONNECTED frame").isNotNull().startsWith("CONNECTED");
        }

        String connectWithHeartbeat(String jwt, String heartBeat) throws Exception {
            send("CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:" + heartBeat
                    + "\nAuthorization:Bearer " + jwt + "\n\n\0");
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("Expected STOMP CONNECTED frame").isNotNull().startsWith("CONNECTED");
            return frame;
        }

        void subscribe(String subId, String destination) throws Exception {
            send("SUBSCRIBE\nid:" + subId + "\ndestination:" + destination + "\n\n\0");
        }

        boolean expectRejected() throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                String frame = frames.poll(100, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    if (frame.startsWith("ERROR")) return true;
                    if (frame.startsWith("CONNECTED")) return false;
                }
                if (closed.isDone()) return true;
            }
            return false;
        }

        String awaitMessage(long timeout, TimeUnit unit) throws Exception {
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            while (System.nanoTime() < deadline) {
                long remaining = Math.max(1, deadline - System.nanoTime());
                String frame = frames.poll(remaining, TimeUnit.NANOSECONDS);
                if (frame == null) return null;
                if (frame.startsWith("MESSAGE")) return frame;
            }
            return null;
        }

        static String extractBody(String frame) {
            int idx = frame.indexOf("\n\n");
            if (idx >= 0) return frame.substring(idx + 2).trim();
            idx = frame.indexOf("\r\n\r\n");
            return idx >= 0 ? frame.substring(idx + 4).trim() : "";
        }

        @Override
        public void close() {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(1, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                ws.abort();
            }
        }
    }
}
