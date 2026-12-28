package com.otrong.carcontrol.watch;

import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure Java 8 policy, action parser, brand slot resolver, and confirmation safety router for
 * Wear OS / ColorOS Watch App Shortcuts.
 *
 * <p>Static shortcuts only expose low-sensitivity entries (open controls panel, lock car, find car,
 * climate). Any shortcut-triggered control request must pass through {@link WatchActivity}'s
 * existing {@code prepare -> confirm/execute} Bluetooth pipeline and can never bypass confirmation
 * or phone lock-screen policies; high-sensitivity actions (such as {@code unlock}, {@code trunk},
 * {@code engine}, {@code window_*}, or stateful lock button when currently in {@code unlock}
 * direction) unconditionally require secondary confirmation even if phone-side wearable
 * confirmation was toggled off.
 */
final class WatchShortcuts {
    static final String ID_OPEN_CONTROLS = "watch_open_controls";
    static final String ID_LOCK = "watch_lock";
    static final String ID_FIND = "watch_find";
    static final String ID_CLIMATE = "watch_climate";

    static final String ACTION_OPEN_CONTROLS = "com.otrong.carcontrol.watch.action.OPEN_CONTROLS";
    static final String ACTION_LOCK = "com.otrong.carcontrol.watch.action.LOCK";
    static final String ACTION_FIND = "com.otrong.carcontrol.watch.action.FIND";
    static final String ACTION_CLIMATE = "com.otrong.carcontrol.watch.action.CLIMATE";
    static final String ACTION_CONTROL = "com.otrong.carcontrol.watch.action.CONTROL";

    static final String EXTRA_SHORTCUT_ACTION = "shortcut_action";

    static final String EXTRA_RELAY_KIND = "watch_shortcut_kind";
    static final String EXTRA_RELAY_TARGET = "watch_shortcut_target";
    static final String EXTRA_RELAY_LOCK_ONLY = "watch_shortcut_lock_only";
    static final String EXTRA_RELAY_TOKEN = "watch_shortcut_relay_token";

    static final String RELAY_KIND_OPEN_CONTROLS = "open_controls";
    static final String RELAY_KIND_CONTROL = "control";

    static final long RELAY_TOKEN_TTL_MS = 15_000L;
    static final long WAIT_CONNECTION_TIMEOUT_MS = 12_000L;
    private static final int MAX_PENDING_RELAY_TOKENS = 8;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Long> ISSUED_RELAY_TOKENS = new LinkedHashMap<String, Long>();
    private static long relayCounter = 0L;

    enum Kind {
        OPEN_CONTROLS,
        CONTROL
    }

    enum SafetyTier {
        LOW_SENSITIVITY,
        HIGH_SENSITIVITY
    }

    enum ResolutionOutcome {
        DISPATCH,
        ALREADY_SATISFIED,
        INVALID
    }

    static final class ParsedRequest {
        private final Kind kind;
        private final String targetAction;
        private final boolean lockOnly;

        ParsedRequest(Kind kind, String targetAction, boolean lockOnly) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.targetAction = targetAction == null ? "" : targetAction;
            this.lockOnly = lockOnly;
        }

        Kind kind() {
            return kind;
        }

        String targetAction() {
            return targetAction;
        }

