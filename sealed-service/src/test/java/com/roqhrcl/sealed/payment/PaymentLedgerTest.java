package com.roqhrcl.sealed.payment;

import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class PaymentLedgerTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    static JdbcTemplate db;

    @BeforeAll
    static void migrate() {
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        db = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target("11").load().migrate();
        db.update("""
                INSERT INTO sealed_gifts(sender_id, recipient_id, title, content, created_at, reveal_at,
                                         idempotency_key, request_hash)
                VALUES (1,2,'gift','secret',now(),now()+interval '1 hour','legacy','hash')
                """);
        Flyway.configure().dataSource(source).load().migrate();
    }

    private int insert(String key, String status, long amount) {
        return db.update("""
                INSERT INTO payments(id, gift_id, idempotency_key, status, amount)
                VALUES (?,1,?,?,?)
                """, UUID.randomUUID(), key, status, amount);
    }

    @Test
    void preservesLegacyGiftAndRejectsInvalidAmount() {
        assertThat(db.queryForObject("SELECT content FROM sealed_gifts WHERE id=1 AND NOT payment_pending", String.class)).isEqualTo("secret");
        assertThatThrownBy(() -> insert("invalid", "FAILED", 0))
                .rootCause().isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
    }

    @Test
    void onlyFailedReleasesGiftButNeverItsKey() {
        assertThat(insert("first", "FAILED", 100)).isOne();
        assertThatThrownBy(() -> insert("first", "FAILED", 100)).isInstanceOf(DuplicateKeyException.class);
        assertThat(insert("retry", "UNKNOWN", 100)).isOne();
        for (String status : java.util.List.of("UNKNOWN", "PROCESSING", "PAID", "REFUND_PENDING", "REFUNDED")) {
            db.update("UPDATE payments SET status=? WHERE idempotency_key='retry'", status);
            assertThatThrownBy(() -> insert("again", "PROCESSING", 100))
                    .as(status).isInstanceOf(DuplicateKeyException.class);
        }
    }

    @Test
    void timeoutDoesNotLoseApprovalOrPermitAmountChange() {
        var env = new MockEnvironment().withProperty("payment.pg.mode", "TIMEOUT");
        var pg = new MockPgAdapter(db, env, 1);
        UUID id = UUID.randomUUID();
        assertThat(pg.charge(id, 700)).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(pg.lookup(id, 700)).isEqualTo(PaymentStatus.PAID);
        env.setProperty("payment.pg.mode", "DECLINE");
        assertThat(pg.charge(id, 700)).isEqualTo(PaymentStatus.PAID);
        assertThatThrownBy(() -> pg.charge(id, 800)).isInstanceOf(IllegalArgumentException.class);
    }
}
