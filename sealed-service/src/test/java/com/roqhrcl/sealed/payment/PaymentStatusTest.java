package com.roqhrcl.sealed.payment;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PaymentStatusTest {
    @Test
    void onlyDefinitiveFailureAllowsAnotherAttempt() {
        assertThat(PaymentStatus.values()).filteredOn(PaymentStatus::allowsRetry)
                .containsExactly(PaymentStatus.FAILED);
    }

    @Test
    void unknownCanResolveButCannotRestart() {
        assertThat(PaymentStatus.values()).filteredOn(PaymentStatus.UNKNOWN::canTransitionTo)
                .containsExactlyInAnyOrder(PaymentStatus.FAILED, PaymentStatus.PAID, PaymentStatus.REFUND_PENDING);
    }
}
