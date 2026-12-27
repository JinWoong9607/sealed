package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.roqhrcl.sealed.error.SealedErrorCode.INVALID_PAYMENT;

@RestController
@RequestMapping("/api/sealeds/{giftId}/payments")
class PaymentController {
    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping
    Payment pay(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId,
                @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode request) {
        JsonNode amount = request.path("amount");
        if (!key.matches("[a-zA-Z0-9_-]{1,255}") || request.size() != 1
                || !amount.isIntegralNumber() || !amount.canConvertToLong()) {
            throw new BusinessException(INVALID_PAYMENT);
        }
        return payments.pay(Long.parseLong(jwt.getSubject()), giftId, key, amount.longValue());
    }

    @GetMapping("/{key}")
    Payment lookup(@AuthenticationPrincipal Jwt jwt, @PathVariable long giftId, @PathVariable String key) {
        return payments.lookup(Long.parseLong(jwt.getSubject()), giftId, key);
    }
}
