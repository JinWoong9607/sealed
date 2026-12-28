package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.roqhrcl.sealed.error.SealedErrorCode.PAYMENT_NOT_FOUND;

@Service
@Transactional(propagation = Propagation.NEVER)
public class PaymentService {
    private final PaymentStore store;
    private final PaymentGateway pg;

    private final PaymentQueue queue;

    PaymentService(PaymentStore store, PaymentGateway pg, PaymentQueue queue) {
        this.queue = queue;
        this.store = store;
        this.pg = pg;
    }

    public Payment pay(long sender, long gift, String key, long amount, String token) {
        var start = store.reserve(sender, gift, key, amount, token);
        Payment payment = start.payment();
        if (!start.created()) return payment;
        try {
            return resolve(payment, () -> pg.charge(payment.id(), payment.amount()));
        } finally {
            queue.complete(gift, token);
        }
    }

    public Payment lookup(long sender, long gift, String key) {
        Payment payment = store.find(sender, gift, key).orElseThrow(() -> new BusinessException(PAYMENT_NOT_FOUND));
        return payment.unresolved() ? refresh(payment) : payment;
    }

    public void reconcile(int batch) {
        store.unresolved(batch).forEach(this::refresh);
    }

    private Payment refresh(Payment payment) {
        return resolve(payment, () -> pg.lookup(payment.id(), payment.amount()));
    }

    private Payment resolve(Payment payment, Supplier<PaymentStatus> operation) {
        PaymentStatus outcome;
        try {
            outcome = operation.get();
        } catch (DataAccessException unavailable) {
            outcome = PaymentStatus.UNKNOWN;
        }
        return store.finish(payment, outcome);
    }
}
