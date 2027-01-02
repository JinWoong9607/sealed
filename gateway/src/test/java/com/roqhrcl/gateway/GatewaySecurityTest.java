package com.roqhrcl.gateway;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.netty.DisposableServer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityTest {
    static HttpServer upstream;
    static DisposableServer wsUpstream;
    static RSAKey key;
    static volatile boolean unavailable;
    static volatile boolean dropConnection;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test").generate();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            if (dropConnection && exchange.getRequestURI().getPath().equals("/.well-known/jwks.json")) {
                exchange.close();
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (unavailable && path.equals("/.well-known/jwks.json")) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            String body = path.equals("/.well-known/jwks.json")
                    ? new JWKSet(key.toPublicJWK()).toString()
                    : path + " " + exchange.getRequestHeaders().getFirst("Authorization");
            if (path.startsWith("/api/sealeds/7/")) {
                body += " " + exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Admission-Token")
                        + " " + exchange.getRequestHeaders().getFirst("Idempotency-Key");
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        upstream.start();
        wsUpstream = reactor.netty.http.server.HttpServer.create()
                .host("127.0.0.1").port(0)
                .route(routes -> routes.ws("/ws/chat", (in, out) -> out.sendString(in.receive().asString())))
                .bindNow();
        String url = "http://127.0.0.1:" + upstream.getAddress().getPort();
        registry.add("auth.jwks-uri", () -> url + "/.well-known/jwks.json");
        registry.add("AUTH_URI", () -> url);
        registry.add("SEALED_URI", () -> url);
        registry.add("SEALED_WS_URI", () -> "ws://127.0.0.1:" + wsUpstream.port());
        registry.add("NOTIFICATION_URI", () -> url);
    }

    @AfterAll
    static void stop() {
        upstream.stop(0);
        if (wsUpstream != null) wsUpstream.disposeNow();
    }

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

    private HttpResponse<String> request(String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void routesVerifiedBearerUnchanged() throws Exception {
        String token = sign("sealed-auth", "7", 300);
        var response = request(token);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("/api/sealeds Bearer " + token);
    }

    @Test
    void routesQueueAndPaymentWithAdmissionHeaders() throws Exception {
        String bearer = "Bearer " + sign("sealed-auth", "7", 300);
        var client = HttpClient.newHttpClient();
        for (String route : java.util.List.of("POST payment-queue", "GET payment-queue", "DELETE payment-queue",
                "POST payments", "GET payments/retry")) {
            String[] parts = route.split(" ");
            String path = "/api/sealeds/7/" + parts[1];
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(parts[0], HttpRequest.BodyPublishers.noBody())
                    .header("Authorization", bearer).header("Admission-Token", "ticket")
                    .header("Idempotency-Key", "retry").build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(path + " " + bearer + " " + parts[0] + " ticket retry");
        }
    }

    @Test
    void rejectsMissingExpiredTamperedAndInvalidClaims() throws Exception {
        assertThat(request(null).statusCode()).isEqualTo(401);
        assertThat(request(sign("sealed-auth", "7", -120)).statusCode()).isEqualTo(401);
        assertThat(request(sign("other", "7", 300)).statusCode()).isEqualTo(401);
        assertThat(request(sign("sealed-auth", "0", 300)).statusCode()).isEqualTo(401);
        String token = sign("sealed-auth", "7", 300);
        assertThat(request(token.substring(0, token.lastIndexOf('.') + 1) + "AA").statusCode()).isEqualTo(401);
    }

    @Test
    void distinguishesUnavailableJwksFromUnknownKeyAndUsesCache() throws Exception {
        String known = sign("sealed-auth", "7", 300);
        String unknown = sign("sealed-auth", "7", 300, "missing");
        assertThat(request(unknown).statusCode()).isEqualTo(401);
        assertThat(request(known).statusCode()).isEqualTo(200);
        unavailable = true;
        try {
            assertThat(request(known).statusCode()).isEqualTo(200);
            var response = request(unknown);
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).contains("JWKS_UNAVAILABLE");
            assertThat(request(known).statusCode()).isEqualTo(200);
            unavailable = false;
            dropConnection = true;
            assertThat(request(unknown).statusCode()).isEqualTo(503);
        } finally {
            dropConnection = false;
            unavailable = false;
        }
        assertThat(request(unknown).statusCode()).isEqualTo(401);
    }

    @Test
    void routesNotificationListCountAndReadWithBearer() throws Exception {
        String token = sign("sealed-auth", "7", 300);
        for (String suffix : java.util.List.of("", "/unread-count", "/3/read")) {
            String path = "/api/notifications" + suffix;
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Authorization", "Bearer " + token);
            if (suffix.endsWith("/read")) builder.method("PATCH", HttpRequest.BodyPublishers.noBody());
            var response = HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(path + " Bearer " + token);
        }
    }

    @Test
    void permitsDemoAuthEndpointsWithoutBearerAndRoutesToAuth() throws Exception {
        var client = HttpClient.newHttpClient();

        var accounts = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/demo-accounts")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(accounts.statusCode()).isEqualTo(200);
        assertThat(accounts.body()).isEqualTo("/api/auth/demo-accounts null");

        var login = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/demo-login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"account\":\"sender\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).isEqualTo("/api/auth/demo-login null");
    }

    @Test
    void blocksOtherAuthMethodsAndPathsWithoutBearer() throws Exception {
        var client = HttpClient.newHttpClient();

        assertThat(client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/demo-login")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        assertThat(client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/demo-accounts"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        assertThat(client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/other"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
    }

    @Test
    void routesChatRestAndRoomEndpointsWithBearer() throws Exception {
        String token = sign("sealed-auth", "7", 300);
        var client = HttpClient.newHttpClient();
        for (String route : java.util.List.of(
                "POST /api/gifts/7/chat/room",
                "POST /api/chat/rooms/10/messages",
                "GET /api/chat/rooms/10/messages",
                "PUT /api/chat/rooms/10/read")) {
            String[] parts = route.split(" ");
            var unauthorized = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + parts[1]))
                            .method(parts[0], HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(unauthorized.statusCode()).isEqualTo(401);

            var authorized = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + parts[1]))
                            .method(parts[0], HttpRequest.BodyPublishers.noBody())
                            .header("Authorization", "Bearer " + token).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(authorized.statusCode()).isEqualTo(200);
            assertThat(authorized.body()).isEqualTo(parts[1] + " Bearer " + token);
        }
    }

    @Test
    void routesChatWebSocketUpgradeAndBlocksNonGetOnWsChat() throws Exception {
        var client = HttpClient.newHttpClient();
        assertThat(client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/ws/chat"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);

        var echoed = new CompletableFuture<String>();
        WebSocket ws = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), new WebSocket.Listener() {
                    private final StringBuilder sb = new StringBuilder();
                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        sb.append(data);
                        if (last) echoed.complete(sb.toString());
                        webSocket.request(1);
                        return CompletableFuture.completedFuture(null);
                    }
                })
                .get(5, TimeUnit.SECONDS);
        try {
            ws.sendText("CONNECT\naccept-version:1.2\n\n\0", true).get(5, TimeUnit.SECONDS);
            assertThat(echoed.get(5, TimeUnit.SECONDS)).isEqualTo("CONNECT\naccept-version:1.2\n\n\0");
        } finally {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void handlesCorsPreflightAndActualRequestsForWhitelistedOriginsAndRejectsUnknownOrigins() throws Exception {
        var client = HttpClient.newHttpClient();
        String token = sign("sealed-auth", "7", 300);

        // Allowed Vite dev (:5173) and preview (:4173) origins preflight (no Authorization header) -> 200
        for (String origin : java.util.List.of("http://localhost:5173", "http://localhost:4173")) {
            var allowedPreflight = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/chat/rooms/10/read"))
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .header("Origin", origin)
                            .header("Access-Control-Request-Method", "PUT")
                            .header("Access-Control-Request-Headers",
                                    "Authorization, Content-Type, Idempotency-Key, Admission-Token, X-Request-Id")
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(allowedPreflight.statusCode()).isEqualTo(200);
            assertThat(allowedPreflight.headers().firstValue("Access-Control-Allow-Origin"))
                    .contains(origin);
            assertThat(allowedPreflight.headers().firstValue("Access-Control-Allow-Methods").orElse(""))
                    .contains("PUT");
            assertThat(allowedPreflight.headers().firstValue("Access-Control-Allow-Headers").orElse("").toLowerCase())
                    .contains("authorization", "content-type", "idempotency-key", "admission-token", "x-request-id");
            assertThat(allowedPreflight.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
        }

        // Allowed origin actual authenticated request exposes X-Request-Id
        var allowedActual = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .header("Origin", "http://localhost:5173")
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(allowedActual.statusCode()).isEqualTo(200);
        assertThat(allowedActual.headers().firstValue("Access-Control-Allow-Origin"))
                .contains("http://localhost:5173");
        assertThat(allowedActual.headers().firstValue("Access-Control-Expose-Headers").orElse("").toLowerCase())
                .contains("x-request-id");

        // Disallowed origin preflight -> 403 and no Allow-Origin header
        var blockedPreflight = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/chat/rooms/10/read"))
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                        .header("Origin", "http://evil.example.com")
                        .header("Access-Control-Request-Method", "PUT")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(blockedPreflight.statusCode()).isEqualTo(403);
        assertThat(blockedPreflight.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        // Disallowed origin actual request -> 403 and no Allow-Origin header
        var blockedActual = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .header("Origin", "http://evil.example.com")
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(blockedActual.statusCode()).isEqualTo(403);
        assertThat(blockedActual.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        // Non-CORS OPTIONS without Origin or Bearer remains protected (401)
        var nonCorsOptions = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sealeds"))
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(nonCorsOptions.statusCode()).isEqualTo(401);
    }
}
