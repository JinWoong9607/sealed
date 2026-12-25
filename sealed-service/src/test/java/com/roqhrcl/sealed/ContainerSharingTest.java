package com.roqhrcl.sealed;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.testcontainers.containers.GenericContainer;

import static org.junit.jupiter.api.Assertions.*;

class ContainerSharingTest {
    @Test
    void independentContextsShareOneContainerSet() {
        try (var survivor = context()) {
            var containers = containers(survivor);
            var ids = containers.stream().map(GenericContainer::getContainerId).toList();
            try (var other = context()) {
                var peers = containers(other);
                for (int i = 0; i < containers.size(); i++) {
                    assertSame(containers.get(i), peers.get(i));
                }
            }
            for (int i = 0; i < containers.size(); i++) {
                assertTrue(containers.get(i).isRunning());
                assertEquals(ids.get(i), containers.get(i).getContainerId());
            }
        }
    }

    private AnnotationConfigApplicationContext context() {
        return new AnnotationConfigApplicationContext(TestcontainersConfiguration.class);
    }

    private List<GenericContainer<?>> containers(AnnotationConfigApplicationContext context) {
        var config = context.getBean(TestcontainersConfiguration.class);
        return List.of(config.postgresContainer(), config.redisContainer(), config.redpandaContainer());
    }
}
