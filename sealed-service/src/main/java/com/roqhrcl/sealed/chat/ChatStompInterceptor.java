package com.roqhrcl.sealed.chat;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
class ChatStompInterceptor implements ChannelInterceptor {
    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/chat/rooms/([1-9][0-9]*)$");

    private final JwtDecoder jwtDecoder;
    private final ChatService chatService;
    private final Clock clock;

    @Autowired
    ChatStompInterceptor(JwtDecoder jwtDecoder, ChatService chatService, ObjectProvider<Clock> clockProvider) {
        this(jwtDecoder, chatService, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    ChatStompInterceptor(JwtDecoder jwtDecoder, ChatService chatService, Clock clock) {
        this.jwtDecoder = jwtDecoder;
        this.chatService = chatService;
        this.clock = clock;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
            authenticate(accessor);
        } else if (command == StompCommand.SUBSCRIBE) {
            authorizeSubscribe(accessor);
        } else if (command == StompCommand.SEND) {
            throw new MessageDeliveryException("STOMP SEND is not supported; use REST API");
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null) {
            header = accessor.getFirstNativeHeader("authorization");
        }
        if (header == null || !header.startsWith("Bearer ")) {
            throw new MessageDeliveryException("Missing Bearer Authorization header");
        }
        String token = header.substring("Bearer ".length()).trim();
        if (token.isEmpty()) {
            throw new MessageDeliveryException("Empty Bearer token");
        }
        try {
            Jwt jwt = jwtDecoder.decode(token);
            accessor.setUser(new JwtAuthenticationToken(jwt));
        } catch (JwtException error) {
            throw new MessageDeliveryException("Invalid or expired JWT");
        }
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        Principal principal = accessor.getUser();
        if (!(principal instanceof JwtAuthenticationToken jwtAuth)) {
            throw new MessageDeliveryException("Unauthenticated STOMP SUBSCRIBE");
        }
        Instant expiresAt = jwtAuth.getToken().getExpiresAt();
        if (expiresAt == null || !expiresAt.isAfter(clock.instant())) {
            throw new MessageDeliveryException("Expired JWT");
        }
        String destination = accessor.getDestination();
        if (destination == null) {
            throw new MessageDeliveryException("Missing STOMP subscription destination");
        }
        Matcher matcher = ROOM_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            throw new MessageDeliveryException("Invalid STOMP subscription destination");
        }
        long roomId = Long.parseLong(matcher.group(1));
        long userId;
        try {
            userId = Long.parseLong(principal.getName());
        } catch (NumberFormatException invalid) {
            throw new MessageDeliveryException("Invalid authenticated principal");
        }
        if (!chatService.isRoomParticipant(roomId, userId)) {
            throw new MessageDeliveryException("Forbidden chat room subscription");
        }
    }
}
