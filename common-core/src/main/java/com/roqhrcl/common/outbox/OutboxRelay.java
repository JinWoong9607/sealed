package com.roqhrcl.common.outbox;

import java.util.concurrent.*;

import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

public class OutboxRelay {
    private final DeliveryStore store;
    private final KafkaTemplate<String,String> kafka;
    private final int batch;
    private final RetryPolicy retry;

    public OutboxRelay(JdbcTemplate db, KafkaTemplate<String,String> kafka, TransactionTemplate tx, RelaySettings settings) {
        this.store = new DeliveryStore(db,tx,settings.leaseMs());
        this.kafka = kafka;
        this.batch = settings.batchSize();
        retry = new RetryPolicy(settings.retryInitialMs(), settings.retryMaxMs());
    }

    @Scheduled(scheduler = "relayScheduler", fixedDelayString = "${outbox.relay.fixed-delay:1000}")
    public void relay() {
        for (var claim : store.claim(batch)) {
            try {
                kafka.send(claim.topic(),claim.key(),claim.body()).get(10,TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                failed(claim,failure);
                continue;
            }
            store.finish(claim,OutboxStatus.PUBLISHED,null,0);
        }
    }

    private void failed(DeliveryStore.Claim claim, Throwable cause) {
        var decision = retry.classify(cause,claim.attempts());
        if (store.finish(claim,decision.status(),decision.reason(),decision.delayMs())) {
            LoggerFactory.getLogger(OutboxRelay.class).warn("OUTBOX_{} cause={}",decision.status(),decision.reason());
        }
    }
}
