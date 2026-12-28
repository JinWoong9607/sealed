package com.roqhrcl.auth.demo;

import com.roqhrcl.common.error.ErrorCode;

public enum AuthErrorCode implements ErrorCode {
    INVALID_DEMO_ACCOUNT(400, "허용된 데모 계정을 선택하세요");

    private final int status;
    private final String message;

    AuthErrorCode(int status, String message) {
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
