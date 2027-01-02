package com.roqhrcl.sealed.chat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.json.JsonMapper;

@Component
class ChatRedisSubscriber implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(ChatRedisSubscriber.class);

    private final SimpMessagingTemplate messagingTemplate;
    private final JsonMapper json;

    ChatRedisSubscriber(SimpMessagingTemplate messagingTemplate, JsonMapper json) {
        this.messagingTemplate = messagingTemplate;
        this.json = json;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String raw = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            ChatMessageResponse payload = json.readValue(raw, ChatMessageResponse.class);
            messagingTemplate.convertAndSend(
                    "/topic/chat/rooms/" + payload.roomId(),
                    raw,
                    Map.of(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON_VALUE)
            );
        } catch (RuntimeException error) {
            log.warn("CHAT_BROADCAST_FAILED exception={}", error.getClass().getSimpleName());
        }
    }
}
