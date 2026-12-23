package com.roqhrcl.sealed;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.redpanda.RedpandaContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));
	}

	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return new GenericContainer<>(DockerImageName.parse("redis:8")).withExposedPorts(6379);
	}

    @Bean
    @ServiceConnection
    RedpandaContainer redpandaContainer() {
        var broker = new RedpandaContainer(DockerImageName.parse("redpandadata/redpanda:v24.2.7"));
        // Allow a dedicated data volume on small Docker runners without changing broker thresholds.
        String tmpfs = System.getenv("TEST_REDPANDA_TMPFS");
        if (tmpfs != null && !tmpfs.isBlank()) {
            broker.withTmpFs(java.util.Map.of("/var/lib/redpanda/data", tmpfs));
        }
        return broker;
    }

}
