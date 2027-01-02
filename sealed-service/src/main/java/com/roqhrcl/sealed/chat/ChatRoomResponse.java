package com.roqhrcl.sealed.chat;

import java.time.Instant;

public record ChatRoomResponse(
        long id,
        long giftId,
        long lastSeq,
        long lastReadSeq,
        long unreadCount,
        Instant createdAt
) {}
