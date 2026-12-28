package com.roqhrcl.sealed.payment;

import java.util.UUID;

interface PaymentGateway {
    PaymentStatus charge(UUID id, long amount);
    PaymentStatus lookup(UUID id, long amount);
}
