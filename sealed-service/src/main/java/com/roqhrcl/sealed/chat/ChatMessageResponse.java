package com.roqhrcl.sealed.chat;

import java.time.Instant;

public record ChatMessageResponse(
        long id,
        long roomId,
        long seq,
        long senderId,
        String clientMsgId,
        String content,
        Instant createdAt
) {}
