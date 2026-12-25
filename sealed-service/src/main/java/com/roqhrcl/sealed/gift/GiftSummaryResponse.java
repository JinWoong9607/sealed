package com.roqhrcl.sealed.gift;

import java.time.Instant;

public record GiftSummaryResponse(long id, long senderId, long recipientId, String title,
                                  Instant createdAt, Instant revealAt, GiftDetailResponse.Status status) {
    @Override
    public String toString() {
        return "GiftSummaryResponse[id=" + id + ", status=" + status + "]";
    }
}
