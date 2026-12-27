package com.roqhrcl.common.outbox;

import java.util.concurrent.*;
import org.springframework.kafka.core.KafkaTemplate;

/** A timeout reports an uncertain outcome. Keep the slot until the original send resolves. */
final class OutboxDispatcher {
    record Result(DeliveryStore.Claim claim, Throwable error) {}

    private final KafkaTemplate<String, String> kafka;
    private final Semaphore slots;
    private final Executor executor;

    OutboxDispatcher(KafkaTemplate<String, String> kafka, int capacity, Executor executor) {
        this.kafka = kafka;
        this.slots = new Semaphore(capacity);
        this.executor = executor;
    }

    int available() {
        return slots.availablePermits();
    }

    void send(DeliveryStore.Claim claim, BlockingQueue<Result> results) {
        if (!slots.tryAcquire()) throw new IllegalStateException("Claim exceeds available slots");
        try {
            // Metadata lookup can block inside send(). Never hold a transaction here.
            var delivery = CompletableFuture.supplyAsync(
                    () -> kafka.send(claim.topic(), claim.key(), claim.body()), executor)
                    .thenCompose(future -> future);
            delivery.whenComplete((ack, error) -> slots.release());
            delivery.copy().orTimeout(10, TimeUnit.SECONDS)
                    .whenComplete((ack, error) -> results.add(new Result(claim, error)));
        } catch (RejectedExecutionException rejected) {
            slots.release();
            results.add(new Result(claim, rejected));
        }
    }
}
