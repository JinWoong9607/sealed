package com.roqhrcl.sealed.payment;

enum PaymentStatus {
    PROCESSING, UNKNOWN, FAILED, PAID, REFUND_PENDING, REFUNDED;

    boolean allowsRetry() {
        return this == FAILED;
    }

    boolean canTransitionTo(PaymentStatus next) {
        return switch (this) {
            case PROCESSING -> next == UNKNOWN || UNKNOWN.canTransitionTo(next);
            case UNKNOWN -> next == FAILED || next == PAID || next == REFUND_PENDING;
            case PAID -> next == REFUND_PENDING;
            case REFUND_PENDING -> next == REFUNDED;
            case FAILED, REFUNDED -> false;
        };
    }
}
