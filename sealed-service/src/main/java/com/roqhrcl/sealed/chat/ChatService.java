package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.roqhrcl.sealed.error.SealedErrorCode.CHAT_FORBIDDEN;
import static com.roqhrcl.sealed.error.SealedErrorCode.CHAT_ROOM_NOT_FOUND;
import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_CHAT_MESSAGE;
import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_CHAT_REQUEST;
import static com.roqhrcl.sealed.error.SealedErrorCode.SEALED_NOT_FOUND;

@Service
@Transactional(readOnly = true)
public class ChatService {
    record SendResult(ChatMessageResponse message, boolean created) {}

    private final ChatRepository repo;
    private final ChatMessagePublisher publisher;

    ChatService(ChatRepository repo, ChatMessagePublisher publisher) {
        this.repo = repo;
        this.publisher = publisher;
    }

    @Transactional
    public ChatRoomResponse getOrCreateRoom(long userId, long giftId) {
        var participants = repo.findGiftParticipants(giftId)
                .orElseThrow(() -> new BusinessException(SEALED_NOT_FOUND));
        if (!participants.includes(userId)) {
            throw new BusinessException(CHAT_FORBIDDEN);
        }
        return repo.getOrCreateRoom(giftId, userId);
    }

    @Transactional
    public SendResult sendMessage(long userId, long roomId, SendChatMessageRequest request) {
        if (request == null) {
            throw new BusinessException(INVALID_CHAT_MESSAGE);
        }
        request.validate();
        requireRoomParticipant(roomId, userId);

        String clientMsgId = request.clientMsgId();
        var existing = repo.findByIdempotencyKey(roomId, userId, clientMsgId);
        if (existing.isPresent()) {
            return new SendResult(existing.get(), false);
        }

        if (!repo.lockRoom(roomId)) {
            throw new BusinessException(CHAT_ROOM_NOT_FOUND);
        }
        var raced = repo.findByIdempotencyKey(roomId, userId, clientMsgId);
        if (raced.isPresent()) {
            return new SendResult(raced.get(), false);
        }

        long seq = repo.nextSequence(roomId);
        ChatMessageResponse saved = repo.insertMessage(roomId, seq, userId, clientMsgId, request.content());
        publisher.publishAfterCommit(saved);
        return new SendResult(saved, true);
    }

    @Transactional
    public ChatReadCursorResponse updateReadCursor(long userId, long roomId, UpdateChatReadCursorRequest request) {
        if (request == null) {
            throw new BusinessException(INVALID_CHAT_REQUEST);
        }
        long requestedSeq = request.requireValid();
        var access = repo.findRoomAccess(roomId)
                .orElseThrow(() -> new BusinessException(CHAT_ROOM_NOT_FOUND));
        if (!access.includes(userId)) {
            throw new BusinessException(CHAT_FORBIDDEN);
        }
        if (requestedSeq > access.lastSeq()) {
            throw new BusinessException(INVALID_CHAT_REQUEST);
        }
        long lastReadSeq = repo.upsertReadCursor(roomId, userId, requestedSeq);
        long unreadCount = Math.max(0L, access.lastSeq() - lastReadSeq);
        return new ChatReadCursorResponse(roomId, lastReadSeq, unreadCount);
    }

    public ChatMessagesResponse getMessages(long userId, long roomId, Long afterSeq, int limit) {
        if (limit < 1 || limit > 100 || (afterSeq != null && afterSeq < 0)) {
            throw new BusinessException(INVALID_CHAT_REQUEST);
        }
        requireRoomParticipant(roomId, userId);

        List<ChatMessageResponse> messages = (afterSeq == null)
                ? repo.findLatestAscending(roomId, limit)
                : repo.findAfterSeq(roomId, afterSeq, limit);
        long nextCursor = messages.isEmpty()
                ? (afterSeq != null ? afterSeq : 0L)
                : messages.get(messages.size() - 1).seq();
        return new ChatMessagesResponse(messages, nextCursor);
    }

    public boolean isRoomParticipant(long roomId, long userId) {
        return repo.findRoomParticipants(roomId)
                .map(participants -> participants.includes(userId))
                .orElse(false);
    }

    private void requireRoomParticipant(long roomId, long userId) {
        var participants = repo.findRoomParticipants(roomId)
                .orElseThrow(() -> new BusinessException(CHAT_ROOM_NOT_FOUND));
        if (!participants.includes(userId)) {
            throw new BusinessException(CHAT_FORBIDDEN);
        }
    }
}