        boolean lockOnly() {
            return lockOnly;
        }
    }

    static final class Resolution {
        private final ResolutionOutcome outcome;
        private final String resolvedAction;
        private final SafetyTier safetyTier;
        private final String notice;

        private Resolution(ResolutionOutcome outcome, String resolvedAction, SafetyTier safetyTier, String notice) {
            this.outcome = outcome;
            this.resolvedAction = resolvedAction == null ? "" : resolvedAction;
            this.safetyTier = safetyTier == null ? SafetyTier.HIGH_SENSITIVITY : safetyTier;
            this.notice = notice == null ? "" : notice;
        }

        static Resolution dispatch(String resolvedAction, SafetyTier safetyTier) {
            return new Resolution(ResolutionOutcome.DISPATCH, resolvedAction, safetyTier, "");
        }

        static Resolution alreadySatisfied(String notice) {
            return new Resolution(ResolutionOutcome.ALREADY_SATISFIED, "", SafetyTier.LOW_SENSITIVITY, notice);
        }

        static Resolution invalid() {
            return new Resolution(ResolutionOutcome.INVALID, "", SafetyTier.HIGH_SENSITIVITY, "");
        }

        ResolutionOutcome outcome() {
            return outcome;
        }

        String resolvedAction() {
            return resolvedAction;
        }

        SafetyTier safetyTier() {
            return safetyTier;
        }

        String notice() {
            return notice;
        }
    }

    private WatchShortcuts() {}

    static ParsedRequest parseExternalIntent(String intentAction, String extraAction) {
        if (intentAction == null) return null;
        String trimmedIntent = intentAction.trim();
        if (ACTION_OPEN_CONTROLS.equals(trimmedIntent)) {
            return new ParsedRequest(Kind.OPEN_CONTROLS, "", false);
        }
        if (ACTION_LOCK.equals(trimmedIntent)) {
            return new ParsedRequest(Kind.CONTROL, "lock", true);
        }
        if (ACTION_FIND.equals(trimmedIntent)) {
            return new ParsedRequest(Kind.CONTROL, "find", false);
        }
        if (ACTION_CLIMATE.equals(trimmedIntent)) {
            return new ParsedRequest(Kind.CONTROL, "climate", false);
        }
        if (ACTION_CONTROL.equals(trimmedIntent)) {
            if (extraAction == null) return null;
            String trimmedExtra = extraAction.trim();
            if (RELAY_KIND_OPEN_CONTROLS.equals(trimmedExtra)) {
                return new ParsedRequest(Kind.OPEN_CONTROLS, "", false);
            }
            if ("lock_only".equals(trimmedExtra)) {
                return new ParsedRequest(Kind.CONTROL, "lock", true);
            }
            if (WatchProtocol.isKnownActionId(trimmedExtra)) {
                return new ParsedRequest(Kind.CONTROL, trimmedExtra, false);
            }
            return null;
        }
        return null;
    }

    static synchronized String issueRelayToken(long nowElapsedMs) {
        pruneExpiredTokensLocked(nowElapsedMs);
        while (ISSUED_RELAY_TOKENS.size() >= MAX_PENDING_RELAY_TOKENS) {
            Iterator<String> it = ISSUED_RELAY_TOKENS.keySet().iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
        long nonce = RANDOM.nextLong();
        String token = Long.toHexString(++relayCounter) + "_" + Long.toHexString(nonce);
        ISSUED_RELAY_TOKENS.put(token, Long.valueOf(nowElapsedMs));
        return token;
    }

    static synchronized ParsedRequest consumeRelayIntent(String relayKind,
                                                         String relayTarget,
                                                         boolean lockOnly,
                                                         String relayToken,
                                                         long nowElapsedMs) {
        pruneExpiredTokensLocked(nowElapsedMs);
        if (relayToken == null || relayToken.isEmpty()) return null;
        Long issuedAt = ISSUED_RELAY_TOKENS.remove(relayToken);
        if (issuedAt == null) return null;
        long elapsed = nowElapsedMs - issuedAt.longValue();
        if (elapsed < 0L || elapsed > RELAY_TOKEN_TTL_MS) return null;

        if (RELAY_KIND_OPEN_CONTROLS.equals(relayKind)) {
            return new ParsedRequest(Kind.OPEN_CONTROLS, "", false);
        }
        if (RELAY_KIND_CONTROL.equals(relayKind)) {
            String cleanTarget = relayTarget == null ? "" : relayTarget.trim();
            if (!WatchProtocol.isKnownActionId(cleanTarget)) return null;
            return new ParsedRequest(Kind.CONTROL, cleanTarget, lockOnly && "lock".equals(cleanTarget));
        }
        return null;
    }

    static synchronized void clearIssuedTokensForTest() {
        ISSUED_RELAY_TOKENS.clear();
    }

    private static void pruneExpiredTokensLocked(long nowElapsedMs) {
        Iterator<Map.Entry<String, Long>> it = ISSUED_RELAY_TOKENS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            long age = nowElapsedMs - entry.getValue().longValue();
            if (age < 0L || age > RELAY_TOKEN_TTL_MS) {
                it.remove();
            }
        }
    }

    static SafetyTier classifySafety(String resolvedAction,
                                     String direction,
                                     boolean dedicatedLockTap,
                                     JSONObject lynkLabels,
                                     JSONObject controlStates) {
        if (resolvedAction == null || !WatchProtocol.isKnownActionId(resolvedAction)) {
            return SafetyTier.HIGH_SENSITIVITY;
        }
        if ("find".equals(resolvedAction)) {
            return SafetyTier.LOW_SENSITIVITY;
        }
        if ("climate".equals(resolvedAction)
                || "climate_toggle".equals(resolvedAction)
                || "heat".equals(resolvedAction)
                || "cool".equals(resolvedAction)
                || "purify".equals(resolvedAction)
                || "defrost".equals(resolvedAction)
                || "li_wheel".equals(resolvedAction)) {
            return SafetyTier.LOW_SENSITIVITY;
        }
        if ("li_left".equals(resolvedAction)) {
            String custom = WatchProtocol.customControlLabel(lynkLabels, "li_left");
            return WatchProtocol.isFindCompanionLabel(custom)
                    ? SafetyTier.LOW_SENSITIVITY
                    : SafetyTier.HIGH_SENSITIVITY;
        }
        if ("lock".equals(resolvedAction)) {
            if ("lock".equals(direction)) {
                return SafetyTier.LOW_SENSITIVITY;
            }
            if (dedicatedLockTap && (direction == null || direction.isEmpty())) {
                return SafetyTier.LOW_SENSITIVITY;
            }
            return SafetyTier.HIGH_SENSITIVITY;
        }
        if (resolvedAction.startsWith("lynk_")) {
            String verifiedLabel = WatchProtocol.lynkControlLabel(lynkLabels, controlStates, resolvedAction);
            if ("寻车".equals(verifiedLabel)
                    || "空调".equals(verifiedLabel)
                    || "开空调".equals(verifiedLabel)
                    || "关空调".equals(verifiedLabel)) {
                return SafetyTier.LOW_SENSITIVITY;
            }
            return SafetyTier.HIGH_SENSITIVITY;
        }
        return SafetyTier.HIGH_SENSITIVITY;
    }

    static Resolution resolveControlTarget(ParsedRequest request,
                                           String brand,
                                           List<String> mapped,
                                           Map<String, String> controlDirections,
                                           Set<String> tapActions,
                                           JSONObject lynkLabels,
                                           JSONObject controlStates) {
        if (request == null || request.kind() != Kind.CONTROL) {
            return Resolution.invalid();
        }
        String target = request.targetAction();
        if (!WatchProtocol.isKnownActionId(target)) {
            return Resolution.invalid();
        }
        List<String> safeMapped = mapped == null ? Collections.<String>emptyList() : mapped;
        Map<String, String> safeDirs = controlDirections == null
                ? Collections.<String, String>emptyMap() : controlDirections;
        Set<String> safeTaps = tapActions == null ? Collections.<String>emptySet() : tapActions;
        boolean lynkBrand = "LYNKCO".equals(brand);

        if ("climate".equals(target)) {
            String chosen = "climate";
            if (safeMapped.contains("climate")) {
                chosen = "climate";
            } else if (safeMapped.contains("climate_toggle")) {
                chosen = "climate_toggle";
            } else if (lynkBrand) {
                String lynkClimate = findLynkSlot(safeMapped, lynkLabels, controlStates, "空调", "开空调", "关空调");
                if (!lynkClimate.isEmpty()) chosen = lynkClimate;
            }
            SafetyTier tier = classifySafety(chosen, safeDirs.get(chosen), safeTaps.contains(chosen),
                    lynkLabels, controlStates);
            return Resolution.dispatch(chosen, tier);
        }

        if ("find".equals(target)) {
            String chosen = "find";
            if (safeMapped.contains("find")) {
                chosen = "find";
            } else if (safeMapped.contains("li_left")
                    && WatchProtocol.isFindCompanionLabel(WatchProtocol.customControlLabel(lynkLabels, "li_left"))) {
                chosen = "li_left";
            } else if (lynkBrand) {
                String lynkFind = findLynkSlot(safeMapped, lynkLabels, controlStates, "寻车");
                if (!lynkFind.isEmpty()) chosen = lynkFind;
            }
            SafetyTier tier = classifySafety(chosen, safeDirs.get(chosen), safeTaps.contains(chosen),
                    lynkLabels, controlStates);
            return Resolution.dispatch(chosen, tier);
        }

        if ("lock".equals(target)) {
            boolean dedicatedLock = safeMapped.contains("unlock") || safeTaps.contains("lock");
            if (safeMapped.contains("lock")) {
                String dir = safeDirs.get("lock");
                if (request.lockOnly() && "unlock".equals(dir) && !dedicatedLock) {
                    return Resolution.alreadySatisfied("车辆已上锁");
                }
                SafetyTier tier = classifySafety("lock", dir, dedicatedLock, lynkLabels, controlStates);
                return Resolution.dispatch("lock", tier);
            }
            if (lynkBrand) {
                String lynkLockOnly = findLynkSlot(safeMapped, lynkLabels, controlStates, "上锁");
                if (!lynkLockOnly.isEmpty()) {
                    return Resolution.dispatch(lynkLockOnly, SafetyTier.HIGH_SENSITIVITY);
                }
                if (request.lockOnly() && !findLynkSlot(safeMapped, lynkLabels, controlStates, "解锁").isEmpty()) {
                    return Resolution.alreadySatisfied("车辆已上锁");
                }
                String lynkToggle = findLynkSlot(safeMapped, lynkLabels, controlStates, "车锁");
                if (!lynkToggle.isEmpty()) {
                    return Resolution.dispatch(lynkToggle, SafetyTier.HIGH_SENSITIVITY);
                }
            }
            return Resolution.dispatch("lock", SafetyTier.HIGH_SENSITIVITY);
        }

        if ("unlock".equals(target) && !safeMapped.contains("unlock")) {
            if (safeMapped.contains("lock") && !safeTaps.contains("lock")) {
                String dir = safeDirs.get("lock");
                if ("lock".equals(dir)) {
                    return Resolution.alreadySatisfied("车辆已解锁");
                }
                return Resolution.dispatch("lock", SafetyTier.HIGH_SENSITIVITY);
            }
            if (lynkBrand) {
                String lynkUnlock = findLynkSlot(safeMapped, lynkLabels, controlStates, "解锁", "车锁");
                if (!lynkUnlock.isEmpty()) {
                    return Resolution.dispatch(lynkUnlock, SafetyTier.HIGH_SENSITIVITY);
                }
            }
        }

        boolean dedicatedLock = "lock".equals(target) && (safeMapped.contains("unlock") || safeTaps.contains("lock"));
        SafetyTier tier = classifySafety(target, safeDirs.get(target), dedicatedLock, lynkLabels, controlStates);
        return Resolution.dispatch(target, tier);
    }

    static boolean shouldAutoExecutePrepare(Object phoneConfirmationRequired,
                                            boolean fromLongPress,
                                            boolean fromShortcut,
                                            boolean phoneConfirmation,
                                            SafetyTier shortcutSafetyTier) {
        if (!fromShortcut) {
            return WatchProtocol.shouldAutoExecutePrepare(
                    phoneConfirmationRequired, fromLongPress, phoneConfirmation);
        }
        if (phoneConfirmation) {
            return false;
        }
        if (shortcutSafetyTier != SafetyTier.LOW_SENSITIVITY) {
            return false;
        }
        return Boolean.FALSE.equals(phoneConfirmationRequired);
    }

    private static String findLynkSlot(List<String> mapped,
                                       JSONObject lynkLabels,
                                       JSONObject controlStates,
                                       String... acceptedLabels) {
        for (int i = 0; i < mapped.size(); i++) {
            String slot = mapped.get(i);
            if (slot == null || !slot.startsWith("lynk_")) continue;
            String verified = WatchProtocol.lynkControlLabel(lynkLabels, controlStates, slot);
            for (int j = 0; j < acceptedLabels.length; j++) {
                if (acceptedLabels[j].equals(verified)) {
                    return slot;
                }
            }
        }
        return "";
    }
}
