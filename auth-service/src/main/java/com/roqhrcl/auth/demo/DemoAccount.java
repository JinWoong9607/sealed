package com.roqhrcl.auth.demo;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

public enum DemoAccount {
    SENDER("sender", 1L, "SENDER", "발신자 데모"),
    RECIPIENT("recipient", 2L, "RECIPIENT", "수신자 데모");

    private final String key;
    private final long userId;
    private final String role;
    private final String displayName;

    DemoAccount(String key, long userId, String role, String displayName) {
        this.key = key;
        this.userId = userId;
        this.role = role;
        this.displayName = displayName;
    }

    public long userId() {
        return userId;
    }

    public View view() {
        return new View(key, userId, role, displayName);
    }

    public static List<View> views() {
        return Arrays.stream(values()).map(DemoAccount::view).toList();
    }

    public static Optional<DemoAccount> fromKey(String key) {
        if (key == null || key.isBlank()) return Optional.empty();
        return Arrays.stream(values()).filter(account -> account.key.equals(key)).findFirst();
    }

    public record View(String account, long userId, String role, String displayName) {}
}
