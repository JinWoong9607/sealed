package com.roqhrcl.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.roqhrcl.auth.token.TokenIssuer;
import com.roqhrcl.common.security.AccessTokens;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("demo")
@Import(TestcontainersConfiguration.class)
class DemoAuthTest {

    @Autowired
    MockMvc mockMvc;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void listsPredefinedDemoAccounts() throws Exception {
        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].account").value("sender"))
                .andExpect(jsonPath("$[0].userId").value(1))
                .andExpect(jsonPath("$[0].role").value("SENDER"))
                .andExpect(jsonPath("$[1].account").value("recipient"))
                .andExpect(jsonPath("$[1].userId").value(2))
                .andExpect(jsonPath("$[1].role").value("RECIPIENT"));
    }

    @Test
    void issuesJwksVerifiableTokenForPredefinedAccounts() throws Exception {
        String jwks = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        RSAKey publishedKey = JWKSet.parse(jwks).getKeys().get(0).toRSAKey();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publishedKey.toRSAPublicKey()).build();
        decoder.setJwtValidator(AccessTokens.validator());

        for (var expected : List.of(new String[]{"sender", "1", "SENDER"}, new String[]{"recipient", "2", "RECIPIENT"})) {
            String body = mockMvc.perform(post("/api/auth/demo-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"account\":\"" + expected[0] + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(900))
                    .andExpect(jsonPath("$.account.account").value(expected[0]))
                    .andExpect(jsonPath("$.account.userId").value(Long.parseLong(expected[1])))
                    .andExpect(jsonPath("$.account.role").value(expected[2]))
                    .andReturn().getResponse().getContentAsString();

            String token = mapper.readTree(body).path("accessToken").asString();
            Jwt jwt = decoder.decode(token);
            assertThat(jwt.getSubject()).isEqualTo(expected[1]);
            assertThat(jwt.getClaimAsString("iss")).isEqualTo(TokenIssuer.ISSUER);
            assertThat(jwt.getHeaders().get("kid")).isEqualTo(publishedKey.getKeyID());
            assertThat(jwt.getId()).isNotBlank();
        }
    }

    @Test
    void rejectsArbitraryUserIdAndUnknownAccounts() throws Exception {
        for (String payload : List.of(
                "{\"userId\":999}",
                "{\"account\":\"admin\"}",
                "{\"account\":\"sender\",\"userId\":999}",
                "{\"account\":\"\"}",
                "{}")) {
            mockMvc.perform(post("/api/auth/demo-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_DEMO_ACCOUNT"));
        }
    }
}
