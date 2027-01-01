package com.roqhrcl.sealed.chat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
class ChatWebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final ChatHandshakeInterceptor handshakeInterceptor;
    private final ChatStompInterceptor stompInterceptor;
    private final String[] allowedOrigins;

    ChatWebSocketConfig(
            ChatHandshakeInterceptor handshakeInterceptor,
            ChatStompInterceptor stompInterceptor,
            @Value("${chat.ws.allowed-origins:*}") String[] allowedOrigins
    ) {
        this.handshakeInterceptor = handshakeInterceptor;
        this.stompInterceptor = stompInterceptor;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/chat")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompInterceptor);
    }
}
