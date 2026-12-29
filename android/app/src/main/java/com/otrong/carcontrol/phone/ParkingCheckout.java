package com.otrong.carcontrol.phone;

import android.content.Context;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** A fee belongs to one visit. Neither the location nor the parking note goes into the ledger. */
final class ParkingCheckout {
    enum Result { SAVED, DUPLICATE, CHANGED, FAILED }

    private ParkingCheckout() {}

    static LedgerEntry expense(String owner, ParkingCard card, String raw, LocalDateTime paidAt) {
        Long cents = LedgerEntry.optionalCents(raw, "停车费");
        if (cents == null) return null;
        if (owner == null || owner.isBlank() || card == null) {
            throw new IllegalArgumentException("请重新打开当前座驾的停车记录");
        }
        // Retries after process death must not create another charge, even if the amount was edited.
        String visit = "parking:" + owner + ":" + card.parkedAt();
        UUID id = UUID.nameUUIDFromBytes(visit.getBytes(StandardCharsets.UTF_8));
        return new LedgerEntry(id, paidAt, LedgerEntry.Category.PARKING, cents,
                null, null, null, "", false, false, owner);
    }

    /** Run on the ledger executor. The caller rechecks the active vehicle before clearing. */
    static Result record(Context context, ParkingCard original, LedgerEntry fee) {
        try (LedgerStore store = new LedgerStore(context)) {
            if (!original.equals(ParkingCard.read(context, fee.vehicleId()))) return Result.CHANGED;
            return store.merge(List.of(fee)) == 1 ? Result.SAVED : Result.DUPLICATE;
        } catch (RuntimeException unavailable) {
            return Result.FAILED;
        }
    }
}
