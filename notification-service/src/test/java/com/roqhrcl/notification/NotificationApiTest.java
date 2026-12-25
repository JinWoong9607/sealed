package com.roqhrcl.notification;

import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NotificationApiTest {
    private static final String API = "/api/notifications";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    long insert(long user, long gift) {
        return db.queryForObject("""
                INSERT INTO notifications(recipient_id,gift_id,notification_type,source_event_id)
                VALUES (?,?,'SealedGiftRevealed',?) RETURNING id
                """, Long.class, user, gift, UUID.randomUUID());
    }

    @BeforeEach
    void reset() {
        db.update("DELETE FROM notifications");
    }

    @Test
    void listsOnlyMyMetadataAndPagesById() throws Exception {
        insert(8, 100);
        long old = insert(7, 101);
        long recent = insert(7, 102);
        mvc.perform(get(API).with(jwt().jwt(j -> j.subject("7"))).param("limit","1").header("X-User-Id","8"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(recent)).andExpect(jsonPath("$[0].giftId").value(102))
                .andExpect(jsonPath("$[0].notificationType").value("SealedGiftRevealed"))
                .andExpect(jsonPath("$[0].content").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].title").doesNotHaveJsonPath());
        mvc.perform(get(API).with(jwt().jwt(j -> j.subject("7"))).param("beforeId", "" + recent))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(old));
        mvc.perform(get(API).with(jwt().jwt(j -> j.subject("7"))).param("limit", "0"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readIsIdempotentAndOwnerOnly() throws Exception {
        long mine = insert(7, 103);
        long other = insert(8, 104);
        mvc.perform(get(API + "/unread-count").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1));
        mvc.perform(patch(API + "/" + other + "/read").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isNotFound());
        mvc.perform(patch(API + "/" + mine + "/read").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isNoContent());
        var readAt = db.queryForObject("SELECT read_at FROM notifications WHERE id=?", java.sql.Timestamp.class, mine);
        mvc.perform(patch(API + "/" + mine + "/read").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isNoContent());
        assertThat(db.queryForObject("SELECT read_at FROM notifications WHERE id=?", java.sql.Timestamp.class, mine))
                .isNotNull().isEqualTo(readAt);
        mvc.perform(get(API + "/unread-count").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void directRequestsRequireJwt() throws Exception {
        mvc.perform(get(API).header("X-User-Id", "7")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get(API).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
    }
}
