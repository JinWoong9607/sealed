package com.roqhrcl.sealed.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnBooleanProperty(name = "payment.queue.enabled-sweep", matchIfMissing = true)
class QueueScheduler {
    private final PaymentQueue queue;

    QueueScheduler(PaymentQueue queue) {
        this.queue = queue;
    }

    @Bean
    ThreadPoolTaskScheduler queueSchedulerPool() {
        return new ThreadPoolTaskScheduler();
    }

    @Scheduled(scheduler = "queueSchedulerPool", fixedDelayString = "${payment.queue.interval-ms:1000}")
    void poll() {
        queue.promote();
    }
}
