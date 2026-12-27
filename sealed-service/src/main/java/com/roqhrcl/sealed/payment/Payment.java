package com.roqhrcl.sealed.payment;

import java.util.UUID;

record Payment(UUID id, long giftId, long amount, PaymentStatus status) {
    boolean unresolved() {
        return status == PaymentStatus.PROCESSING || status == PaymentStatus.UNKNOWN;
    }
}
