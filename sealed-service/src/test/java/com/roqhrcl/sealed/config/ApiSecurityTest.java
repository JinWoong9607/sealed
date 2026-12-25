package com.roqhrcl.sealed.config;

import com.roqhrcl.common.security.ApiSecurity;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(ApiSecurityTest.TestConfig.class)
class ApiSecurityTest {
    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({ApiSecurity.class, Probe.class})
    static class TestConfig {}

    @org.springframework.boot.test.context.TestComponent
    @RestController
    static class Probe {
        @GetMapping("/probe")
        String probe() { return "ok"; }
    }

    static HttpServer server;
    static RSAKey key;
    static volatile boolean unavailable;
    static volatile boolean dropConnection;
    MockMvc mvc;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (dropConnection && exchange.getRequestURI().getPath().equals("/")) {
                exchange.close();
                return;
            }
            byte[] bytes = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(unavailable ? 503 : 200, unavailable ? -1 : bytes.length);
            if (!unavailable) exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        registry.add("auth.jwks-uri", () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @AfterAll
    static void stop() { server.stop(0); }

    private String sign(String issuer, String subject, int seconds) throws Exception {
        return sign(issuer, subject, seconds, "test");
    }

    private String sign(String issuer, String subject, int seconds, String kid) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject)
                .expirationTime(Date.from(Instant.now().plusSeconds(seconds))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }


    private ResultActions request(String token) throws Exception {
        return mvc.perform(get("/probe").header("Authorization", "Bearer " + token));
    }

    @Test
    void rejectsInvalidClaimsAndSignature() throws Exception {
        request(sign("sealed-auth", "7", -120)).andExpect(status().isUnauthorized());
        request(sign("other", "7", 300)).andExpect(status().isUnauthorized());
        request(sign("sealed-auth", "0", 300)).andExpect(status().isUnauthorized());
        String token = sign("sealed-auth", "7", 300);
        request(token.substring(0, token.lastIndexOf('.') + 1) + "AA").andExpect(status().isUnauthorized());
    }

    @Test
    void distinguishesUnavailableJwksFromUnknownKeyAndUsesCache() throws Exception {
        String known = sign("sealed-auth", "7", 300);
        String unknown = sign("sealed-auth", "7", 300, "missing");
        request(unknown).andExpect(status().isUnauthorized());
        request(known).andExpect(status().isOk());
        unavailable = true;
        try {
            request(known).andExpect(status().isOk());
            request(unknown).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("JWKS_UNAVAILABLE"));
            request(known).andExpect(status().isOk());
            unavailable = false;
            dropConnection = true;
            request(unknown).andExpect(status().isServiceUnavailable());
        } finally {
            dropConnection = false;
            unavailable = false;
        }
        request(unknown).andExpect(status().isUnauthorized());
    }
}
