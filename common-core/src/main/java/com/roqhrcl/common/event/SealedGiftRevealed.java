package com.roqhrcl.common.event;

import java.time.Instant;

public record SealedGiftRevealed(long giftId, long recipientId, Instant revealAt) {
    public static final String TYPE = "SealedGiftRevealed";
    public static final int VERSION = 1;

    public EventEnvelope<SealedGiftRevealed> envelope() {
        return EventEnvelope.of(TYPE, VERSION, Long.toString(giftId), this);
    }
}
