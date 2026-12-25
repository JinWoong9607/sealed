package com.roqhrcl.common.outbox;

import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.InvalidTopicException;
import java.util.concurrent.CompletionException;

/** Standalone sample of the real policy. No sleeps or broker dependencies. */
public class PolicyProbe {
    public static void main(String[] args) {
        var policy = new RetryPolicy(1000, 60000);
        var timeout = new TimeoutException();
        for (int attempt : new int[]{0,1,2,3,4,5,6,7,1000}) {
            long expected = Math.min(60000, 1000L << Math.min(6,attempt));
            long min = Long.MAX_VALUE, max = 0;
            for (int i=0;i<10000;i++) {
                var retry = policy.classify(timeout,attempt);
                long delay = retry.delayMs();
                if (retry.status()!=OutboxStatus.PENDING || delay<expected/2 || delay>expected)
                    throw new AssertionError(retry);
                min = Math.min(min,delay);
                max = Math.max(max,delay);
            }
            System.out.printf("attempt=%d samples=10000 range_ms=%d..%d%n",attempt,min,max);
        }
        if (policy.classify(new CompletionException(new InvalidTopicException("marker")),0).status()
                != OutboxStatus.QUARANTINED) throw new AssertionError();
    }
}
