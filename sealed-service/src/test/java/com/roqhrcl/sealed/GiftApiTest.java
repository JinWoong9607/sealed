package com.roqhrcl.sealed;

import com.roqhrcl.common.error.BusinessException;
import com.roqhrcl.sealed.gift.*;
import java.time.Instant;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "outbox.relay.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class GiftApiTest {
    static final String API = "/api/sealeds";
    @Autowired MockMvc mvc;
    @Autowired GiftService service;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;

    private final ScheduleGift request = new ScheduleGift(8, "title", "hidden", Instant.now().plusSeconds(3600));

    @BeforeEach
    void reset() {
        db.update("DELETE FROM sealed_gifts");
        db.update("DELETE FROM outbox");
    }

    @Test
    void directRequestsRequireBearerAndCannotSpoofIdentity() throws Exception {
        mvc.perform(get(API + "/sent").header("X-User-Id", "7")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get(API + "/sent").header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(post(API).with(jwt().jwt(j -> j.subject("7"))).header("X-User-Id", "9")
                        .header("Idempotency-Key", "new").contentType("application/json")
                        .content("""
                                {"recipientId":7,"title":"test","content":"hidden","revealAt":"2099-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.senderId").value(7))
                .andExpect(jsonPath("$.content").value("hidden"));
    }

    @Test
    void rejectsFractionalRecipientAndMissingKey() throws Exception {
        String payload = """
                {"recipientId":7.5,"title":"test","content":"hidden","revealAt":"2099-01-01T00:00:00Z"}
                """;
        mvc.perform(post(API).with(jwt().jwt(j -> j.subject("7"))).header("Idempotency-Key", "fraction")
                        .contentType("application/json").content(payload))
                .andExpect(status().isBadRequest());
        mvc.perform(post(API).with(jwt().jwt(j -> j.subject("7")))
                        .contentType("application/json").content(payload.replace("7.5", "7")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void repeatedCancellationIsSafeAndDoesNotRestoreAccess() throws Exception {
        long id = service.schedule(7, "once", request).id();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(API + "/" + id + "/cancel").with(jwt().jwt(j -> j.subject("7"))))
                    .andExpect(status().isNoContent());
        }
        db.update("UPDATE sealed_gifts SET created_at = now() - interval '2 days', " +
                "canceled_at = now() - interval '1 day', reveal_at = now()");
        mvc.perform(get(API + "/" + id).with(jwt().jwt(j -> j.subject("8"))))
                .andExpect(jsonPath("$.status").value("CANCELED"))
                .andExpect(jsonPath("$.content").doesNotHaveJsonPath());
        assertThat(service.schedule(7, "once", request).id()).isEqualTo(id);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox", Integer.class)).isEqualTo(2);
    }

    @Test
    void visibilityAndOwnership() throws Exception {
        long id = service.schedule(7, "gift", request).id();
        String path = API + "/" + id;
        mvc.perform(get(path).with(jwt().jwt(j -> j.subject("7")))).andExpect(jsonPath("$.content").value("hidden"));
        mvc.perform(get(path).with(jwt().jwt(j -> j.subject("8")))).andExpect(jsonPath("$.title").value("title"))
                .andExpect(jsonPath("$.status").value("SCHEDULED")).andExpect(jsonPath("$.content").doesNotHaveJsonPath());
        mvc.perform(get(path).with(jwt().jwt(j -> j.subject("9")))).andExpect(status().isNotFound());
        mvc.perform(post(path + "/cancel").with(jwt().jwt(j -> j.subject("8")))).andExpect(status().isNotFound());
        db.update("UPDATE sealed_gifts SET created_at = now() - interval '1 day', reveal_at = now()");
        mvc.perform(get(path).with(jwt().jwt(j -> j.subject("8")))).andExpect(jsonPath("$.content").value("hidden"))
                .andExpect(jsonPath("$.status").value("REVEALED"));
        mvc.perform(post(path + "/cancel").with(jwt().jwt(j -> j.subject("7")))).andExpect(status().isConflict());
        mvc.perform(get(API + "/received").with(jwt().jwt(j -> j.subject("8"))))
                .andExpect(jsonPath("$[0].content").doesNotHaveJsonPath());
    }

    @Test
    void cursorHandlesIdenticalTimestamps() throws Exception {
        long first = service.schedule(7, "one", request).id();
        long last = service.schedule(7, "two", request).id();
        db.update("UPDATE sealed_gifts SET created_at = now()");
        var page = service.list(7, true, null, null, 1);
        assertThat(page.get(0).id()).isEqualTo(last);
        mvc.perform(get(API + "/sent").with(jwt().jwt(j -> j.subject("7")))
                        .param("before", page.get(0).createdAt().toString()).param("beforeId", "" + last))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(first))
                .andExpect(jsonPath("$[0].content").doesNotHaveJsonPath());
    }

    @Test
    void invalidRequestsAndConflictingReplay() {
        assertThatThrownBy(() -> service.schedule(7, "a", new ScheduleGift(0, "a", "b", request.revealAt())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.schedule(7, "a", new ScheduleGift(8, "a", "b", Instant.now().minusSeconds(10))))
                .isInstanceOf(BusinessException.class);
        service.schedule(7, "a", request);
        assertThatThrownBy(() -> service.schedule(7, "a", new ScheduleGift(8, "a", "b", request.revealAt())))
                .isInstanceOf(BusinessException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox", Integer.class)).isOne();
    }

    @Test
    void concurrentRetriesEmitExactlyOneOfEach() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            var start = new CyclicBarrier(2);
            Callable<Long> reserve = () -> {
                start.await();
                return service.schedule(7, "same", request).id();
            };
            var a = pool.submit(reserve);
            var b = pool.submit(reserve);
            long id = a.get(10, TimeUnit.SECONDS);
            assertThat(b.get(10, TimeUnit.SECONDS)).isEqualTo(id);
            Callable<Void> cancel = () -> {
                start.await();
                service.cancel(7, id);
                return null;
            };
            var c = pool.submit(cancel);
            var d = pool.submit(cancel);
            c.get(10, TimeUnit.SECONDS);
            d.get(10, TimeUnit.SECONDS);
            assertThat(service.detail(8, id).content()).isNull();
            assertThat(db.queryForList("SELECT event_type FROM outbox ORDER BY id", String.class))
                    .containsExactly("SealedGiftScheduled", "SealedGiftCanceled");
            assertThat(db.queryForList("SELECT payload::text FROM outbox", String.class))
                    .allMatch(payload -> !payload.contains("hidden"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deadlineIsCheckedAfterLockWait() {
        long id = service.schedule(7, "locked", request).id();
        db.update("UPDATE sealed_gifts SET reveal_at = clock_timestamp() + interval '2 seconds'");
        var attempt = tx.execute(status -> {
            db.queryForObject("SELECT id FROM sealed_gifts FOR UPDATE", Long.class);
            var waiter = CompletableFuture.runAsync(() -> service.cancel(7, id));
            db.execute("SELECT pg_sleep(2.1)");
            return waiter;
        });
        assertThatThrownBy(attempt::join).hasCauseInstanceOf(BusinessException.class);
        assertThat(db.queryForObject("SELECT canceled_at IS NULL FROM sealed_gifts", Boolean.class)).isTrue();
    }

    @Test
    void rollbackIncludesGiftAndOutbox() {
        tx.executeWithoutResult(status -> {
            service.schedule(7, "rollback", request);
            status.setRollbackOnly();
        });
        assertThat(db.queryForObject("SELECT count(*) FROM outbox", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM sealed_gifts", Integer.class)).isZero();
    }
}
