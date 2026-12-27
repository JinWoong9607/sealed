package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_PAYMENT;

@RestController
@RequestMapping("/api/sealeds/{giftId}")
class PaymentController {
    private final PaymentService payments;

    private final PaymentQueue queue;

    PaymentController(PaymentService payments, PaymentQueue queue) {
        this.queue = queue;
        this.payments = payments;
    }

    @PostMapping("/payment-queue")
    PaymentQueue.Entry join(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId) {
        return queue.enter(Long.parseLong(jwt.getSubject()), giftId, true);
    }

    @GetMapping("/payment-queue")
    PaymentQueue.Entry position(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId) {
        return queue.enter(Long.parseLong(jwt.getSubject()), giftId, false);
    }

    @DeleteMapping("/payment-queue")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void leave(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId) {
        queue.leave(Long.parseLong(jwt.getSubject()), giftId);
    }

    @PostMapping("/payments")
    Payment pay(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId,
                @RequestHeader(value = "Admission-Token", required = false) String token,
                @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode request) {
        JsonNode amount = request.path("amount");
        if (!key.matches("[a-zA-Z0-9_-]{1,255}") || request.size() != 1
                || !amount.isIntegralNumber() || !amount.canConvertToLong()) {
            throw new BusinessException(INVALID_PAYMENT);
        }
        return payments.pay(Long.parseLong(jwt.getSubject()), giftId, key, amount.longValue(), token);
    }

    @GetMapping("/payments/{key}")
    Payment lookup(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId, @PathVariable String key) {
        return payments.lookup(Long.parseLong(jwt.getSubject()), giftId, key);
    }
}
