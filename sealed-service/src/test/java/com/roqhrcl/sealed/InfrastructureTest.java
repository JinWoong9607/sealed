package com.roqhrcl.sealed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@DirtiesContext
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class InfrastructureTest {
    @Autowired ApplicationContext context;
    @Autowired KafkaTemplate<String,String> kafka;

    @Test
    void producerFailureOmitsKeyAndBody(CapturedOutput logs) {
        assertThatThrownBy(() -> kafka.send("invalid topic", "sensitive-key", "private-marker").get())
                .hasRootCauseInstanceOf(org.apache.kafka.common.errors.InvalidTopicException.class);
        assertThat(logs.getAll()).contains("KAFKA_SEND_FAILED").doesNotContain("sensitive-key", "private-marker");
    }

    @Test
    void scheduledTasksUseIndependentPools() throws Exception {
        var pools = context.getBeansOfType(TaskScheduler.class);
        assertThat(pools).containsKeys("relayScheduler", "revealSchedulerPool");
        assertThat(pools.get("relayScheduler")).isNotSameAs(pools.get("revealSchedulerPool"));
        for (var bean : java.util.List.of("outboxRelay", "revealScheduler")) {
            var methods = context.getType(bean).getDeclaredMethods();
            assertThat(methods).anyMatch(method -> method.isAnnotationPresent(Scheduled.class)
                    && method.getAnnotation(Scheduled.class).scheduler().equals(
                            bean.equals("outboxRelay") ? "relayScheduler" : "revealSchedulerPool"));
        }
    }
}
