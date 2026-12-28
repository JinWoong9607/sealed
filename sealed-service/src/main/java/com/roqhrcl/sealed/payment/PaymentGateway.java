package com.roqhrcl.sealed.payment;

import java.util.UUID;

interface PaymentGateway {
    boolean refund(UUID id, long amount);
    PaymentStatus charge(UUID id, long amount);
    PaymentStatus lookup(UUID id, long amount);
}
