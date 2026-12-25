package com.roqhrcl.sealed;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false"})
@Import(TestcontainersConfiguration.class)
class DeliveryMigrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate db;

    @org.junit.jupiter.api.AfterEach
    void removeFixture() {
        db.execute("DROP SCHEMA IF EXISTS old_delivery CASCADE");
    }

    @Test
    void backfillLegacyAndPreservePublication() {
        var config = Flyway.configure().dataSource(dataSource).schemas("old_delivery");
        config.target("5").load().migrate();
        db.update("""
            INSERT INTO old_delivery.outbox(event_id, aggregate_id, event_type, topic, payload, occurred_at, last_failed_at, published_at)
            VALUES (gen_random_uuid(),'1','SealedGiftScheduled','sealed-events','{}',now()-interval '1 hour',null,now()),
                   (gen_random_uuid(),'1','SealedGiftRevealed','sealed-events','{}',now()-interval '1 hour',now(),null)
            """);
        Flyway.configure().dataSource(dataSource).schemas("old_delivery").load().migrate();
        assertThat(db.queryForList("""
            SELECT status || aggregate_sequence FROM old_delivery.outbox
            WHERE next_attempt_at=coalesce(last_failed_at,occurred_at) ORDER BY id
            """,String.class)).containsExactly("PUBLISHED1","PENDING2");
        assertThat(db.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname='old_delivery'", String.class))
                .contains("outbox_pending_attempt_idx","outbox_one_claim_per_aggregate",
                          "outbox_expired_lease_idx","outbox_unfinished_aggregate_idx");
    }
}
