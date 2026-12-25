package com.roqhrcl.sealed.reveal;

import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnBooleanProperty(name = "reveal.enabled", matchIfMissing = true)
class RevealScheduler {
    private final RevealWorker worker;

    RevealScheduler(RevealWorker worker) {
        this.worker = worker;
    }

    @Bean
    ThreadPoolTaskScheduler revealSchedulerPool() {
        return new ThreadPoolTaskScheduler();
    }

    @Scheduled(scheduler = "revealSchedulerPool", fixedDelayString = "${reveal.fixed-delay:${outbox.relay.fixed-delay:1000}}")
    void poll() {
        worker.run();
    }
}
