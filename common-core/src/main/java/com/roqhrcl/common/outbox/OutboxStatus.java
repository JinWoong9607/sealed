package com.roqhrcl.common.outbox;

public enum OutboxStatus {
    PENDING, CLAIMED, PUBLISHED, QUARANTINED
}
