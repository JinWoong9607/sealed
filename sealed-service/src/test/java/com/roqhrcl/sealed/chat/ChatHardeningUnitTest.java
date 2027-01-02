package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ChatHardeningUnitTest {

    @Test
    void stompSubscribeRevalidatesJwtExpiryUsingInjectedClock() {
        Instant issuedAt = Instant.parse("2027-01-02T00:00:00Z");
        Instant expiresAt = issuedAt.plusSeconds(60);
        var currentTime = new AtomicReference<>(issuedAt.plusSeconds(30));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return currentTime.get(); }
        };

        JwtDecoder decoder = mock(JwtDecoder.class);
        ChatService chatService = mock(ChatService.class);
        when(chatService.isRoomParticipant(10L, 7L)).thenReturn(true);

        var interceptor = new ChatStompInterceptor(decoder, chatService, mutableClock);
        MessageChannel channel = mock(MessageChannel.class);

        Jwt validJwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("7")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();

        // Before expiry -> allowed
        assertThatCode(() -> interceptor.preSend(subscribeMessage(validJwt, "/topic/chat/rooms/10"), channel))
                .doesNotThrowAnyException();

        // Exactly at expiry -> rejected with "Expired JWT"
        currentTime.set(expiresAt);
        assertThatThrownBy(() -> interceptor.preSend(subscribeMessage(validJwt, "/topic/chat/rooms/10"), channel))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("Expired JWT");

        // After expiry -> rejected with "Expired JWT"
        currentTime.set(expiresAt.plusSeconds(1));
        assertThatThrownBy(() -> interceptor.preSend(subscribeMessage(validJwt, "/topic/chat/rooms/10"), channel))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("Expired JWT");

        // Missing exp claim -> rejected with "Expired JWT"
        Jwt noExpJwt = Jwt.withTokenValue("tok-no-exp")
                .header("alg", "RS256")
                .subject("7")
                .issuedAt(issuedAt)
                .build();
        currentTime.set(issuedAt.plusSeconds(1));
        assertThatThrownBy(() -> interceptor.preSend(subscribeMessage(noExpJwt, "/topic/chat/rooms/10"), channel))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("Expired JWT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rateLimiterFailsOpenOnRedisOutageAndSkipsRedisWhenDisabled(CapturedOutput logs) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        // Disabled -> never touches Redis
        var disabled = new ChatRateLimiter(redis, false, 1, 10);
        disabled.checkAllowed(10L, 7L);
        disabled.checkAllowed(10L, 7L);
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any());

        // Enabled + Redis outage -> fail-open with warning log (no message content)
        when(redis.execute(any(RedisScript.class), Mockito.eq(List.of("chat:rl:10:7")), anyString()))
                .thenThrow(new RedisConnectionFailureException("connection refused"));
        var enabled = new ChatRateLimiter(redis, true, 1, 10);
        assertThatCode(() -> enabled.checkAllowed(10L, 7L)).doesNotThrowAnyException();
        assertThat(logs.getAll())
                .contains("CHAT_RATE_LIMIT_UNAVAILABLE")
                .contains("roomId=10")
                .contains("userId=7");

        // Enabled + over limit -> 429 BusinessException
        Mockito.reset(redis);
        when(redis.execute(any(RedisScript.class), Mockito.eq(List.of("chat:rl:10:7")), anyString()))
                .thenReturn(2L);
        assertThatThrownBy(() -> enabled.checkAllowed(10L, 7L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo("CHAT_RATE_LIMITED");
    }

    @Test
    void lockRoomDistinguishesLockTimeoutAndDeadlockLogsWhileReturning503(CapturedOutput logs) {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var repo = new ChatRepository(db, 2000L);

        when(db.queryForList(anyString(), Mockito.eq(Long.class), Mockito.eq(10L)))
                .thenThrow(new CannotAcquireLockException("timeout", new SQLException("lock timeout", "55P03")));
        assertThatThrownBy(() -> repo.lockRoom(10L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo("CHAT_LOCK_TIMEOUT");
        assertThat(logs.getAll())
                .contains("CHAT_LOCK_TIMEOUT")
                .contains("roomId=10")
                .contains("sqlState=55P03");

        when(db.queryForList(anyString(), Mockito.eq(Long.class), Mockito.eq(11L)))
                .thenThrow(new CannotAcquireLockException("deadlock", new SQLException("deadlock", "40P01")));
        assertThatThrownBy(() -> repo.lockRoom(11L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().code())
                .isEqualTo("CHAT_LOCK_TIMEOUT");
        assertThat(logs.getAll())
                .contains("CHAT_LOCK_DEADLOCK")
                .contains("roomId=11")
                .contains("sqlState=40P01");
    }

    private static Message<byte[]> subscribeMessage(Jwt jwt, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setUser(new JwtAuthenticationToken(jwt));
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
