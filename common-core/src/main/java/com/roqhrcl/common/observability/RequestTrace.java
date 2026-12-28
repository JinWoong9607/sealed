package com.roqhrcl.common.observability;

import java.util.UUID;
import org.slf4j.MDC;

public final class RequestTrace {
    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "traceId";

    private RequestTrace() {}

    public static String sanitize(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return trimmed.matches("[a-zA-Z0-9._-]{1,64}") ? trimmed : null;
    }

    public static String normalizeOrGenerate(String raw) {
        String safe = sanitize(raw);
        return safe != null ? safe : UUID.randomUUID().toString();
    }

    public static String current() {
        return sanitize(MDC.get(MDC_KEY));
    }
}
