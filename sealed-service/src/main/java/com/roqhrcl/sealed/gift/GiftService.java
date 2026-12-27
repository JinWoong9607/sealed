package com.roqhrcl.sealed.gift;

import com.roqhrcl.common.error.BusinessException;
import com.roqhrcl.common.event.EventEnvelope;
import com.roqhrcl.common.outbox.OutboxWriter;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static com.roqhrcl.common.kafka.SealedTopics.SEALED_EVENTS;
import static com.roqhrcl.sealed.error.SealedErrorCode.*;

@Service
@Transactional(readOnly = true)
public class GiftService {
    private final GiftRepository gifts;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    GiftService(GiftRepository gifts, OutboxWriter outbox, JsonMapper json) {
        this.gifts = gifts;
        this.outbox = outbox;
        this.json = json;
    }

    @Transactional
    public GiftDetailResponse schedule(long sender, String key, ScheduleGift request) {
        request.validate(key);
        String hash = fingerprint(request);
        var inserted = gifts.insert(sender, key, hash, request);
        if (inserted.isPresent()) {
            long id = inserted.get();
            emit("SealedGiftScheduled", id, 1);
            return gifts.detail(id, sender);
        }
        // A separate statement sees the concurrent winner under READ COMMITTED.
        var prior = gifts.existing(sender, key).orElseThrow(() -> new BusinessException(INVALID_REVEAL_TIME));
        if (!prior.hash().equals(hash)) throw new BusinessException(IDEMPOTENCY_KEY_CONFLICT);
        return gifts.detail(prior.id(), sender);
    }

    private String fingerprint(ScheduleGift request) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(List.of(
                    request.recipientId(), request.title(), request.content(), request.revealAt().toString()))));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Transactional
    public void cancel(long sender, long id) {
        if (gifts.cancel(id, sender)) {
            emit("SealedGiftCanceled", id, 2);
        } else if (!gifts.alreadyCanceled(id, sender)) {
            throw new BusinessException(SEALED_ALREADY_REVEALED);
        }
    }

    private void emit(String type, long id, long sequence) {
        outbox.write(SEALED_EVENTS, EventEnvelope.of(type, 1, Long.toString(id), Map.of("giftId", id)),
                sequence);
    }

    @Transactional
    public GiftDetailResponse detail(long viewer, long id) {
        return gifts.detail(id, viewer);
    }

    public List<GiftSummaryResponse> list(long viewer, boolean sent, Instant before, Long beforeId, int limit) {
        if ((before == null) != (beforeId == null) || limit < 1 || limit > 100
                || (before != null && (beforeId < 1 || before.isBefore(Instant.EPOCH)
                    || before.getEpochSecond() > 253402300799L))) {
            throw new BusinessException(INVALID_GIFT);
        }
        return gifts.list(viewer, sent, before, beforeId, limit);
    }
}
