package com.roqhrcl.sealed.chat;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class ChatSecurityConfig {
    // Browser WebSocket API cannot set Authorization headers on HTTP Upgrade.
    // Permit only GET /ws/chat at HTTP handshake and enforce RS256 JWT on STOMP CONNECT.
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain chatWebSocketSecurity(HttpSecurity http) throws Exception {
        return http.securityMatcher("/ws/chat")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/ws/chat").permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
