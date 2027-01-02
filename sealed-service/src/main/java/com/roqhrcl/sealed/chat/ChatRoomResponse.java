package com.roqhrcl.sealed.chat;

import java.time.Instant;

public record ChatRoomResponse(long id, long giftId, long lastSeq, Instant createdAt) {}
