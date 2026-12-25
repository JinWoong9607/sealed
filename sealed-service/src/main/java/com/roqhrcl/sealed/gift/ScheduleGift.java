package com.roqhrcl.sealed.gift;

import com.roqhrcl.common.error.BusinessException;
import java.time.Instant;
import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_GIFT;

public record ScheduleGift(long recipientId, String title, String content, Instant revealAt) {
    void validate(String key) {
        if (recipientId <= 0 || invalid(title) || invalid(content) || revealAt == null
                || revealAt.isBefore(Instant.EPOCH) || revealAt.getEpochSecond() > 253402300799L
                || key == null || !key.matches("[!-~]{1,255}")) {
            throw new BusinessException(INVALID_GIFT);
        }
    }

    private static boolean invalid(String value) {
        return value == null || value.isBlank() || value.indexOf(0) >= 0;
    }

    @Override
    public String toString() {
        return "ScheduleGift[redacted]";
    }
}
