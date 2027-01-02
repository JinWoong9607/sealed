package com.roqhrcl.sealed.chat;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChatController {
    private final ChatService chat;

    ChatController(ChatService chat) {
        this.chat = chat;
    }

    @PostMapping("/api/gifts/{giftId}/chat/room")
    ChatRoomResponse getOrCreateRoom(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId) {
        return chat.getOrCreateRoom(Long.parseLong(jwt.getSubject()), giftId);
    }

    @PostMapping("/api/chat/rooms/{roomId}/messages")
    ResponseEntity<ChatMessageResponse> sendMessage(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long roomId,
            @RequestBody SendChatMessageRequest request
    ) {
        var result = chat.sendMessage(Long.parseLong(jwt.getSubject()), roomId, request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.message());
    }

    @GetMapping("/api/chat/rooms/{roomId}/messages")
    ChatMessagesResponse getMessages(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long roomId,
            @RequestParam(required = false) Long afterSeq,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return chat.getMessages(Long.parseLong(jwt.getSubject()), roomId, afterSeq, limit);
    }
}
