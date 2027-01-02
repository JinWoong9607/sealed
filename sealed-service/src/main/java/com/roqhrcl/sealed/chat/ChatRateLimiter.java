package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import static com.roqhrcl.sealed.error.SealedErrorCode.CHAT_RATE_LIMITED;

@Component
class ChatRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(ChatRateLimiter.class);

    // Atomic fixed-window counter: INCR + EXPIRE in a single Redis round-trip so keys never leak without TTL.
    private static final String FIXED_WINDOW_LUA = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 or redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return current
            """;

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script;
    private final boolean enabled;
    private final int maxRequests;
    private final long windowSeconds;

    ChatRateLimiter(
            StringRedisTemplate redis,
            @Value("${chat.rate-limit.enabled:true}") boolean enabled,
            @Value("${chat.rate-limit.max-requests:20}") int maxRequests,
            @Value("${chat.rate-limit.window-seconds:10}") long windowSeconds
    ) {
        if (maxRequests < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("chat.rate-limit");
        }
        this.redis = redis;
        this.script = new DefaultRedisScript<>(FIXED_WINDOW_LUA, Long.class);
        this.enabled = enabled;
        this.maxRequests = maxRequests;
        this.windowSeconds = windowSeconds;
    }

    void checkAllowed(long roomId, long userId) {
        if (!enabled) {
            return;
        }
        String key = "chat:rl:" + roomId + ":" + userId;
        Long current;
        try {
            current = redis.execute(script, List.of(key), Long.toString(windowSeconds));
        } catch (RuntimeException error) {
            // Fail-open on Redis outage so PostgreSQL-backed chat writes remain available.
            // Never log chat message content.
            log.warn("CHAT_RATE_LIMIT_UNAVAILABLE roomId={} userId={} exception={}",
                    roomId, userId, error.getClass().getSimpleName());
            return;
        }
        if (current != null && current > maxRequests) {
            throw new BusinessException(CHAT_RATE_LIMITED);
        }
    }
}
