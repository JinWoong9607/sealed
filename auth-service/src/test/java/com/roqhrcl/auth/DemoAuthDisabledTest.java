package com.roqhrcl.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DemoAuthDisabledTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void demoAuthEndpointsAreDisabledOutsideDemoProfile() throws Exception {
        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/auth/demo-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"account\":\"sender\"}"))
                .andExpect(status().isNotFound());
    }
}
