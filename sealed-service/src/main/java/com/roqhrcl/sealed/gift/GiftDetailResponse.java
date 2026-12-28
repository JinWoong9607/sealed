package com.roqhrcl.sealed.gift;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record GiftDetailResponse(long id, long senderId, long recipientId, String title,
                                 Instant createdAt, Instant revealAt, Status status, String content) {
    public enum Status { PAYMENT_PENDING, SCHEDULED, REVEALED, CANCELED }

    @Override
    public String toString() {
        return "GiftDetailResponse[id=" + id + ", status=" + status + "]";
    }
}
