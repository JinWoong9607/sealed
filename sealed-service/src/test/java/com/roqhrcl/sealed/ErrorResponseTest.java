package com.roqhrcl.sealed;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ErrorResponseTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void businessException_returnsProblemDetailWithCode() throws Exception {
        mockMvc.perform(get("/test/sealeds/42").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SEALED_NOT_FOUND"))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void typeMismatch_returns400() throws Exception {
        mockMvc.perform(get("/test/sealeds/abc").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void unexpectedException_hidesInternalMessage() throws Exception {
        mockMvc.perform(get("/test/boom").with(jwt().jwt(j -> j.subject("7"))))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(not(containsString("secret-db-password"))));
    }
}
