package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;

import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_CHAT_MESSAGE;

public record SendChatMessageRequest(String clientMsgId, String content) {
    private static final int MAX_CLIENT_MSG_ID_LENGTH = 128;
    private static final int MAX_CONTENT_LENGTH = 4000;

    void validate() {
        if (clientMsgId == null || clientMsgId.isBlank() || clientMsgId.length() > MAX_CLIENT_MSG_ID_LENGTH) {
            throw new BusinessException(INVALID_CHAT_MESSAGE);
        }
        if (content == null || content.isBlank() || content.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(INVALID_CHAT_MESSAGE);
        }
    }
}
