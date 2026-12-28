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

    @Test
    void approvalCanRequireImmediateCompensationAndRefundIsFinal() {
        assertThat(PaymentStatus.values()).filteredOn(PaymentStatus.PROCESSING::canTransitionTo)
                .containsExactlyInAnyOrder(PaymentStatus.UNKNOWN, PaymentStatus.FAILED,
                        PaymentStatus.PAID, PaymentStatus.REFUND_PENDING);
        assertThat(PaymentStatus.values()).filteredOn(PaymentStatus.PAID::canTransitionTo)
                .containsExactly(PaymentStatus.REFUND_PENDING);
        assertThat(PaymentStatus.values()).filteredOn(PaymentStatus.REFUND_PENDING::canTransitionTo)
                .containsExactly(PaymentStatus.REFUNDED);
        assertThat(PaymentStatus.values()).noneMatch(PaymentStatus.REFUNDED::canTransitionTo)
                .noneMatch(PaymentStatus.FAILED::canTransitionTo);
    }
}
