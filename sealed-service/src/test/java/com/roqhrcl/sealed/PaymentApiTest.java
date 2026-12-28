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
        "spring.data.redis.timeout=500ms", "payment.queue.prefix=m33-test:", "payment.queue.capacity=2", "payment.queue.slots=1", "payment.queue.enabled-sweep=false",
        "payment.refund.enabled=false", "payment.amount=700", "payment.pg.timeout-ms=10", "payment.reconcile.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired GiftService gifts;
    @Autowired PaymentService payments;
    @Autowired com.roqhrcl.sealed.payment.RefundWorker worker;
    @Autowired TestcontainersConfiguration containers;
    @Autowired javax.sql.DataSource source;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;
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
        redis.delete(java.util.List.of("m33-test:waiting", "m33-test:expiry", "m33-test:active",
                "m33-test:tokens", "m33-test:sequence", "m33-test:owners"));
        db.update("DELETE FROM payments");
        db.update("DELETE FROM sealed_gifts");
    }

    ResultActions withoutToken(String key, long amount) throws Exception {
        return mvc.perform(post(path).with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", key).contentType("application/json")
                .content("{\"amount\":" + amount + "}"));
    }

    @Test
    void unpaidIsPrivateAndApprovalSchedulesOnce() throws Exception {
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
        mvc.perform(get("/api/sealeds/" + id).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        withoutToken("a", 1).andExpect(status().isBadRequest());
        submit(admit(id), "a").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
        withoutToken("a", 700).andExpect(jsonPath("$.status").value("PAID"));
        withoutToken("a", 701).andExpect(status().isConflict());
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).containsExactly("SealedGiftScheduled");
    }

    @Test
    void timeoutBlocksRetryUntilLookup() throws Exception {
        mode = "TIMEOUT";
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
        withoutToken("b", 700).andExpect(status().isConflict());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void failureReleasesOnlyForNewKey() throws Exception {
        mode = "DECLINE";
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("FAILED"));
        mode = "APPROVE";
        withoutToken("a", 700).andExpect(jsonPath("$.status").value("FAILED"));
        submit(admit(id), "b").andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void concurrentDifferentKeysChargeOnce() throws Exception {
        String token = admit(id);
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { barrier.await(); return submit(token, "a").andReturn().getResponse().getStatus(); });
            var b = pool.submit(() -> { barrier.await(); return submit(token, "b").andReturn().getResponse().getStatus(); });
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
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", id);
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }

    @Test
    void paidCancellationRequiresRefund() throws Exception {
        submit(admit(id), "paid").andExpect(jsonPath("$.status").value("PAID"));
        gifts.cancel(7, id);
        withoutToken("paid", 700).andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox ORDER BY id", String.class))
                .containsExactly("SealedGiftScheduled", "SealedGiftCanceled");
    }

    @Test
    void unpaidCancellationIsSilent() throws Exception {
        gifts.cancel(7, id);
        withoutToken("late", 700).andExpect(status().isConflict());
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }

    @Test
    void unauthorizedOrExpiredCannotStartCharge() throws Exception {
        mvc.perform(post(path).with(jwt().jwt(j -> j.subject("8"))).header("Idempotency-Key", "bad")
                .contentType("application/json").content("{\"amount\":700}")).andExpect(status().isNotFound());
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", id);
        withoutToken("late", 700).andExpect(status().isConflict());
        assertThat(db.queryForObject("SELECT count(*) FROM payments", Integer.class)).isZero();
        assertThat(gifts.list(8, false, null, null, 10)).isEmpty();
    }

    @Test
    void sameSenderCannotReuseKeyForAnotherGift() throws Exception {
        submit(admit(id), "a").andExpect(status().isOk());
        long other = gifts.schedule(7, "other", new ScheduleGift(8, "other", "s", Instant.now().plusSeconds(300))).id();
        path = "/api/sealeds/" + other + "/payments";
        withoutToken("a", 700).andExpect(status().isConflict());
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
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
        withoutToken("b", 700).andExpect(status().isConflict());
        mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("FAILED"));
        mode = "APPROVE";
        submit(admit(id), "b").andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void outboxFailureRollsBackConfirmationButLookupRecoversReceipt() throws Exception {
        db.execute("ALTER TABLE outbox ADD CONSTRAINT block_schedule CHECK(event_type <> 'SealedGiftScheduled')");
        try {
            submit(admit(id), "a").andExpect(status().isInternalServerError());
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
        String token = admit(id);
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> request = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return submit(token, "retry").andReturn().getResponse().getStatus();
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
        withoutToken("retry", 700).andExpect(jsonPath("$.status").value("PAID"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).containsExactly("SealedGiftScheduled");
    }

    @Test
    void canceledDuringUnknownGoesDirectlyToRefund() throws Exception {
        mode = "TIMEOUT";
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
        gifts.cancel(7, id);
        payments.reconcile(10);
        withoutToken("a", 700).andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        assertThat(db.queryForList("SELECT event_type FROM outbox", String.class)).isEmpty();
    }

    private String queue(long gift) {
        return "/api/sealeds/" + gift + "/payment-queue";
    }

    private long another(String key) {
        return gifts.schedule(7, key, new ScheduleGift(8, "title", "secret", Instant.now().plusSeconds(300))).id();
    }

    private ResultActions join(long gift) throws Exception {
        return mvc.perform(post(queue(gift)).with(jwt().jwt(j -> j.subject("7"))));
    }

    private String admit(long gift) throws Exception {
        var body = join(gift).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ADMITTED"))
                .andReturn().getResponse().getContentAsString();
        return new tools.jackson.databind.ObjectMapper().readTree(body).path("token").asString();
    }

    private ResultActions submit(String token, String key) throws Exception {
        return mvc.perform(post(path).with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", key).header("Admission-Token", token)
                .contentType("application/json").content("{\"amount\":700}"));
    }

    @Test
    void rejectsForgedAdmission() throws Exception {
        submit(java.util.UUID.randomUUID().toString(), "a").andExpect(status().isForbidden());
        assertThat(db.queryForList("SELECT * FROM payments")).isEmpty();
    }

    @Test
    void rejectsMissingOtherGiftOtherUserAndConsumedToken() throws Exception {
        withoutToken("missing", 700).andExpect(status().isForbidden());
        assertThat(db.queryForList("SELECT * FROM payments")).isEmpty();

        mvc.perform(post(queue(id)).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        mvc.perform(get(queue(id)).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());

        long other = another("other-token");
        String otherToken = admit(other);
        submit(otherToken, "wrong-gift").andExpect(status().isForbidden());
        assertThat(db.queryForList("SELECT * FROM payments")).isEmpty();

        mode = "DECLINE";
        mvc.perform(post("/api/sealeds/" + other + "/payments").with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", "decline-1").header("Admission-Token", otherToken)
                .contentType("application/json").content("{\"amount\":700}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"));

        mode = "APPROVE";
        mvc.perform(post("/api/sealeds/" + other + "/payments").with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", "reuse-consumed").header("Admission-Token", otherToken)
                .contentType("application/json").content("{\"amount\":700}"))
                .andExpect(status().isForbidden());

        String freshOther = admit(other);
        mvc.perform(post("/api/sealeds/" + other + "/payments").with(jwt().jwt(j -> j.subject("7")))
                .header("Idempotency-Key", "retry-fresh").header("Admission-Token", freshOther)
                .contentType("application/json").content("{\"amount\":700}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void fifoCapAndLeave() throws Exception {
        var token = admit(id);
        assertThat(admit(id)).isEqualTo(token);
        long next = another("next");
        join(next).andExpect(jsonPath("$.rank").value(1));
        join(next).andExpect(jsonPath("$.rank").value(1));
        join(another("full")).andExpect(status().isTooManyRequests());
        mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isNoContent());
        submit(token, "left").andExpect(status().isForbidden());
        mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.status").value("ADMITTED"));
    }

    @Test
    void registrationFailureReturnsSlot() throws Exception {
        db.execute("ALTER TABLE payment_admissions ADD CONSTRAINT deny_admission CHECK(false) NOT VALID");
        try {
            join(id).andExpect(status().isServiceUnavailable());
        } finally {
            db.execute("ALTER TABLE payment_admissions DROP CONSTRAINT deny_admission");
        }
        admit(another("available"));
    }

    @Test
    void waitingPastDeadlineCannotCharge() throws Exception {
        admit(id);
        long next = another("next");
        join(next).andExpect(jsonPath("$.rank").value(1));
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", next);
        mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isNoContent());
        join(next).andExpect(status().isConflict());
        path = "/api/sealeds/" + next + "/payments";
        submit("expired", "late").andExpect(status().isConflict());
        assertThat(db.queryForList("SELECT * FROM payments")).isEmpty();
    }

    @Test
    void refundRetriesAfterLostResponse() throws Exception {
        mode = "TIMEOUT";
        submit(admit(id), "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
        db.update("UPDATE sealed_gifts SET created_at=now()-interval '1 hour', reveal_at=now() WHERE id=?", id);
        payments.reconcile(10);

        db.execute("ALTER TABLE payments ADD CONSTRAINT deny_refunded CHECK(status <> 'REFUNDED') NOT VALID");
        try {
            worker.run();
            assertThat(db.queryForObject("SELECT status FROM payments", String.class)).isEqualTo("REFUND_PENDING");
            assertThat(db.queryForObject("SELECT count(*) FROM mock_pg_refunds JOIN payments ON payment_id=id", Integer.class)).isOne();
        } finally {
            db.execute("ALTER TABLE payments DROP CONSTRAINT deny_refunded");
        }
        worker.run();
        assertThat(db.queryForObject("SELECT status FROM payments", String.class)).isEqualTo("REFUNDED");
        assertThat(db.queryForObject("SELECT count(*) FROM mock_pg_refunds JOIN payments ON payment_id=id", Integer.class)).isOne();
    }

    @Test
    void dbExpiryDoesNotStrandSlot() throws Exception {
        String old = admit(id);
        db.update("UPDATE payment_admissions SET expires_at=clock_timestamp()-interval '1 second'");
        submit(old, "expired").andExpect(status().isForbidden());
        String fresh = admit(id);
        assertThat(fresh).isNotEqualTo(old);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                org.springframework.test.util.ReflectionTestUtils.getField(payments, "queue"), "complete", id, old);
        assertThat(admit(id)).isEqualTo(fresh);
    }

    @Test
    void expiredWaiterAndConcurrentPromotion() throws Exception {
        admit(id);
        long stale = another("stale");
        join(stale).andExpect(jsonPath("$.rank").value(1));
        redis.opsForZSet().add("m33-test:expiry", Long.toString(stale), 0);
        long next = another("next");
        join(next).andExpect(jsonPath("$.rank").value(1));
        redis.opsForZSet().add("m33-test:expiry", Long.toString(id), 0);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CyclicBarrier(2);
            Callable<Integer> poll = () -> {
                gate.await(5, TimeUnit.SECONDS);
                return join(next).andReturn().getResponse().getStatus();
            };
            var a = pool.submit(poll);
            var b = pool.submit(poll);
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactly(200, 200);
            assertThat(redis.opsForZSet().size("m33-test:active")).isOne();
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM payment_admissions WHERE NOT consumed AND expires_at>clock_timestamp()
                    """, Integer.class)).isOne();
        } finally {
            pool.shutdownNow();
        }
    }

    private void pauseRedis() throws Exception {
        assertThat(containers.redisContainer().execInContainer("redis-cli", "CLIENT", "PAUSE", "2500", "ALL")
                .getStdout()).contains("OK");
    }

    private void awaitRedis() {
        org.awaitility.Awaitility.await().ignoreExceptions().until(() -> redis.hasKey("m33-test:sequence"));
    }

    @Test
    void redisUnavailableOnlyBlocksEntry() throws Exception {
        String token = admit(id);
        long other = another("other");
        mode = "TIMEOUT";
        pauseRedis();
        try {
            join(other).andExpect(status().isServiceUnavailable());
            submit(token, "a").andExpect(jsonPath("$.status").value("UNKNOWN"));
            mvc.perform(get(path + "/a").with(jwt().jwt(j -> j.subject("7"))))
                    .andExpect(jsonPath("$.status").value("PAID"));
            withoutToken("a", 700).andExpect(jsonPath("$.status").value("PAID"));
        } finally {
            awaitRedis();
        }
    }

    // Hold the insert after Redis promotion, before its row is visible to another transaction.
    private void duringRegistration(boolean fail, Callable<Void> action) throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try (var lock = source.getConnection(); var statement = lock.createStatement()) {
            db.execute("""
                    CREATE FUNCTION hold_admission() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                      PERFORM pg_advisory_xact_lock(33145);
                      RETURN NEW;
                    END $$;
                    CREATE TRIGGER hold_admission BEFORE INSERT ON payment_admissions
                    FOR EACH ROW EXECUTE FUNCTION hold_admission()
                    """);
            if (fail) db.execute("ALTER TABLE payment_admissions ADD CONSTRAINT deny_register CHECK(false) NOT VALID");
            lock.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(33145)");
            var request = pool.submit(() -> join(id).andReturn().getResponse().getStatus());
            try {
                org.awaitility.Awaitility.await().until(() -> db.queryForObject(
                        "SELECT EXISTS(SELECT FROM pg_locks WHERE locktype='advisory' AND objid=33145 AND NOT granted)",
                        Boolean.class));
                action.call();
            } finally {
                lock.rollback();
            }
            assertThat(request.get(10, TimeUnit.SECONDS)).isEqualTo(fail ? 503 : 409);
        } finally {
            pool.shutdownNow();
            db.execute("DROP TRIGGER IF EXISTS hold_admission ON payment_admissions");
            db.execute("DROP FUNCTION IF EXISTS hold_admission()");
            db.execute("ALTER TABLE payment_admissions DROP CONSTRAINT IF EXISTS deny_register");
        }
    }

    @Test
    void leaveWhileRegisteringRevokesLateInsert() throws Exception {
        duringRegistration(false, () -> {
            mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isNoContent());
            return null;
        });
        assertThat(db.queryForList("SELECT * FROM payment_admissions WHERE NOT consumed")).isEmpty();
    }

    @Test
    void lostCompensationEventuallyReleases() throws Exception {
        try {
            duringRegistration(true, () -> { pauseRedis(); return null; });
        } finally {
            awaitRedis();
        }
        assertThat(db.queryForList("SELECT * FROM payment_admissions")).isEmpty();
        redis.opsForZSet().add("m33-test:expiry", Long.toString(id), 0);
        admit(another("after"));
    }

    @Test
    void failedRefundDoesNotBlockNextAndConcurrentRetryIsIdempotent() throws Exception {
        long first = id;
        submit(admit(id), "first").andExpect(jsonPath("$.status").value("PAID"));
        gifts.cancel(7, id);
        String failed = db.queryForObject("SELECT id::text FROM payments WHERE gift_id=?", String.class, first);
        id = another("second");
        path = "/api/sealeds/" + id + "/payments";
        submit(admit(id), "second").andExpect(jsonPath("$.status").value("PAID"));
        gifts.cancel(7, id);
        db.execute("ALTER TABLE mock_pg_refunds ADD CONSTRAINT pg_failure CHECK(payment_id <> '" + failed + "')");
        try {
            worker.run();
            assertThat(db.queryForList("SELECT status FROM payments ORDER BY gift_id", String.class))
                    .containsExactly("REFUND_PENDING", "REFUNDED");
        } finally {
            db.execute("ALTER TABLE mock_pg_refunds DROP CONSTRAINT pg_failure");
        }
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(worker::run);
            var b = pool.submit(worker::run);
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(db.queryForObject("SELECT count(*) FROM payments WHERE status='REFUNDED'", Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM mock_pg_refunds JOIN payments ON payment_id=id", Integer.class)).isEqualTo(2);
    }

    @Test
    void concurrentRegisterForSameAdmissionSucceedsWithoutLeakingSlot() throws Exception {
        admit(id);
        long next = another("next");
        join(next).andExpect(jsonPath("$.rank").value(1));

        var pool = Executors.newFixedThreadPool(2);
        try (var lock = source.getConnection(); var statement = lock.createStatement()) {
            db.execute("""
                    CREATE FUNCTION hold_concurrent_register() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                      PERFORM pg_advisory_xact_lock_shared(33146);
                      RETURN NEW;
                    END $$;
                    CREATE TRIGGER hold_concurrent_register BEFORE INSERT ON payment_admissions
                    FOR EACH ROW EXECUTE FUNCTION hold_concurrent_register()
                    """);
            lock.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(33146)");

            var promoter = pool.submit(() -> mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7"))))
                    .andReturn().getResponse().getStatus());
            org.awaitility.Awaitility.await().until(() -> db.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND objid=33146 AND NOT granted",
                    Integer.class) == 1);

            var poller = pool.submit(() -> mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("7"))))
                    .andReturn().getResponse());
            org.awaitility.Awaitility.await().until(() -> db.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND objid=33146 AND NOT granted",
                    Integer.class) == 2);

            lock.rollback();

            int promoterStatus = promoter.get(10, TimeUnit.SECONDS);
            var pollerResponse = poller.get(10, TimeUnit.SECONDS);
            assertThat(promoterStatus).isEqualTo(204);
            assertThat(pollerResponse.getStatus()).isEqualTo(200);
            var json = new tools.jackson.databind.ObjectMapper().readTree(pollerResponse.getContentAsString());
            assertThat(json.path("status").asString()).isEqualTo("ADMITTED");
            String token = json.path("token").asString();
            assertThat(token).isNotBlank();
            assertThat(redis.opsForZSet().size("m33-test:active")).isOne();
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM payment_admissions WHERE gift_id=? AND NOT consumed AND expires_at>clock_timestamp()
                    """, Integer.class, next)).isOne();

            path = "/api/sealeds/" + next + "/payments";
            submit(token, "pay-next").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
            assertThat(redis.opsForZSet().size("m33-test:active")).isZero();
            assertThat(redis.opsForZSet().size("m33-test:waiting")).isZero();
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM payment_admissions WHERE NOT consumed AND expires_at>clock_timestamp()
                    """, Integer.class)).isZero();
        } finally {
            pool.shutdownNow();
            db.execute("DROP TRIGGER IF EXISTS hold_concurrent_register ON payment_admissions");
            db.execute("DROP FUNCTION IF EXISTS hold_concurrent_register()");
        }
    }

    @Test
    void concurrentReregisterAndLateRegisterPreserveActiveSlot() throws Exception {
        long next = another("retry-gift");
        mode = "DECLINE";
        String firstToken = admit(next);
        path = "/api/sealeds/" + next + "/payments";
        submit(firstToken, "decline-first").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"));
        mode = "APPROVE";

        admit(id);
        join(next).andExpect(jsonPath("$.rank").value(1));

        var pool = Executors.newFixedThreadPool(2);
        try (var lock = source.getConnection(); var statement = lock.createStatement()) {
            db.execute("""
                    CREATE FUNCTION hold_concurrent_reregister() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                      PERFORM pg_advisory_xact_lock_shared(33147);
                      RETURN NEW;
                    END $$;
                    CREATE TRIGGER hold_concurrent_reregister BEFORE INSERT ON payment_admissions
                    FOR EACH ROW EXECUTE FUNCTION hold_concurrent_reregister()
                    """);
            lock.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(33147)");

            var promoter = pool.submit(() -> mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7"))))
                    .andReturn().getResponse().getStatus());
            org.awaitility.Awaitility.await().until(() -> db.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND objid=33147 AND NOT granted",
                    Integer.class) == 1);

            var poller = pool.submit(() -> mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("7"))))
                    .andReturn().getResponse());
            org.awaitility.Awaitility.await().until(() -> db.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND objid=33147 AND NOT granted",
                    Integer.class) == 2);

            lock.rollback();

            assertThat(promoter.get(10, TimeUnit.SECONDS)).isEqualTo(204);
            var pollerResponse = poller.get(10, TimeUnit.SECONDS);
            assertThat(pollerResponse.getStatus()).isEqualTo(200);
            String retryToken = new tools.jackson.databind.ObjectMapper()
                    .readTree(pollerResponse.getContentAsString()).path("token").asString();
            assertThat(retryToken).isNotBlank().isNotEqualTo(firstToken);
            assertThat(redis.opsForZSet().size("m33-test:active")).isOne();

            // Simulate a late register() arriving after the admission was already consumed by an in-flight payment.
            db.update("UPDATE payment_admissions SET consumed=true WHERE gift_id=? AND token=?",
                    next, java.util.UUID.fromString(retryToken));
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    org.springframework.test.util.ReflectionTestUtils.getField(payments, "queue"),
                    "register", Long.toString(next), retryToken);
            assertThat(redis.opsForZSet().size("m33-test:active")).isOne();

            db.update("UPDATE payment_admissions SET consumed=false WHERE gift_id=? AND token=?",
                    next, java.util.UUID.fromString(retryToken));
            submit(retryToken, "pay-retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
            assertThat(redis.opsForZSet().size("m33-test:active")).isZero();
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM payment_admissions WHERE NOT consumed AND expires_at>clock_timestamp()
                    """, Integer.class)).isZero();
        } finally {
            pool.shutdownNow();
            db.execute("DROP TRIGGER IF EXISTS hold_concurrent_reregister ON payment_admissions");
            db.execute("DROP FUNCTION IF EXISTS hold_concurrent_reregister()");
        }
    }

    @Test
    void waitingPollAvoidsDatabaseReadWhileEnforcingOwnership() throws Exception {
        admit(id);
        long next = another("waiting-a2");
        join(next).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.rank").value(1));

        var pool = Executors.newSingleThreadExecutor();
        try (var lock = source.getConnection(); var statement = lock.createStatement()) {
            lock.setAutoCommit(false);
            statement.execute("LOCK TABLE sealed_gifts IN ACCESS EXCLUSIVE MODE");
            var poll = pool.submit(() -> mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("7"))))
                    .andReturn().getResponse());
            try {
                var response = poll.get(1500, TimeUnit.MILLISECONDS);
                assertThat(response.getStatus()).isEqualTo(200);
                var json = new tools.jackson.databind.ObjectMapper().readTree(response.getContentAsString());
                assertThat(json.path("status").asString()).isEqualTo("WAITING");
                assertThat(json.path("rank").asLong()).isEqualTo(1L);
            } finally {
                lock.rollback();
            }
        } finally {
            pool.shutdownNow();
        }

        // Ownership and not-in-queue errors must remain identical to DB-backed checks.
        mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        long unjoined = another("unjoined-a2");
        mvc.perform(get(queue(unjoined)).with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isConflict());

        // Once the active slot is released, polling promotes and admits normally.
        mvc.perform(delete(queue(id)).with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isNoContent());
        mvc.perform(get(queue(next)).with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ADMITTED"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }
}
