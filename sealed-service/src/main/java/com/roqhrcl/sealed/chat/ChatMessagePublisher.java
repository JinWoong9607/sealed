package com.roqhrcl.sealed.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

@Component
class ChatMessagePublisher {
    private static final Logger log = LoggerFactory.getLogger(ChatMessagePublisher.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final String channel;

    ChatMessagePublisher(
            StringRedisTemplate redis,
            JsonMapper json,
            @Value("${chat.redis.channel:chat:messages}") String channel
    ) {
        this.redis = redis;
        this.json = json;
        this.channel = channel;
    }

    void publishAfterCommit(ChatMessageResponse message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(message);
                }
            });
        } else {
            publish(message);
        }
    }

    private void publish(ChatMessageResponse message) {
        try {
            redis.convertAndSend(channel, json.writeValueAsString(message));
        } catch (RuntimeException error) {
            // Never log chat content. Clients recover missed pushes via afterSeq.
            log.warn("CHAT_FANOUT_FAILED roomId={} seq={} exception={}",
                    message.roomId(), message.seq(), error.getClass().getSimpleName());
        }
    }
}
