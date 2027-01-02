package com.roqhrcl.gateway;

import com.roqhrcl.common.security.AccessTokens;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.server.*;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClientException;
import reactor.core.publisher.Mono;

@Configuration
class GatewaySecurity {
    @Bean
    ReactiveJwtDecoder decoder(@Value("${auth.jwks-uri}") String uri) {
        var decoder = NimbusReactiveJwtDecoder.withJwkSetUri(uri).build();
        decoder.setJwtValidator(AccessTokens.validator());
        // Nimbus wraps remote key retrieval in IllegalStateException. Route transport
        // failures through Spring Security's entry point without leaking the upstream body.
        return token -> decoder.decode(token).onErrorMap(
                e -> AccessTokens.causedBy(e, WebClientException.class),
                e -> new BadJwtException("JWKS unavailable", e));
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${gateway.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173}")
            String[] allowedOrigins
    ) {
        var config = new CorsConfiguration();
        config.setAllowedOriginPatterns(Arrays.stream(allowedOrigins)
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Idempotency-Key",
                "Admission-Token",
                "X-Request-Id"
        ));
        config.setExposedHeaders(List.of("X-Request-Id"));
        config.setAllowCredentials(false);

        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http, CorsConfigurationSource corsConfigurationSource) {
        ServerAuthenticationEntryPoint unauthorized = (exchange, error) -> {
            var response = exchange.getResponse();
            boolean unavailable = AccessTokens.causedBy(error, WebClientException.class);
            response.setStatusCode(unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED);
            if (!unavailable) response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
            var bytes = (unavailable ? AccessTokens.JWKS_UNAVAILABLE : AccessTokens.UNAUTHORIZED).getBytes(StandardCharsets.UTF_8);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
        };
        return http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.disable())
                .authorizeExchange(routes -> routes
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/prometheus").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/auth/demo-login").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/auth/demo-accounts").permitAll()
                        .pathMatchers(HttpMethod.GET, "/ws/chat").permitAll()
                        .anyExchange().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized))
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(unauthorized)
                        .jwt(jwt -> {}))
                .build();
    }
}
