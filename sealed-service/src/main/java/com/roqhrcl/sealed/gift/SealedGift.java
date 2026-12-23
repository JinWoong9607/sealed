package com.roqhrcl.sealed.gift;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SealedGift(long id, long senderId, long recipientId, String title,
                         Instant createdAt, Instant revealAt, Status status, String content) {
    enum Status { SCHEDULED, REVEALED, CANCELED }

    @Override
    public String toString() {
        return "SealedGift[id=" + id + ", status=" + status + "]";
    }
}
