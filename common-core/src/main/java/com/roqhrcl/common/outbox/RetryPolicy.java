package com.roqhrcl.common.outbox;

import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;

record RetryPolicy(long initialMs, long maximumMs) {
    RetryPolicy {
        if (initialMs < 2 || maximumMs < initialMs || maximumMs == Long.MAX_VALUE)
            throw new IllegalArgumentException("Invalid retry delay range");
    }

    record Decision(OutboxStatus status, String reason, long delayMs) {}

    Decision classify(Throwable cause, int attempts) {
        // SerializationException may wrap a more specific conversion error.
        for (int depth = 0; depth < 32; depth++) {
            if (cause instanceof InvalidTopicException || cause instanceof SerializationException
                    || cause instanceof RecordTooLargeException) {
                return new Decision(OutboxStatus.QUARANTINED, cause.getClass().getSimpleName(), 0);
            }
            if (cause.getCause() == null || cause.getCause() == cause) break;
            cause = cause.getCause();
        }
        long cap = initialMs;
        for (int i = 0; i < attempts && cap < maximumMs; i++) {
            cap = cap > maximumMs / 2 ? maximumMs : cap * 2;
        }
        return new Decision(OutboxStatus.PENDING, cause.getClass().getSimpleName(),
                ThreadLocalRandom.current().nextLong(cap / 2, cap + 1));
    }
}
