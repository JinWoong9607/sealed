package com.roqhrcl.common.outbox;

import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import jakarta.persistence.EntityManager;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration
@ConditionalOnClass(name = "jakarta.persistence.EntityManager")
@ConditionalOnBooleanProperty(name = "outbox.enabled")
@AutoConfigurationPackage(basePackageClasses = OutboxEvent.class)
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    OutboxWriter outboxWriter(EntityManager entityManager, JsonMapper jsonMapper) {
        return new OutboxWriter(entityManager, jsonMapper);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.kafka.core.KafkaTemplate")
    @ConditionalOnBooleanProperty(name = "outbox.relay.enabled", matchIfMissing = true)
    @EnableConfigurationProperties(RelaySettings.class)
    @EnableScheduling
    static class RelayConfiguration {
        @Bean
        ThreadPoolTaskScheduler relayScheduler() {
            return new ThreadPoolTaskScheduler();
        }

        @Bean
        ThreadPoolTaskExecutor relaySendExecutor(RelaySettings settings) {
            var executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(settings.maxInFlight());
            executor.setMaxPoolSize(settings.maxInFlight());
            executor.setQueueCapacity(settings.maxInFlight());
            return executor;
        }

        @Bean
        @ConditionalOnMissingBean
        OutboxRelay outboxRelay(JdbcTemplate db, KafkaTemplate<String, String> kafkaTemplate,
                                TransactionTemplate transactionTemplate, RelaySettings settings,
                                @Qualifier("relaySendExecutor") ThreadPoolTaskExecutor executor) {
            return new OutboxRelay(db, kafkaTemplate, transactionTemplate, settings, executor);
        }
    }
}
