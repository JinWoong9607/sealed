package com.roqhrcl.sealed.reveal;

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

    @Scheduled(fixedDelayString = "${reveal.fixed-delay:${outbox.relay.fixed-delay:1000}}")
    void poll() {
        worker.run();
    }
}
