package com.roqhrcl.sealed.payment;

import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnBooleanProperty(name = "payment.reconcile.enabled", matchIfMissing = true)
class PaymentReconciler {
    private final PaymentService service;
    private final int batch;

    PaymentReconciler(PaymentService service, @Value("${payment.reconcile.batch-size:100}") int batch) {
        if (batch < 1) throw new IllegalArgumentException("payment.reconcile.batch-size");
        this.service = service;
        this.batch = batch;
    }

    @Bean
    ThreadPoolTaskScheduler paymentScheduler() {
        return new ThreadPoolTaskScheduler();
    }

    @Scheduled(scheduler = "paymentScheduler", fixedDelayString = "${payment.reconcile.interval-ms:5000}")
    void poll() {
        service.reconcile(batch);
    }
}
