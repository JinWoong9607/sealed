package com.roqhrcl.sealed.chat;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
class ChatWebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final ChatHandshakeInterceptor handshakeInterceptor;
    private final ChatStompInterceptor stompInterceptor;
    private final String[] allowedOrigins;
    private final long heartbeatSendMs;
    private final long heartbeatReceiveMs;

    ChatWebSocketConfig(
            ChatHandshakeInterceptor handshakeInterceptor,
            ChatStompInterceptor stompInterceptor,
            @Value("${chat.ws.allowed-origins:http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173}") String[] allowedOrigins,
            @Value("${chat.ws.heartbeat-send-ms:10000}") long heartbeatSendMs,
            @Value("${chat.ws.heartbeat-receive-ms:10000}") long heartbeatReceiveMs
    ) {
        if (heartbeatSendMs < 0 || heartbeatReceiveMs < 0) {
            throw new IllegalArgumentException("chat.ws.heartbeat");
        }
        this.handshakeInterceptor = handshakeInterceptor;
        this.stompInterceptor = stompInterceptor;
        this.allowedOrigins = Arrays.stream(allowedOrigins)
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
        this.heartbeatSendMs = heartbeatSendMs;
        this.heartbeatReceiveMs = heartbeatReceiveMs;
    }

    @Bean
    ThreadPoolTaskScheduler chatBrokerTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("chat-stomp-hb-");
        return scheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/chat")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic")
                .setTaskScheduler(chatBrokerTaskScheduler())
                .setHeartbeatValue(new long[]{heartbeatSendMs, heartbeatReceiveMs});
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompInterceptor);
    }
}
