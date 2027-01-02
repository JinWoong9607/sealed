package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;

import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_CHAT_REQUEST;

public record UpdateChatReadCursorRequest(Long lastReadSeq) {
    long requireValid() {
        if (lastReadSeq == null || lastReadSeq < 0) {
            throw new BusinessException(INVALID_CHAT_REQUEST);
        }
        return lastReadSeq;
    }
}
