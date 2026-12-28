package com.roqhrcl.common.security;

import com.nimbusds.jose.RemoteKeySourceException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.*;

@Configuration
public class ApiSecurity {
    @Bean
    JwtDecoder decoder(@Value("${auth.jwks-uri}") String uri) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(uri).build();
        decoder.setJwtValidator(AccessTokens.validator());
        return token -> {
            try {
                return decoder.decode(token);
            } catch (JwtException error) {
                // A generic JwtException becomes AuthenticationServiceException and bypasses
                // the bearer entry point. Preserve the transport cause for the 503 response.
                if (AccessTokens.causedBy(error, RemoteKeySourceException.class)) {
                    throw new BadJwtException("JWKS unavailable", error);
                }
                throw error;
            }
        };
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            boolean unavailable = AccessTokens.causedBy(error, RemoteKeySourceException.class);
            response.setStatus(unavailable ? 503 : 401);
            if (!unavailable) response.setHeader("WWW-Authenticate", "Bearer");
            response.setContentType("application/problem+json");
            response.getWriter().write(unavailable ? AccessTokens.JWKS_UNAVAILABLE : AccessTokens.UNAUTHORIZED);
        };
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/prometheus").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized))
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(unauthorized)
                        .jwt(jwt -> {}))
                .build();
    }
}
