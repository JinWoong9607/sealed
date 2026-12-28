package com.roqhrcl.sealed;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.redpanda.RedpandaContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {
    // Separate histories for consumers that read from earliest on the same broker.
    static final String DLT_SOURCE = "test-dead-letter";
    static final String DUPLICATES = "test-idempotency";
    static final String RELAY = "test-outbox-relay";

    @Bean
    KafkaAdmin.NewTopics testTopics() {
        return new KafkaAdmin.NewTopics(TopicBuilder.name(DLT_SOURCE).build(),
                TopicBuilder.name(DLT_SOURCE + "-dlt").build(),
                TopicBuilder.name(DUPLICATES).build(), TopicBuilder.name(RELAY).build());
    }

    // Owned by the test JVM (Ryuk cleanup), never stopped by a cached Spring context.
    // Multiple cached Spring contexts share one Postgres container with the production 20-connection pool default.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withCommand("postgres", "-c", "max_connections=300");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8").withExposedPorts(6379);
    private static final RedpandaContainer BROKER = broker();

    static {
        POSTGRES.start();
        REDIS.start();
        BROKER.start();
    }

    PostgreSQLContainer postgresContainer() { return POSTGRES; }
    GenericContainer<?> redisContainer() { return REDIS; }
    RedpandaContainer redpandaContainer() { return BROKER; }

    @Bean
    DynamicPropertyRegistrar connections() {
        return registry -> {
            registry.add("spring.datasource.url", postgresContainer()::getJdbcUrl);
            registry.add("spring.datasource.username", postgresContainer()::getUsername);
            registry.add("spring.datasource.password", postgresContainer()::getPassword);
            registry.add("spring.data.redis.host", redisContainer()::getHost);
            registry.add("spring.data.redis.port", redisContainer()::getFirstMappedPort);
            registry.add("spring.kafka.bootstrap-servers", redpandaContainer()::getBootstrapServers);
        };
    }

    private static RedpandaContainer broker() {
        var broker = new RedpandaContainer(DockerImageName.parse("redpandadata/redpanda:v24.2.7"));
        // Allow a dedicated data volume on small Docker runners without changing broker thresholds.
        String tmpfs = System.getenv("TEST_REDPANDA_TMPFS");
        if (tmpfs != null && !tmpfs.isBlank()) {
            broker.withTmpFs(java.util.Map.of("/var/lib/redpanda/data", tmpfs));
        }
        return broker;
    }
}
