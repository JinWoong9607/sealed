package com.roqhrcl.common.outbox;

import com.roqhrcl.common.observability.RequestTrace;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.apache.kafka.clients.producer.ProducerRecord;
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
            var delivery = CompletableFuture.supplyAsync(() -> dispatch(claim), executor)
                    .thenCompose(future -> future);
            delivery.whenComplete((ack, error) -> slots.release());
            delivery.copy().orTimeout(10, TimeUnit.SECONDS)
                    .whenComplete((ack, error) -> results.add(new Result(claim, error)));
        } catch (RejectedExecutionException rejected) {
            slots.release();
            results.add(new Result(claim, rejected));
        }
    }

    private CompletableFuture<?> dispatch(DeliveryStore.Claim claim) {
        if (claim.traceId() == null) {
            return kafka.send(claim.topic(), claim.key(), claim.body());
        }
        var record = new ProducerRecord<String, String>(claim.topic(), claim.key(), claim.body());
        record.headers().add(RequestTrace.HEADER, claim.traceId().getBytes(StandardCharsets.UTF_8));
        return kafka.send(record);
    }
}
