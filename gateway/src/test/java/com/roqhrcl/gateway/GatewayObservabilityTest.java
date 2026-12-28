package com.roqhrcl.gateway;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayObservabilityTest {
    static HttpServer upstream;
    static RSAKey key;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("obs-test").generate();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = path.equals("/.well-known/jwks.json")
                    ? new JWKSet(key.toPublicJWK()).toString()
                    : String.valueOf(exchange.getRequestHeaders().getFirst("X-Request-Id"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        upstream.start();
        String url = "http://127.0.0.1:" + upstream.getAddress().getPort();
        registry.add("auth.jwks-uri", () -> url + "/.well-known/jwks.json");
        registry.add("SEALED_URI", () -> url);
        registry.add("NOTIFICATION_URI", () -> url);
        registry.add("AUTH_URI", () -> url);
    }

    @AfterAll
    static void stop() {
        upstream.stop(0);
    }

    private String token() throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer("sealed-auth").subject("7")
                .expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("obs-test").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @Test
    void exposesHealthAndPrometheusWithoutBearerWhileProtectingApi() throws Exception {
        var client = HttpClient.newHttpClient();
        var health = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).isEqualTo(200);

        var prom = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(prom.statusCode()).isEqualTo(200);
        assertThat(prom.body()).contains("jvm_memory_used_bytes");

        var api = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(api.statusCode()).isEqualTo(401);
    }

    @Test
    void generatesOrPropagatesSafeRequestIdHeader() throws Exception {
        var client = HttpClient.newHttpClient();
        String bearer = "Bearer " + token();

        var provided = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .header("Authorization", bearer)
                        .header("X-Request-Id", "trace-demo-123")
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(provided.statusCode()).isEqualTo(200);
        assertThat(provided.body()).isEqualTo("trace-demo-123");
        assertThat(provided.headers().firstValue("X-Request-Id")).contains("trace-demo-123");

        var generated = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .header("Authorization", bearer)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(generated.statusCode()).isEqualTo(200);
        String id = generated.headers().firstValue("X-Request-Id").orElse("");
        assertThat(id).matches("[a-zA-Z0-9._-]{8,64}");
        assertThat(generated.body()).isEqualTo(id);

        var sanitized = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .header("Authorization", bearer)
                        .header("X-Request-Id", "bad id with spaces!")
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(sanitized.statusCode()).isEqualTo(200);
        String safeId = sanitized.headers().firstValue("X-Request-Id").orElse("");
        assertThat(safeId).matches("[a-zA-Z0-9._-]{8,64}").isNotEqualTo("bad id with spaces!");
        assertThat(sanitized.body()).isEqualTo(safeId);
    }
}
