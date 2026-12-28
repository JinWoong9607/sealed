package com.roqhrcl.sealed;

import com.roqhrcl.sealed.gift.GiftService;
import com.roqhrcl.sealed.payment.PaymentService;
import com.roqhrcl.sealed.gift.ScheduleGift;
import java.time.Instant;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false",
        "payment.amount=700", "payment.pg.timeout-ms=10", "payment.reconcile.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired GiftService gifts;
    @Autowired PaymentService payments;
    static volatile String mode;
    long id;
    String path;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("payment.pg.mode", () -> mode);
    }

    @BeforeEach
    void create() {
        db.update("DELETE FROM sealed_gifts");
        mode = "APPROVE";
        db.update("DELETE FROM outbox");
        id = gifts.schedule(7, "new", new ScheduleGift(8, "title", "secret", Instant.now().plusSeconds(300))).id();
        path = "/api/sealeds/" + id + "/payments";
    }

    @AfterEach
    void clean() {
        db.update("DELETE FROM payments");
        db.update("DELETE FROM sealed_gifts");
    }

    ResultActions pay(String key, long amount) throws Exception {
        return mvc.perform(post(path).with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", key).contentType("application/json")
                .content("{\"amount\":" + amount + "}"));
    }

    @Test
    void unpaidIsPrivateAndApprovalSchedulesOnce() throws Exception {
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
        mvc.perform(get("/api/sealeds/" + id).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        pay("a", 1).andExpect(status().isBadRequest());
        pay("a", 700).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
        pay("a", 700).andExpect(jsonPath("$.status").value("PAID"));
        pay("a", 701).andExpect(status().isConflict());
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).containsExactly("SealedGiftScheduled");
    }

    @Test
    void timeoutBlocksRetryUntilLookup() throws Exception {
        mode = "TIMEOUT";
        pay("a", 700).andExpect(jsonPath("$.status").value("UNKNOWN"));
        pay("b", 700).andExpect(status().isConflict());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void failureReleasesOnlyForNewKey() throws Exception {
        mode = "DECLINE";
        pay("a", 700).andExpect(jsonPath("$.status").value("FAILED"));
        mode = "APPROVE";
        pay("a", 700).andExpect(jsonPath("$.status").value("FAILED"));
        pay("b", 700).andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void concurrentDifferentKeysChargeOnce() throws Exception {
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { barrier.await(); return pay("a", 700).andReturn().getResponse().getStatus(); });
            var b = pool.submit(() -> { barrier.await(); return pay("b", 700).andReturn().getResponse().getStatus(); });
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(db.queryForObject("SELECT count(*) FROM payments", Integer.class)).isOne();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lateApprovalRequiresRefund() throws Exception {
        mode = "TIMEOUT";
        pay("a", 700).andExpect(jsonPath("$.status").value("UNKNOWN"));
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", id);
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }

    @Test
    void paidCancellationRequiresRefund() throws Exception {
        pay("paid", 700).andExpect(jsonPath("$.status").value("PAID"));
        gifts.cancel(7, id);
        pay("paid", 700).andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox ORDER BY id", String.class))
                .containsExactly("SealedGiftScheduled", "SealedGiftCanceled");
    }

    @Test
    void unpaidCancellationIsSilent() throws Exception {
        gifts.cancel(7, id);
        pay("late", 700).andExpect(status().isConflict());
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }

    @Test
    void unauthorizedOrExpiredCannotStartCharge() throws Exception {
        mvc.perform(post(path).with(jwt().jwt(j -> j.subject("8"))).header("Idempotency-Key", "bad")
                .contentType("application/json").content("{\"amount\":700}")).andExpect(status().isNotFound());
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", id);
        pay("late", 700).andExpect(status().isConflict());
        assertThat(db.queryForObject("SELECT count(*) FROM payments", Integer.class)).isZero();
        assertThat(gifts.list(8, false, null, null, 10)).isEmpty();
    }

    @Test
    void sameSenderCannotReuseKeyForAnotherGift() throws Exception {
        pay("a", 700).andExpect(status().isOk());
        long other = gifts.schedule(7, "other", new ScheduleGift(8, "other", "s", Instant.now().plusSeconds(300))).id();
        path = "/api/sealeds/" + other + "/payments";
        pay("a", 700).andExpect(status().isConflict());
    }

    @Test
    void rejectsUnrecognizedPaymentInputs() throws Exception {
        mvc.perform(post(path).with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", "key").contentType("application/json")
                .content("{\"amount\":700,\"mode\":\"APPROVE\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void providerErrorNeedsDefinitiveLookupBeforeRetry() throws Exception {
        mode = "ERROR";
        pay("a", 700).andExpect(jsonPath("$.status").value("UNKNOWN"));
        pay("b", 700).andExpect(status().isConflict());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("FAILED"));
        mode = "APPROVE";
        pay("b", 700).andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void outboxFailureRollsBackConfirmationButLookupRecoversReceipt() throws Exception {
        db.execute("ALTER TABLE outbox ADD CONSTRAINT block_schedule CHECK(event_type <> 'SealedGiftScheduled')");
        try {
            pay("a", 700).andExpect(status().isInternalServerError());
            assertThat(db.queryForObject("SELECT payment_pending FROM sealed_gifts WHERE id=?", Boolean.class, id)).isTrue();
            assertThat(db.queryForObject("SELECT status FROM payments WHERE gift_id=?", String.class, id))
                    .isEqualTo("PROCESSING");
        } finally {
            db.execute("ALTER TABLE outbox DROP CONSTRAINT block_schedule");
        }
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("PAID"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).containsExactly("SealedGiftScheduled");
    }

    @Test
    void concurrentSameKeyAndRepeatedRecoveryUseOneReceipt() throws Exception {
        mode = "TIMEOUT";
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> request = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return pay("retry", 700).andReturn().getResponse().getStatus();
            };
            var left = pool.submit(request);
            var right = pool.submit(request);
            assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(db.queryForObject("""
                SELECT count(*) FROM payments p JOIN mock_pg_receipts m ON p.id=m.payment_id
                WHERE gift_id=?
                """, Integer.class, id)).isOne();
        payments.reconcile(10);
        payments.reconcile(10);
        pay("retry", 700).andExpect(jsonPath("$.status").value("PAID"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).containsExactly("SealedGiftScheduled");
    }

    @Test
    void canceledDuringUnknownGoesDirectlyToRefund() throws Exception {
        mode = "TIMEOUT";
        pay("a", 700).andExpect(jsonPath("$.status").value("UNKNOWN"));
        gifts.cancel(7, id);
        payments.reconcile(10);
        pay("a", 700).andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }
}
