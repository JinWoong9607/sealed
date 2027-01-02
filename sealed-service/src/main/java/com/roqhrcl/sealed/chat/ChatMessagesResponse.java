package com.roqhrcl.sealed.chat;

import java.util.List;

public record ChatMessagesResponse(List<ChatMessageResponse> messages, long nextCursor) {}
