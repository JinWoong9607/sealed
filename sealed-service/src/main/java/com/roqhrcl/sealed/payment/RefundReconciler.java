package com.roqhrcl.sealed.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnBooleanProperty(name = "payment.refund.enabled", matchIfMissing = true)
class RefundReconciler {
    private final RefundWorker worker;

    RefundReconciler(RefundWorker worker) {
        this.worker = worker;
    }

    @Bean
    ThreadPoolTaskScheduler refundScheduler() {
        return new ThreadPoolTaskScheduler();
    }

    @Scheduled(scheduler = "refundScheduler", fixedDelayString = "${payment.refund.interval-ms:5000}")
    void poll() {
        worker.run();
    }
}
