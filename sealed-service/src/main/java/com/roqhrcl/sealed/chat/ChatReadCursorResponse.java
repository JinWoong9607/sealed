package com.roqhrcl.sealed.chat;

public record ChatReadCursorResponse(long roomId, long lastReadSeq, long unreadCount) {}
