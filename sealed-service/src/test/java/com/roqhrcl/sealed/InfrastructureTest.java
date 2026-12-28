package com.roqhrcl.sealed;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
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
    @Autowired DataSource dataSource;

    @Test
    void producerFailureOmitsKeyAndBody(CapturedOutput logs) {
        assertThatThrownBy(() -> kafka.send("invalid topic", "sensitive-key", "private-marker").get())
                .hasRootCauseInstanceOf(org.apache.kafka.common.errors.InvalidTopicException.class);
        assertThat(logs.getAll()).contains("KAFKA_SEND_FAILED").doesNotContain("sensitive-key", "private-marker");
    }

    @Test
    void refundsHaveDedicatedThread() throws Exception {
        var pools = context.getBeansOfType(TaskScheduler.class);
        assertThat(pools).containsKeys("refundScheduler", "paymentScheduler");
        for (var name : java.util.List.of("refund", "payment")) {
            var method = context.getType(name + "Reconciler").getDeclaredMethod("poll");
            assertThat(method.getAnnotation(Scheduled.class).scheduler()).isEqualTo(name + "Scheduler");
        }
        var refund = new java.util.concurrent.CompletableFuture<Thread>();
        var payment = new java.util.concurrent.CompletableFuture<Thread>();
        pools.get("refundScheduler").schedule(() -> refund.complete(Thread.currentThread()), java.time.Instant.now());
        pools.get("paymentScheduler").schedule(() -> payment.complete(Thread.currentThread()), java.time.Instant.now());
        assertThat(refund.get(5, java.util.concurrent.TimeUnit.SECONDS))
                .isNotSameAs(payment.get(5, java.util.concurrent.TimeUnit.SECONDS));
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

    @Test
    void appliesM4TunedDefaults() throws Exception {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        assertThat(((HikariDataSource) dataSource).getMaximumPoolSize()).isEqualTo(20);
        assertThat(context.getEnvironment().getProperty("payment.refund.interval-ms", Long.class)).isEqualTo(1000L);
        var poll = context.getType("refundReconciler").getDeclaredMethod("poll");
        assertThat(context.getEnvironment().resolveRequiredPlaceholders(
                poll.getAnnotation(Scheduled.class).fixedDelayString())).isEqualTo("1000");
    }
}
