package com.roqhrcl.sealed.gift;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/sealeds")
class GiftController {
    private final GiftService gifts;

    GiftController(GiftService gifts) {
        this.gifts = gifts;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    SealedGift schedule(@AuthenticationPrincipal Jwt jwt,
                        @RequestHeader("Idempotency-Key") String key, @RequestBody ScheduleGift request) {
        return gifts.schedule(Long.parseLong(jwt.getSubject()), key, request);
    }

    @GetMapping("/{id}")
    SealedGift detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return gifts.detail(Long.parseLong(jwt.getSubject()), id);
    }

    @GetMapping("/sent")
    List<SealedGift> sent(@AuthenticationPrincipal Jwt jwt,
                          @RequestParam(required = false) Instant before,
                          @RequestParam(required = false) Long beforeId,
                          @RequestParam(defaultValue = "20") int limit) {
        return gifts.list(Long.parseLong(jwt.getSubject()), true, before, beforeId, limit);
    }

    @GetMapping("/received")
    List<SealedGift> received(@AuthenticationPrincipal Jwt jwt,
                              @RequestParam(required = false) Instant before,
                              @RequestParam(required = false) Long beforeId,
                              @RequestParam(defaultValue = "20") int limit) {
        return gifts.list(Long.parseLong(jwt.getSubject()), false, before, beforeId, limit);
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        gifts.cancel(Long.parseLong(jwt.getSubject()), id);
    }
}
