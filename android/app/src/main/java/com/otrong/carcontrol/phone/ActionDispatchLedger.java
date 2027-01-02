package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure in-memory ledger for {@link ActionRouter}: owns request receipt deduplication,
 * bounded dispatch history, monotonic manual (non-proximity) dispatch sequencing, and
 * per-card effective lock/unlock direction tracking for separate-button NFC/URI toggles.
 */
final class ActionDispatchLedger {
    static final int MAX_RECEIPTS = 24;
    static final int MAX_HISTORY = 20;

    record RequestKey(ModuleRegistry.Wear transport, String device, String id) {}
    record Receipt(BandMessage request, String state, String note) {}
    record EffectiveLockStamp(int cardId,
                              long widgetRevision,
                              String preDispatchMotion,
                              long dispatchedWallMs,
                              ControlDirection direction,
                              boolean fromCommandDispatch) {}

    private final Map<RequestKey, Receipt> receipts = new LinkedHashMap<>();
    private final List<ActionRouter.DispatchHistoryEntry> history = new ArrayList<>();
    private long nonProximityDispatchSeq;
    private ControlDirection lastNonProximityLockDirection;
    private EffectiveLockStamp effectiveLockStamp;

    static RequestKey keyOf(WearTransport.Session session, String requestId) {
        return new RequestKey(session.transport(), session.node(), requestId);
    }

    static boolean isProximityEntry(String entry) {
        return "PROXIMITY".equals(entry)
                || "LYNK_PROXIMITY".equals(entry)
                || "GENERIC_PROXIMITY".equals(entry);
    }

    Receipt findReceipt(RequestKey key) {
        return key == null ? null : receipts.get(key);
    }

    Receipt recordReceipt(RequestKey key, BandMessage request, String state, String note) {
        Receipt receipt = new Receipt(request, state, note);
        receipts.put(key, receipt);
        if (receipts.size() > MAX_RECEIPTS) {
            receipts.remove(receipts.keySet().iterator().next());
        }
        return receipt;
    }

    void clearReceipts() {
        receipts.clear();
    }

    int receiptCount() {
        return receipts.size();
    }

    void recordDispatch(long timeMs, String entry, String action, String state, String note) {
        if (!isProximityEntry(entry)) {
            nonProximityDispatchSeq++;
        }
        recordHistoryOnly(timeMs, entry, action, state, note);
    }

    /**
     * Records a diagnostic pre-gate block or confirmation prompt into {@link #history} without
     * advancing {@link #nonProximityDispatchSeq}, so rejected/mistouch rear-screen taps remain 100%
     * visible in {@code -diag.txt} without falsely pausing active BLE proximity key monitoring.
     */
    void recordHistoryOnly(long timeMs, String entry, String action, String state, String note) {
        history.add(new ActionRouter.DispatchHistoryEntry(
                timeMs, entry, action, state, note == null ? "" : note));
        if (history.size() > MAX_HISTORY) {
            history.remove(0);
        }
    }

    long nonProximityDispatchSeq() {
        return nonProximityDispatchSeq;
    }

    boolean matchesManualSequence(long sequence) {
        return sequence == nonProximityDispatchSeq;
    }

    void recordManualLockDirection(ControlDirection direction) {
        if (direction != null) {
            lastNonProximityLockDirection = direction;
        }
    }

    ControlDirection lastNonProximityLockDirection() {
        return lastNonProximityLockDirection;
    }

    void recordEffectiveLockDispatch(int cardId,
                                     long widgetRevision,
                                     String preDispatchMotion,
                                     long dispatchedWallMs,
                                     ControlDirection direction) {
        if (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK) {
            return;
        }
        String cleanMotion = preDispatchMotion == null ? "" : preDispatchMotion.trim();
        effectiveLockStamp = new EffectiveLockStamp(
                cardId, widgetRevision, cleanMotion, dispatchedWallMs, direction, true);
    }

    void observeInferredLocked(int cardId, long widgetRevision, String motion, long observedWallMs) {
        String cleanMotion = motion == null ? "" : motion.trim();
        effectiveLockStamp = new EffectiveLockStamp(
                cardId, widgetRevision, cleanMotion, observedWallMs, ControlDirection.LOCK, false);
    }

    void onOfficialLockControlFailure(int cardId, long failedWidgetRevision, ControlDirection failedDirection) {
        if (effectiveLockStamp == null || effectiveLockStamp.cardId() != cardId) {
            return;
        }
        if (failedWidgetRevision >= 0L
                && effectiveLockStamp.widgetRevision() >= 0L
                && effectiveLockStamp.widgetRevision() != failedWidgetRevision) {
            return;
        }
        if (failedDirection == ControlDirection.LOCK) {
            effectiveLockStamp = new EffectiveLockStamp(
                    cardId,
                    effectiveLockStamp.widgetRevision(),
                    effectiveLockStamp.preDispatchMotion(),
                    effectiveLockStamp.dispatchedWallMs(),
                    ControlDirection.UNLOCK,
                    false);
        } else if (failedDirection == ControlDirection.UNLOCK) {
            effectiveLockStamp = new EffectiveLockStamp(
                    cardId,
                    effectiveLockStamp.widgetRevision(),
                    effectiveLockStamp.preDispatchMotion(),
                    effectiveLockStamp.dispatchedWallMs(),
                    ControlDirection.LOCK,
                    false);
        }
    }

    EffectiveLockStamp effectiveLockStampForCard(int cardId) {
        if (effectiveLockStamp == null) return null;
        if (cardId >= 0 && effectiveLockStamp.cardId() >= 0 && effectiveLockStamp.cardId() != cardId) {
            return null;
        }
        return effectiveLockStamp;
    }

    void clearEffectiveLockState() {
        effectiveLockStamp = null;
    }

    List<ActionRouter.DispatchHistoryEntry> recentDispatches() {
        return List.copyOf(history);
    }
}
