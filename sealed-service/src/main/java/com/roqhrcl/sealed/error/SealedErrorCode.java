package com.roqhrcl.sealed.error;

import com.roqhrcl.common.error.ErrorCode;

public enum SealedErrorCode implements ErrorCode {

    QUEUE_FULL(429, "결제 대기열이 가득 찼습니다"),
    QUEUE_UNAVAILABLE(503, "결제 대기열을 이용할 수 없습니다"),
    ADMISSION_REQUIRED(403, "유효한 결제 입장권이 필요합니다"),
    INVALID_PAYMENT(400, "결제 요청을 확인하세요"),
    PAYMENT_CONFLICT(409, "결제 가능한 상태가 아닙니다"),
    PAYMENT_NOT_FOUND(404, "결제를 찾을 수 없습니다"),
    PAYMENT_UNAVAILABLE(503, "결제 금액이 설정되지 않았습니다"),
    INVALID_GIFT(400, "선물 요청을 확인하세요"),
    INVALID_REVEAL_TIME(400, "미래의 공개 시각을 지정하세요"),
    IDEMPOTENCY_KEY_CONFLICT(409, "다른 예약에 사용된 키입니다"),
    SEALED_ALREADY_REVEALED(409, "이미 공개된 선물입니다"),
    SEALED_NOT_FOUND(404, "SEALED를 찾을 수 없습니다"),
    SEALED_NOT_REVEALED(409, "아직 공개 시각이 아닙니다"),
    CHAT_ROOM_NOT_FOUND(404, "채팅방을 찾을 수 없습니다"),
    CHAT_FORBIDDEN(403, "채팅방 참여자만 접근할 수 있습니다"),
    CHAT_LOCK_TIMEOUT(503, "채팅방 요청이 많아 잠시 후 다시 시도하세요"),
    CHAT_RATE_LIMITED(429, "채팅 메시지 전송 요청이 너무 많습니다"),
    INVALID_CHAT_MESSAGE(400, "채팅 메시지 요청을 확인하세요"),
    INVALID_CHAT_REQUEST(400, "채팅 조회 요청을 확인하세요");

    private final int status;
    private final String message;

    SealedErrorCode(int status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public int status() {
        return status;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public String message() {
        return message;
    }
}
