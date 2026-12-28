package com.roqhrcl.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthObservabilityTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void exposesActuatorHealthAndPrometheus() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        String metrics = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(metrics).contains("jvm_memory_used_bytes");
    }

    @Test
    void echoesProvidedOrGeneratedRequestId() throws Exception {
        mockMvc.perform(get("/.well-known/jwks.json").header("X-Request-Id", "auth-trace-42"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "auth-trace-42"));

        String generated = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("X-Request-Id");
        assertThat(generated).matches("[a-zA-Z0-9._-]{8,64}");
    }
}
