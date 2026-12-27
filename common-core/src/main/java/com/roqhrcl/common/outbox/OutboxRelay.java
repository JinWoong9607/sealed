package com.roqhrcl.common.outbox;

import java.util.List;
import java.util.concurrent.*;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

public class OutboxRelay {
    private final DeliveryStore store;
    private final OutboxDispatcher dispatcher;
    private final RelaySettings settings;
    private final RetryPolicy retry;

    public OutboxRelay(JdbcTemplate db, KafkaTemplate<String, String> kafka, TransactionTemplate tx,
                       RelaySettings settings, Executor executor) {
        store = new DeliveryStore(db, tx, settings.leaseMs());
        dispatcher = new OutboxDispatcher(kafka, settings.maxInFlight(), executor);
        this.settings = settings;
        retry = new RetryPolicy(settings.retryInitialMs(), settings.retryMaxMs());
    }

    @Scheduled(scheduler = "relayScheduler", fixedDelayString = "${outbox.relay.fixed-delay:1000}")
    public synchronized void relay() {
        long start = System.nanoTime();
        for (int round = 0; round < settings.maxRounds(); round++) {
            if (Thread.currentThread().isInterrupted()) return;
            if (System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(settings.drainMs())) return;
            int capacity = Math.min(settings.batchSize(), dispatcher.available());
            if (capacity == 0) return;
            var claims = store.claim(capacity);
            if (claims.isEmpty() || !dispatch(claims)) return;
        }
    }

    // Process completions in ACK order on the dedicated relay thread, not the producer I/O thread.
    private boolean dispatch(List<DeliveryStore.Claim> claims) {
        var completed = new ArrayBlockingQueue<OutboxDispatcher.Result>(claims.size());
        claims.forEach(claim -> dispatcher.send(claim, completed));
        boolean healthy = true;
        for (int i = 0; i < claims.size(); i++) {
            try {
                var result = completed.take();
                if (result.error() == null) {
                    store.finish(result.claim(), OutboxStatus.PUBLISHED, null, 0);
                } else {
                    failed(result.claim(), result.error());
                    healthy = false;
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return healthy;
    }

    private void failed(DeliveryStore.Claim claim, Throwable cause) {
        var decision = retry.classify(cause, claim.attempts());
        if (store.finish(claim, decision.status(), decision.reason(), decision.delayMs())) {
            LoggerFactory.getLogger(OutboxRelay.class)
                    .warn("OUTBOX_{} cause={}", decision.status(), decision.reason());
        }
    }
}
