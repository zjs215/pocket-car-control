package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/**
 * Pure JVM policy, user-selectable 3-mode carrier store, rear-camera face-authentication policy,
 * tiered anti-mistouch confirmation resolver, multi-display Shizuku lockscreen gate,
 * swipe-up handle gesture classifier, 2-character micro-label formatter, and compact
 * rear-screen execution receipt mapper for Xiaomi 17 Pro / 18 Pro rear-screen enhancements.
 *
 * <p>Supports three selectable rear-screen carrier modes during the real-device verification window:
 * <ul>
 *   <li>{@link CarrierMode#SYSTEM_APP_CARD} (recommended default): registered into HyperOS
 *       rear-screen {@code "我的应用"} MAML card list, zero main-screen ongoing notification;</li>
 *   <li>{@link CarrierMode#WINDOW_OVERLAY}: pre-parked Shizuku rear-display interactive host
 *       Activity supporting wake-direct &amp; bottom swipe-up capsule (zero ongoing notification);</li>
 *   <li>{@link RearLockAuthMode}: {@link RearLockAuthMode#HIGH_RISK_FACE} (rear-camera face
 *       verification for elevated/high-risk lockscreen controls) vs.
 *       {@link RearLockAuthMode#ALL_ACTIONS_FACE} vs. {@link RearLockAuthMode#DIRECT_NO_FACE};</li>
 *   <li>{@link WakePresentation}: {@link WakePresentation#EXPANDED} vs.
 *       {@link WakePresentation#SWIPE_UP_HANDLE};</li>
 *   <li>{@link ConfirmMode}: {@link ConfirmMode#ALL_DOUBLE_TAP} vs.
 *       {@link ConfirmMode#HIGH_RISK_ONLY} vs. {@link ConfirmMode#SINGLE_TAP};</li>
 *   <li>{@code showButtonLabels}, {@code autoHealDismissed}, &amp; {@code quietShadeNotice}.</li>
 * </ul>
 */
final class XiaomiRearEnhancementPolicy {

    static final String KEY_CARRIER_MODE = "rear.card.carrierMode";
    static final String KEY_CONFIRM_MODE = "rear.card.confirmMode";
    static final String KEY_FACE_AUTH_SCENE = "rear.card.faceAuthScene";
    static final String KEY_LOCK_AUTH_MODE = "rear.card.lockAuthMode";
    static final String KEY_WAKE_PRESENTATION = "rear.card.wakePresentation";
    static final String KEY_SHOW_BUTTON_LABELS = "rear.card.showButtonLabels";
    static final String KEY_AUTO_HEAL_DISMISSED = "rear.card.autoHealDismissed";
    static final String KEY_QUIET_SHADE_NOTICE = "rear.card.quietShadeNotice";
    static final String KEY_AUTO_COLLAPSE_AFTER_VERIFIED = "rear.card.autoCollapseAfterVerified";

    static final long SENDING_FEEDBACK_HOLD_MS = 9_500L;
    static final long AUTO_COLLAPSE_AFTER_VERIFIED_DELAY_MS = 2_500L;
    static final long VERIFIED_FEEDBACK_HOLD_MS = 5_500L;
    static final long FAILURE_FEEDBACK_HOLD_MS = 6_500L;

    private XiaomiRearEnhancementPolicy() {}

    /**
     * User-selectable zero-notification rear-screen carrier mode (ongoing notification shade mode
     * {@code "native_card"} is permanently retired and automatically migrated to
     * {@link #SYSTEM_APP_CARD}).
     */
    enum CarrierMode {
        SYSTEM_APP_CARD(
                "system_app_card",
                "系统应用卡",
                "添加至系统背屏「我的应用」卡片列表，主屏不常驻通知，联动息屏显示（推荐）"),
        WINDOW_OVERLAY(
                "window_overlay",
                "无通知直显",
                "不常驻主屏通知栏 · 需 Shizuku 驱动背屏预驻留直显（支持底部上滑）");

        final String id;
        final String label;
        final String subtitle;

        CarrierMode(String id, String label, String subtitle) {
            this.id = id;
            this.label = label;
            this.subtitle = subtitle;
        }

        boolean requiresOngoingNotification() {
            return false;
        }

        boolean usesSystemAppCard() {
            return this == SYSTEM_APP_CARD;
        }

        boolean usesDirectRearOverlay() {
            return this == WINDOW_OVERLAY;
        }

        static CarrierMode fromId(String raw) {
            if (raw != null) {
                String trimmed = raw.trim();
                for (CarrierMode mode : values()) {
                    if (mode.id.equalsIgnoreCase(trimmed)) {
                        return mode;
                    }
                }
            }
            return SYSTEM_APP_CARD;
        }

        CarrierMode next() {
            CarrierMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * User-selectable trigger condition for rear-screen face recognition:
     * disabled vs. lockscreen-only vs. always (both unlocked and locked main screen).
     */
    enum RearFaceAuthScene {
        OFF(
                "off",
                "关闭",
                "不启用背屏面部识别，按点击防误触规则控车"),
        LOCKED_ONLY(
                "locked_only",
                "仅锁屏",
                "仅主屏锁定时需面部验证，主屏已解锁时直接控车"),
        ALWAYS(
                "always",
                "始终验证",
                "无论主屏是否解锁，背屏控车前均需面部验证");

        final String id;
        final String label;
        final String subtitle;

        RearFaceAuthScene(String id, String label, String subtitle) {
            this.id = id;
            this.label = label;
            this.subtitle = subtitle;
        }

        boolean isEnabled() {
            return this != OFF;
        }

        static RearFaceAuthScene fromId(String raw) {
            if (raw != null && !raw.trim().isEmpty()) {
                String trimmed = raw.trim();
                if ("all".equalsIgnoreCase(trimmed)) {
                    return ALWAYS;
                }
                if ("disabled".equalsIgnoreCase(trimmed) || "none".equalsIgnoreCase(trimmed)) {
                    return OFF;
                }
                if ("lock_only".equalsIgnoreCase(trimmed)) {
                    return LOCKED_ONLY;
                }
                for (RearFaceAuthScene scene : values()) {
                    if (scene.id.equalsIgnoreCase(trimmed)) {
                        return scene;
                    }
                }
            }
            return LOCKED_ONLY;
        }

        RearFaceAuthScene next() {
            RearFaceAuthScene[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * Rear-screen biometric action-scope tier powered by Xiaomi {@code trustservice}
     * rear-camera face authentication.
     */
    enum RearLockAuthMode {
        HIGH_RISK_FACE(
                "high_risk_face",
                "仅高风险动作",
                "解锁、尾门、车窗、启动需面部验证；锁车、寻车、空调直控"),
        ALL_ACTIONS_FACE(
                "all_face",
                "全部控车动作",
                "背屏所有车控按键点击后均需面部验证通过才执行"),
        DIRECT_NO_FACE(
                "direct_no_face",
                "关闭",
                "不启用背屏面部识别，按点击防误触规则控车");

        private static final RearLockAuthMode[] ACTIVE_ACTION_SCOPES = {
                HIGH_RISK_FACE,
                ALL_ACTIONS_FACE
        };

        final String id;
        final String label;
        final String subtitle;

        RearLockAuthMode(String id, String label, String subtitle) {
            this.id = id;
            this.label = label;
            this.subtitle = subtitle;
        }

        static RearLockAuthMode[] activeActionScopes() {
            return ACTIVE_ACTION_SCOPES.clone();
        }

        RearLockAuthMode normalizedActiveScope() {
            return this == ALL_ACTIONS_FACE ? ALL_ACTIONS_FACE : HIGH_RISK_FACE;
        }

        RearLockAuthMode nextActiveScope() {
            return normalizedActiveScope() == HIGH_RISK_FACE ? ALL_ACTIONS_FACE : HIGH_RISK_FACE;
        }

        static RearLockAuthMode fromId(String raw) {
            if (raw != null && !raw.trim().isEmpty()) {
                String trimmed = raw.trim();
                for (RearLockAuthMode mode : values()) {
                    if (mode.id.equalsIgnoreCase(trimmed)) {
                        return mode;
                    }
                }
            }
            return HIGH_RISK_FACE;
        }

        RearLockAuthMode next() {
            RearLockAuthMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * User-selectable default presentation when waking the rear display in
     * {@link CarrierMode#WINDOW_OVERLAY}: full cockpit vs. unobtrusive bottom swipe-up capsule.
     */
    enum WakePresentation {
        EXPANDED(
                "expanded",
                "点亮直显",
                "点亮背屏直接展开完整车控面板（下滑空白处或点「收起」可退回原生背屏）"),
        SWIPE_UP_HANDLE(
                "swipe_up",
                "底部上滑",
                "点亮默认停驻底部灵动上滑条，不遮挡时钟与原生应用卡，上滑或轻点即展开车控");

        final String id;
        final String label;
        final String subtitle;

        WakePresentation(String id, String label, String subtitle) {
            this.id = id;
            this.label = label;
            this.subtitle = subtitle;
        }

        boolean startsCollapsed() {
            return this == SWIPE_UP_HANDLE;
        }

        static WakePresentation fromId(String raw) {
            if (raw != null) {
                for (WakePresentation mode : values()) {
                    if (mode.id.equalsIgnoreCase(raw.trim())) {
                        return mode;
                    }
                }
            }
            return EXPANDED;
        }

        WakePresentation next() {
            WakePresentation[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    enum OverlayGesture {
        NONE,
        EXPAND,
        COLLAPSE,
        TAP
    }

    /**
     * User-selectable anti-mistouch confirmation tier on the rear display.
     */
    enum ConfirmMode {
        ALL_DOUBLE_TAP(
                "all_double",
                "全部双击",
                "所有动作 3.5 秒二次点击确认（默认最稳）"),
        HIGH_RISK_ONLY(
                "high_risk_only",
                "仅高风险双击",
                "锁车/寻车/空调单击即控，解锁/尾门/车窗/启动双击"),
        SINGLE_TAP(
                "single_tap",
                "单击直控",
                "单击立即下发车控指令（请注意防反扣与口袋误触）");

        final String id;
        final String label;
        final String subtitle;

        ConfirmMode(String id, String label, String subtitle) {
            this.id = id;
            this.label = label;
            this.subtitle = subtitle;
        }

        static ConfirmMode fromId(String raw, boolean legacyDoubleTapDefault) {
            if (raw != null && !raw.trim().isEmpty()) {
                for (ConfirmMode mode : values()) {
                    if (mode.id.equalsIgnoreCase(raw.trim())) {
                        return mode;
                    }
                }
            }
            return legacyDoubleTapDefault ? ALL_DOUBLE_TAP : SINGLE_TAP;
        }

        ConfirmMode next() {
            ConfirmMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * End-to-end execution lifecycle stage surfaced on the rear display.
     */
    enum ExecutionStage {
        IDLE,
        SENDING,
        RELAYING,
        HANDED_OFF,
        NEED_FLIP_UNLOCK,
        VERIFIED,
        FAILED,
        TIMEOUT_UNVERIFIED
    }

    record EnhancementOptions(
            CarrierMode carrierMode,
            ConfirmMode confirmMode,
            RearFaceAuthScene faceAuthScene,
            RearLockAuthMode lockAuthMode,
            WakePresentation wakePresentation,
            boolean showButtonLabels,
            boolean autoHealDismissed,
            boolean quietShadeNotice,
            boolean autoCollapseAfterVerified) {

        EnhancementOptions(
                CarrierMode carrierMode,
                ConfirmMode confirmMode,
                RearLockAuthMode lockAuthMode,
                WakePresentation wakePresentation,
                boolean showButtonLabels,
                boolean autoHealDismissed,
                boolean quietShadeNotice,
                boolean autoCollapseAfterVerified) {
            this(
                    carrierMode,
                    confirmMode,
                    lockAuthMode == RearLockAuthMode.DIRECT_NO_FACE
                            ? RearFaceAuthScene.OFF
                            : RearFaceAuthScene.LOCKED_ONLY,
                    lockAuthMode,
                    wakePresentation,
                    showButtonLabels,
                    autoHealDismissed,
                    quietShadeNotice,
                    autoCollapseAfterVerified);
        }

        EnhancementOptions(
                CarrierMode carrierMode,
                ConfirmMode confirmMode,
                WakePresentation wakePresentation,
                boolean showButtonLabels,
                boolean autoHealDismissed,
                boolean quietShadeNotice,
                boolean autoCollapseAfterVerified) {
            this(
                    carrierMode,
                    confirmMode,
                    RearFaceAuthScene.LOCKED_ONLY,
                    RearLockAuthMode.HIGH_RISK_FACE,
                    wakePresentation,
                    showButtonLabels,
                    autoHealDismissed,
                    quietShadeNotice,
                    autoCollapseAfterVerified);
        }

        EnhancementOptions(
                CarrierMode carrierMode,
                ConfirmMode confirmMode,
                WakePresentation wakePresentation,
                boolean showButtonLabels,
                boolean autoHealDismissed,
                boolean quietShadeNotice) {
            this(
                    carrierMode,
                    confirmMode,
                    RearFaceAuthScene.LOCKED_ONLY,
                    RearLockAuthMode.HIGH_RISK_FACE,
                    wakePresentation,
                    showButtonLabels,
                    autoHealDismissed,
                    quietShadeNotice,
                    false);
        }

        EnhancementOptions(
                CarrierMode carrierMode,
                ConfirmMode confirmMode,
                boolean showButtonLabels,
                boolean autoHealDismissed,
                boolean quietShadeNotice) {
            this(
                    carrierMode,
                    confirmMode,
                    RearFaceAuthScene.LOCKED_ONLY,
                    RearLockAuthMode.HIGH_RISK_FACE,
                    WakePresentation.EXPANDED,
                    showButtonLabels,
                    autoHealDismissed,
                    quietShadeNotice,
                    false);
        }

        static final EnhancementOptions DEFAULT = new EnhancementOptions(
                CarrierMode.SYSTEM_APP_CARD,
                ConfirmMode.ALL_DOUBLE_TAP,
                RearFaceAuthScene.LOCKED_ONLY,
                RearLockAuthMode.HIGH_RISK_FACE,
                WakePresentation.EXPANDED,
                false,
                true,
                false,
                false);

        boolean isAtDefault() {
            return carrierMode == CarrierMode.SYSTEM_APP_CARD
                    && confirmMode == ConfirmMode.ALL_DOUBLE_TAP
                    && faceAuthScene == RearFaceAuthScene.LOCKED_ONLY
                    && lockAuthMode == RearLockAuthMode.HIGH_RISK_FACE
                    && wakePresentation == WakePresentation.EXPANDED
                    && !showButtonLabels
                    && autoHealDismissed
                    && !quietShadeNotice
                    && !autoCollapseAfterVerified;
        }
    }

    static EnhancementOptions loadOptions(SharedPreferences prefs) {
        if (prefs == null) {
            return EnhancementOptions.DEFAULT;
        }
        CarrierMode carrier = CarrierMode.fromId(
                prefs.getString(KEY_CARRIER_MODE, CarrierMode.SYSTEM_APP_CARD.id));
        boolean legacyDoubleTap = prefs.getBoolean(XiaomiRearScreenModel.KEY_DOUBLE_TAP, true);
        ConfirmMode confirm = prefs.contains(KEY_CONFIRM_MODE)
                ? ConfirmMode.fromId(prefs.getString(KEY_CONFIRM_MODE, ""), legacyDoubleTap)
                : (legacyDoubleTap ? ConfirmMode.ALL_DOUBLE_TAP : ConfirmMode.SINGLE_TAP);
        RearLockAuthMode lockAuth = RearLockAuthMode.fromId(
                prefs.getString(KEY_LOCK_AUTH_MODE, RearLockAuthMode.HIGH_RISK_FACE.id));
        RearFaceAuthScene faceScene;
        if (prefs.contains(KEY_FACE_AUTH_SCENE)) {
            faceScene = RearFaceAuthScene.fromId(
                    prefs.getString(KEY_FACE_AUTH_SCENE, RearFaceAuthScene.LOCKED_ONLY.id));
            if (faceScene != RearFaceAuthScene.OFF && lockAuth == RearLockAuthMode.DIRECT_NO_FACE) {
                lockAuth = RearLockAuthMode.HIGH_RISK_FACE;
            }
        } else {
            faceScene = lockAuth == RearLockAuthMode.DIRECT_NO_FACE
                    ? RearFaceAuthScene.OFF
                    : RearFaceAuthScene.LOCKED_ONLY;
        }
        WakePresentation wakePresentation = WakePresentation.fromId(
                prefs.getString(KEY_WAKE_PRESENTATION, WakePresentation.EXPANDED.id));
        boolean showLabels = prefs.getBoolean(KEY_SHOW_BUTTON_LABELS, false);
        boolean autoHeal = prefs.getBoolean(KEY_AUTO_HEAL_DISMISSED, true);
        boolean quietShade = prefs.getBoolean(KEY_QUIET_SHADE_NOTICE, false);
        boolean autoCollapse = prefs.getBoolean(KEY_AUTO_COLLAPSE_AFTER_VERIFIED, false);
        return new EnhancementOptions(
                carrier, confirm, faceScene, lockAuth, wakePresentation, showLabels, autoHeal, quietShade, autoCollapse);
    }

    static void saveCarrierMode(SharedPreferences prefs, CarrierMode mode) {
        if (prefs != null && mode != null) {
            prefs.edit().putString(KEY_CARRIER_MODE, mode.id).apply();
        }
    }

    static void saveConfirmMode(SharedPreferences prefs, ConfirmMode mode) {
        if (prefs != null && mode != null) {
            prefs.edit()
                    .putString(KEY_CONFIRM_MODE, mode.id)
                    .putBoolean(XiaomiRearScreenModel.KEY_DOUBLE_TAP, mode != ConfirmMode.SINGLE_TAP)
                    .apply();
        }
    }

    static void saveFaceAuthScene(SharedPreferences prefs, RearFaceAuthScene scene) {
        if (prefs != null && scene != null) {
            SharedPreferences.Editor editor = prefs.edit().putString(KEY_FACE_AUTH_SCENE, scene.id);
            if (scene != RearFaceAuthScene.OFF) {
                RearLockAuthMode currentMode = RearLockAuthMode.fromId(
                        prefs.getString(KEY_LOCK_AUTH_MODE, RearLockAuthMode.HIGH_RISK_FACE.id));
                if (currentMode == RearLockAuthMode.DIRECT_NO_FACE) {
                    editor.putString(KEY_LOCK_AUTH_MODE, RearLockAuthMode.HIGH_RISK_FACE.id);
                }
            }
            editor.apply();
        }
    }

    static void saveLockAuthMode(SharedPreferences prefs, RearLockAuthMode mode) {
        if (prefs != null && mode != null) {
            SharedPreferences.Editor editor = prefs.edit().putString(KEY_LOCK_AUTH_MODE, mode.id);
            if (mode == RearLockAuthMode.DIRECT_NO_FACE) {
                editor.putString(KEY_FACE_AUTH_SCENE, RearFaceAuthScene.OFF.id);
            } else if (prefs.contains(KEY_FACE_AUTH_SCENE)) {
                RearFaceAuthScene existing = RearFaceAuthScene.fromId(
                        prefs.getString(KEY_FACE_AUTH_SCENE, RearFaceAuthScene.LOCKED_ONLY.id));
                if (existing == RearFaceAuthScene.OFF) {
                    editor.putString(KEY_FACE_AUTH_SCENE, RearFaceAuthScene.LOCKED_ONLY.id);
                }
            }
            editor.apply();
        }
    }

    static void saveWakePresentation(SharedPreferences prefs, WakePresentation mode) {
        if (prefs != null && mode != null) {
            prefs.edit().putString(KEY_WAKE_PRESENTATION, mode.id).apply();
        }
    }

    static void saveShowButtonLabels(SharedPreferences prefs, boolean showLabels) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_SHOW_BUTTON_LABELS, showLabels).apply();
        }
    }

    static void saveAutoHealDismissed(SharedPreferences prefs, boolean autoHeal) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_AUTO_HEAL_DISMISSED, autoHeal).apply();
        }
    }

    static void saveQuietShadeNotice(SharedPreferences prefs, boolean quietShade) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_QUIET_SHADE_NOTICE, quietShade).apply();
        }
    }

    static void saveAutoCollapseAfterVerified(SharedPreferences prefs, boolean autoCollapse) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_AUTO_COLLAPSE_AFTER_VERIFIED, autoCollapse).apply();
        }
    }

    /**
     * Evaluates whether a rear-screen control action requires rear-camera face authentication under
     * the configured {@link RearFaceAuthScene} ({@code OFF}, {@code LOCKED_ONLY}, or {@code ALWAYS})
     * and action scope ({@link RearLockAuthMode}).
     */
    static boolean requiresRearFaceAuth(
            boolean deviceLocked,
            boolean allowWhileLocked,
            RearFaceAuthScene faceAuthScene,
            RearLockAuthMode lockAuthMode,
            BrandConfig brand,
            CarAction action,
            ControlDirection direction) {
        if (action == null) {
            return false;
        }
        RearFaceAuthScene safeScene = faceAuthScene == null ? RearFaceAuthScene.LOCKED_ONLY : faceAuthScene;
        RearLockAuthMode safeMode = lockAuthMode == null ? RearLockAuthMode.HIGH_RISK_FACE : lockAuthMode;
        if (safeScene == RearFaceAuthScene.OFF || safeMode == RearLockAuthMode.DIRECT_NO_FACE) {
            return false;
        }
        if (deviceLocked) {
            if (!allowWhileLocked) {
                return false;
            }
        } else if (safeScene != RearFaceAuthScene.ALWAYS) {
            return false;
        }
        if (safeMode == RearLockAuthMode.ALL_ACTIONS_FACE) {
            return true;
        }
        if (action == CarAction.LOCK && direction == null) {
            return true;
        }
        LockedActionQueue.RiskTier tier = LockedActionQueue.classifyRisk(brand, action, direction);
        return tier != LockedActionQueue.RiskTier.L1_LOW;
    }

    /**
     * Preserved lockscreen-scoped helper delegating to {@link #requiresRearFaceAuth} with
     * {@link RearFaceAuthScene#LOCKED_ONLY}.
     */
    static boolean requiresFaceAuthWhileLocked(
            boolean deviceLocked,
            boolean allowWhileLocked,
            RearLockAuthMode lockAuthMode,
            BrandConfig brand,
            CarAction action,
            ControlDirection direction) {
        return requiresRearFaceAuth(
                deviceLocked,
                allowWhileLocked,
                RearFaceAuthScene.LOCKED_ONLY,
                lockAuthMode,
                brand,
                action,
                direction);
    }

    /**
     * Formats a single-line progressive-disclosure status conclusion for the rear face-recognition
     * setting row.
     */
    static String formatFaceAuthStatusHint(
            RearFaceAuthScene scene,
            RearLockAuthMode actionMode,
            boolean allowWhileLocked) {
        RearFaceAuthScene safeScene = scene == null ? RearFaceAuthScene.LOCKED_ONLY : scene;
        if (safeScene == RearFaceAuthScene.OFF) {
            return "已关闭 · 按点击防误触规则直接控车";
        }
        RearLockAuthMode activeScope = (actionMode == null ? RearLockAuthMode.HIGH_RISK_FACE : actionMode)
                .normalizedActiveScope();
        String scopeDesc = activeScope == RearLockAuthMode.ALL_ACTIONS_FACE
                ? "所有控车按键均需验证"
                : "解锁/尾门/车窗/启动需验证";
        if (safeScene == RearFaceAuthScene.LOCKED_ONLY) {
            if (!allowWhileLocked) {
                return "需开启「锁屏直接控车」后生效 · 主屏解锁免验证";
            }
            return "仅主屏锁定时验证 · " + scopeDesc;
        }
        if (!allowWhileLocked) {
            return "主屏解锁控车需验证（开启锁屏控车后锁屏亦生效）";
        }
        return "主屏解锁与锁屏均生效 · " + scopeDesc;
    }

    /**
     * Formats a compact health-summary badge for rear face recognition.
     */
    static String formatFaceAuthSummaryChip(
            RearFaceAuthScene scene,
            RearLockAuthMode actionMode) {
        RearFaceAuthScene safeScene = scene == null
                ? (actionMode == RearLockAuthMode.DIRECT_NO_FACE
                        ? RearFaceAuthScene.OFF
                        : RearFaceAuthScene.LOCKED_ONLY)
                : scene;
        if (safeScene == RearFaceAuthScene.OFF || actionMode == RearLockAuthMode.DIRECT_NO_FACE) {
            return "面部识别 关闭";
        }
        RearLockAuthMode activeScope = (actionMode == null ? RearLockAuthMode.HIGH_RISK_FACE : actionMode)
                .normalizedActiveScope();
        String scopeTag = activeScope == RearLockAuthMode.ALL_ACTIONS_FACE ? "全部" : "高风险";
        String sceneTag = safeScene == RearFaceAuthScene.ALWAYS ? "始终" : "仅锁屏";
        return "面部识别 " + sceneTag + "(" + scopeTag + ")";
    }

    static boolean shouldScheduleAutoCollapseAfterVerified(
            CarrierMode effectiveCarrierMode,
            WakePresentation wakePresentation,
            boolean autoCollapseEnabled,
            ExecutionStage stage,
            boolean currentlyCollapsed) {
        return effectiveCarrierMode == CarrierMode.WINDOW_OVERLAY
                && wakePresentation == WakePresentation.SWIPE_UP_HANDLE
                && autoCollapseEnabled
                && stage == ExecutionStage.VERIFIED
                && !currentlyCollapsed;
    }

    /**
     * Determines whether {@link XiaomiRearHostActivity} should be pre-parked onto the physical
     * secondary rear display right now (even if Display 1 is currently {@code STATE_OFF}) so the
     * task already exists in Display 1's task stack before Keyguard locks.
     */
    static boolean shouldPreParkDirectRearHost(
            CarrierMode effectiveCarrierMode,
            boolean hasHardwareRearDisplay,
            boolean shizukuReadyForRearHost,
            boolean deviceLocked) {
        return effectiveCarrierMode == CarrierMode.WINDOW_OVERLAY
                && hasHardwareRearDisplay
                && shizukuReadyForRearHost
                && !deviceLocked;
    }

    static OverlayGesture classifyOverlayVerticalGesture(
            boolean currentlyCollapsed,
            float dx,
            float dy,
            float touchSlopPx) {
        float safeSlop = Math.max(6f, touchSlopPx);
        float absDx = Math.abs(dx);
        float absDy = Math.abs(dy);
        if (currentlyCollapsed) {
            float swipeUpThreshold = Math.max(12f, safeSlop * 0.85f);
            if (dy <= -swipeUpThreshold && absDy >= absDx * 0.75f) {
                return OverlayGesture.EXPAND;
            }
            if (Math.hypot(dx, dy) <= safeSlop * 1.5f) {
                return OverlayGesture.EXPAND;
            }
            return OverlayGesture.NONE;
        }
        float swipeDownThreshold = Math.max(26f, safeSlop * 1.85f);
        if (dy >= swipeDownThreshold && absDy > absDx * 1.15f) {
            return OverlayGesture.COLLAPSE;
        }
        if (Math.hypot(dx, dy) <= safeSlop * 1.45f) {
            return OverlayGesture.TAP;
        }
        return OverlayGesture.NONE;
    }

    static final int MAX_COVERED_RESURFACE_PER_WAKE = 8;
    static final long MIN_COVERED_RESURFACE_COOLDOWN_MS = 220L;

    static boolean shouldExpandCollapsedOnMove(
            float rawDx,
            float rawDy,
            float touchSlopPx) {
        float safeSlop = Math.max(6f, touchSlopPx);
        float threshold = Math.max(10f, Math.min(20f, safeSlop * 0.65f));
        return rawDy <= -threshold && Math.abs(rawDy) >= Math.abs(rawDx) * 0.65f;
    }

    static boolean shouldSalvageCollapsedExpandOnCancel(
            float lastRawDx,
            float lastRawDy,
            long gestureDurationMs,
            float touchSlopPx) {
        if (gestureDurationMs < 0L || gestureDurationMs > 1_800L) {
            return false;
        }
        float absDx = Math.abs(lastRawDx);
        float absDy = Math.abs(lastRawDy);
        float salvageUpThreshold = Math.max(8f, Math.min(16f, Math.max(6f, touchSlopPx) * 0.5f));
        return lastRawDy <= -salvageUpThreshold && absDy >= absDx * 0.60f;
    }

    /**
     * Determines whether {@link XiaomiRearOverlayController} may elevate the pre-parked rear host
     * task via {@code setFocusedRootTask} / {@code moveTaskToFront}.
     *
     * <p>Strictly yields when the primary front display ({@code DEFAULT_DISPLAY}) is interactive so
     * foreground phone usage (such as calibrating proximity BLE keys in {@link MainActivity}) never
     * suffers cross-display focus stealing when both displays are simultaneously awake.
     */
    static boolean shouldAssertRearHostTopFocus(
            boolean hostSettledOnRear,
            boolean rearDisplayInteractive,
            boolean primaryDisplayInteractive,
            boolean hostCurrentlyResumed) {
        return hostSettledOnRear
                && rearDisplayInteractive
                && !primaryDisplayInteractive
                && !hostCurrentlyResumed;
    }

    static boolean shouldAutoResurfaceCoveredHost(
            boolean hostSettledOnRear,
            boolean rearDisplayInteractive,
            boolean hostSleeping,
            boolean hostCurrentlyResumed,
            int resurfaceCountThisWake,
            long elapsedSinceLastResurfaceMs) {
        return shouldAutoResurfaceCoveredHost(
                hostSettledOnRear,
                rearDisplayInteractive,
                false,
                hostSleeping,
                hostCurrentlyResumed,
                resurfaceCountThisWake,
                elapsedSinceLastResurfaceMs);
    }

    static boolean shouldAutoResurfaceCoveredHost(
            boolean hostSettledOnRear,
            boolean rearDisplayInteractive,
            boolean primaryDisplayInteractive,
            boolean hostSleeping,
            boolean hostCurrentlyResumed,
            int resurfaceCountThisWake,
            long elapsedSinceLastResurfaceMs) {
        return shouldAutoResurfaceCoveredHost(
                hostSettledOnRear,
                rearDisplayInteractive,
                primaryDisplayInteractive,
                hostSleeping,
                hostCurrentlyResumed,
                true,
                false,
                false,
                resurfaceCountThisWake,
                elapsedSinceLastResurfaceMs);
    }

    static boolean shouldAutoResurfaceCoveredHost(
            boolean hostSettledOnRear,
            boolean rearDisplayInteractive,
            boolean primaryDisplayInteractive,
            boolean hostSleeping,
            boolean hostCurrentlyResumed,
            boolean collapsedToCapsule,
            boolean yieldedToNativeRearThisWake,
            boolean userInteractingWithNativeRearCards,
            int resurfaceCountThisWake,
            long elapsedSinceLastResurfaceMs) {
        if (!hostSettledOnRear
                || !rearDisplayInteractive
                || primaryDisplayInteractive
                || hostSleeping
                || hostCurrentlyResumed
                || !collapsedToCapsule
                || yieldedToNativeRearThisWake
                || userInteractingWithNativeRearCards) {
            return false;
        }
        if (resurfaceCountThisWake >= MAX_COVERED_RESURFACE_PER_WAKE) {
            return false;
        }
        return elapsedSinceLastResurfaceMs < 0L
                || elapsedSinceLastResurfaceMs >= MIN_COVERED_RESURFACE_COOLDOWN_MS;
    }

    static boolean shouldYieldDirectHostOnUserCollapse(WakePresentation wakePresentation) {
        WakePresentation safe = wakePresentation == null ? WakePresentation.EXPANDED : wakePresentation;
        return safe == WakePresentation.EXPANDED;
    }

    static String formatSwipeHandleSummary(String title, String heroLine) {
        String rawHero = heroLine == null ? "" : heroLine.trim();
        if (!rawHero.isEmpty() && !rawHero.startsWith("--")) {
            int sep = rawHero.indexOf("·");
            String primary = (sep > 0 ? rawHero.substring(0, sep) : rawHero).trim();
            if (!primary.isEmpty() && primary.length() <= 12) {
                return "▴ 车控 · " + primary;
            }
        }
        String rawTitle = XiaomiRearScreenModel.stripInteractiveTitleIndicator(title);
        if (!rawTitle.isEmpty() && rawTitle.length() <= 6) {
            return "▴ " + rawTitle + " · 上滑控车";
        }
        return "▴ 上滑展开车控";
    }

    static boolean isLockedPrimaryOffForJump(
            boolean deviceLocked,
            boolean keyguardLocked,
            boolean primaryDisplayOff,
            boolean powerInteractive,
            boolean rearHardwarePresentAndInteractive) {
        if (!deviceLocked || !keyguardLocked || !primaryDisplayOff) {
            return false;
        }
        return !powerInteractive || rearHardwarePresentAndInteractive;
    }

    static boolean requiresDoubleTapForAction(
            ConfirmMode confirmMode,
            BrandConfig brand,
            CarAction action,
            ControlDirection direction) {
        ConfirmMode safe = confirmMode == null ? ConfirmMode.ALL_DOUBLE_TAP : confirmMode;
        if (safe == ConfirmMode.ALL_DOUBLE_TAP) {
            return true;
        }
        if (safe == ConfirmMode.SINGLE_TAP) {
            return false;
        }
        if (action == null) {
            return true;
        }
        if (action == CarAction.LOCK && direction == null) {
            return true;
        }
        LockedActionQueue.RiskTier tier = LockedActionQueue.classifyRisk(brand, action, direction);
        return tier != LockedActionQueue.RiskTier.L1_LOW;
    }

    /**
     * Resolves the effective lockscreen high-risk continuation policy for rear-screen taps.
     *
     * <p>When a rear-screen tap is allowed while locked and has already passed explicit rear-screen
     * verification (double-tap or rear-camera face auth), {@link LockedActionQueue.HighRiskMode#CONFIRM_AFTER_UNLOCK}
     * upgrades to {@link LockedActionQueue.HighRiskMode#AUTO_ON_UNLOCK} regardless of whether
     * Shizuku offscreen jump is active: with Shizuku ready it executes silently offscreen, and
     * without Shizuku flipping the phone and passing system Keyguard unlock resumes immediately
     * without popping up a redundant post-unlock Pocket Car Control confirmation. Explicit
     * {@link LockedActionQueue.HighRiskMode#UNLOCKED_ONLY} and unverified single-tap triggers keep
     * their safety gates intact.
     */
    static LockedActionQueue.HighRiskMode resolveEffectiveJumpHighRiskMode(
            LockedActionQueue.HighRiskMode userHighRiskMode,
            boolean rearOrigin,
            boolean rearAllowWhileLocked,
            boolean rearDoubleTapVerified,
            boolean shizukuJumpReadyForLockedRear) {
        LockedActionQueue.HighRiskMode safe = userHighRiskMode == null
                ? LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK
                : userHighRiskMode;
        if (!rearOrigin
                || !rearAllowWhileLocked
                || !rearDoubleTapVerified) {
            return safe;
        }
        if (safe == LockedActionQueue.HighRiskMode.UNLOCKED_ONLY) {
            return LockedActionQueue.HighRiskMode.UNLOCKED_ONLY;
        }
        return LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK;
    }

    static boolean shouldSuppressFrontScreenWakeOnLockedFallback(
            boolean rearOrigin,
            boolean primaryDisplayOff,
            boolean rearHardwareInteractive) {
        return rearOrigin && primaryDisplayOff && rearHardwareInteractive;
    }

    /**
     * Resolves the effective rear-screen carrier mode at runtime.
     *
     * <p>When {@link CarrierMode#WINDOW_OVERLAY} is selected without an active Shizuku rear host,
     * falls back exclusively to zero-notification {@link CarrierMode#SYSTEM_APP_CARD} (never
     * posting the retired ongoing notification {@code 70588}).
     */
    static CarrierMode resolveEffectiveCarrierMode(
            CarrierMode requestedMode,
            boolean shizukuReadyForRearHost,
            boolean directHostFailedOnCurrentWake) {
        return resolveEffectiveCarrierMode(
                requestedMode, shizukuReadyForRearHost, directHostFailedOnCurrentWake, false);
    }

    static CarrierMode resolveEffectiveCarrierMode(
            CarrierMode requestedMode,
            boolean shizukuReadyForRearHost,
            boolean directHostFailedOnCurrentWake,
            boolean systemCardRegistered) {
        CarrierMode safe = requestedMode == null ? CarrierMode.SYSTEM_APP_CARD : requestedMode;
        if (safe == CarrierMode.WINDOW_OVERLAY
                && (!shizukuReadyForRearHost || directHostFailedOnCurrentWake)) {
            return CarrierMode.SYSTEM_APP_CARD;
        }
        return safe;
    }

    static boolean isFallbackToNativeCardActive(
            CarrierMode requestedMode,
            boolean shizukuReadyForRearHost,
            boolean directHostFailedOnCurrentWake) {
        return false;
    }

    static boolean isDirectOverlayFallbackActive(
            CarrierMode requestedMode,
            boolean shizukuReadyForRearHost,
            boolean directHostFailedOnCurrentWake) {
        return requestedMode == CarrierMode.WINDOW_OVERLAY
                && (!shizukuReadyForRearHost || directHostFailedOnCurrentWake);
    }

    static boolean isShizukuSnapshotReadyForRearHost(ShizukuJump.PrereqSnapshot snap) {
        if (snap == null) return false;
        return snap.sdkInt() >= 34
                && snap.serviceRunning()
                && !snap.preV11()
                && snap.serviceVersion() >= ShizukuJump.MIN_SERVICE_VERSION
                && snap.authorized()
                && (snap.serviceUid() == ShizukuJump.ADB_SHELL_UID || snap.serviceUid() == 0);
    }

    static String formatDirectHostFallbackBanner(
            ShizukuJump.PrereqSnapshot snap,
            boolean directHostFailedOnCurrentWake) {
        return formatDirectHostFallbackBanner(snap, directHostFailedOnCurrentWake, false);
    }

    static String formatDirectHostFallbackBanner(
            ShizukuJump.PrereqSnapshot snap,
            boolean directHostFailedOnCurrentWake,
            boolean systemCardRegistered) {
        String targetLabel = "「系统应用卡」通道";
        if (directHostFailedOnCurrentWake) {
            return "系统拦截了副屏直显窗口，已自动回退" + targetLabel + "显示 · 查看排查引导 ›";
        }
        if (snap == null) {
            return "无通知直显需 Shizuku 运行并授权 · 当前已自动回退" + targetLabel + " ›";
        }
        switch (snap.state()) {
            case NOT_INSTALLED:
                return "无通知直显需安装并启动 Shizuku · 当前已自动回退" + targetLabel + " ›";
            case NOT_RUNNING:
                return "无通知直显需启动 Shizuku 服务 · 当前已自动回退" + targetLabel + " ›";
            case UNAUTHORIZED:
                return "无通知直显需在 Shizuku 授权口袋车控 · 当前已自动回退" + targetLabel + " ›";
            case OUTDATED_SERVICE:
                return "无通知直显需升级至 Shizuku 13+ · 当前已自动回退" + targetLabel + " ›";
            case NON_ADB_MODE:
                return "无通知直显需以无线调试/ADB 启动 Shizuku · 当前已自动回退" + targetLabel + " ›";
            default:
                if (isShizukuSnapshotReadyForRearHost(snap)) {
                    return "";
                }
                return "无通知直显需 Shizuku 运行并授权 · 当前已自动回退" + targetLabel + " ›";
        }
    }

    static boolean shouldAutoHealShadeDismissed(
            CarrierMode carrierMode,
            boolean autoHealEnabled,
            boolean shadeDismissed,
            boolean rearJustWoke,
            boolean telemetrySignatureAdvanced) {
        return false;
    }

    static String formatMicroSlotLabel(
            PhoneCockpitCard.TileModel tile,
            boolean twoWheel,
            boolean waitingSecondTap) {
        if (tile == null) return "";
        if (XiaomiRearScreenModel.isSwitchVehicleTile(tile)) return XiaomiRearScreenModel.SWITCH_VEHICLE_SHORT_LABEL;
        if (XiaomiRearScreenModel.isRefreshTile(tile)) return XiaomiRearScreenModel.REFRESH_SHORT_LABEL;
        if (waitingSecondTap) return "确认";
        CarAction action = tile.slotAction();
        CarAction semantic = tile.iconAction() != null ? tile.iconAction() : action;
        String sub = tile.subtitle() == null ? "" : tile.subtitle().trim();
        String raw = tile.label() == null ? "" : tile.label().trim();
        if (action == CarAction.UNLOCK || action == CarAction.LYNK_UNLOCK || semantic == CarAction.UNLOCK) {
            return "解锁";
        }
        if (action == CarAction.LOCK || semantic == CarAction.LOCK) {
            if ("当前未锁".equals(sub) || "未上锁".equals(sub)) {
                return "锁车";
            }
            if ("已上锁".equals(sub)) {
                return "解锁";
            }
            if (raw.contains("解") || raw.contains("开锁")) {
                return "解锁";
            }
            if (raw.contains("闭") || raw.contains("上锁") || raw.contains("落锁") || raw.contains("锁车")) {
                return "锁车";
            }
            return tile.unlockedIcon() ? "锁车" : "车锁";
        }
        if (semantic != null) {
            switch (semantic) {
                case FIND:
                    if ("闪灯".equals(raw) || "双闪".equals(raw)) return "闪灯";
                    if ("鸣笛".equals(raw) || "喇叭".equals(raw)) return "鸣笛";
                    return "寻车";
                case CLIMATE:
                case CLIMATE_TOGGLE:
                    if ("开空调".equals(raw) || "开启空调".equals(raw)) return "开空调";
                    if ("关空调".equals(raw) || "关闭空调".equals(raw)) return "关空调";
                    return "空调";
                case TRUNK:
                    if (twoWheel || raw.contains("座桶")) return "座桶";
                    if ("开后备箱".equals(raw) || "开启后备箱".equals(raw) || "打开后备箱".equals(raw)
                            || "开尾门".equals(raw)) {
                        return "开尾门";
                    }
                    if ("关后备箱".equals(raw) || "关闭后备箱".equals(raw) || "关尾门".equals(raw)) {
                        return "关尾门";
                    }
                    return "尾门";
                case LI_FRUNK:
                    return "前备";
                case WINDOW_VENT:
                    return "透气";
                case WINDOW_OPEN:
                case WINDOW_TOGGLE:
                case LYNK_WINDOW:
                    return "车窗";
                case SUNROOF:
                    return raw.contains("遮阳") ? "遮阳" : "天窗";
                case ENGINE:
                    if (twoWheel || raw.contains("电源") || raw.contains("开关机")) {
                        return "电源";
                    }
                    return raw.contains("熄火") ? "熄火" : "启动";
                case LI_REMOTE:
                    return "临权";
                case SENTRY:
                    return raw.contains("守卫") ? "守卫" : "哨兵";
                case HEAT:
                    return raw.contains("备车") ? "备车" : "升温";
                case COOL:
                    return "降温";
                case DEFROST:
                    return "除霜";
                case PURIFY:
                    return "净化";
                case CHARGE_PORT:
                    return "充电";
                case LI_WHEEL:
                    return "盘热";
                case LI_LEFT:
                    return "左门";
                case LI_RIGHT:
                    return "右门";
                default:
                    break;
            }
        }
        String compact = XiaomiRearScreenModel.compactActionLabel(raw);
        return compact.length() > 2 ? compact.substring(0, 2) : compact;
    }

    static String formatCompactRearDispatchResult(
            String rawState,
            String rawNote,
            String actionLabel,
            boolean brandRequiresForeground,
            boolean officialAppConfirmRequired,
            boolean foregroundSwitchEnabled,
            ShizukuJump.PrereqSnapshot shizukuSnap) {
        String shortAct = shortenActionName(actionLabel);
        String state = rawState == null ? "" : rawState.trim();
        String note = rawNote == null ? "" : rawNote.trim();

        if ("dispatched".equals(state)) {
            if (!foregroundSwitchEnabled && isAutoLearnedForegroundPromptNote(note)) {
                return "请在主屏开启允许跳转";
            }
            if (officialAppConfirmRequired) {
                return "请翻转在官方App确认";
            }
            if (brandRequiresForeground) {
                return "已接力「" + shortAct + "」待回传";
            }
            return "已发「" + shortAct + "」待回传";
        }

        if ("waiting_unlock".equals(state)) {
            if (note.contains("正在尝试锁屏跳转") || note.contains("无打扰临时屏")) {
                return "虚拟屏接力「" + shortAct + "」…";
            }
            if (officialAppConfirmRequired) {
                return "已就绪·请翻转确认";
            }
            if (brandRequiresForeground && foregroundSwitchEnabled) {
                if (shizukuSnap != null) {
                    switch (shizukuSnap.state()) {
                        case NOT_INSTALLED:
                            return "无Shizuku·请翻转解锁";
                        case NOT_RUNNING:
                            return "Shizuku未运行·请翻转";
                        case UNAUTHORIZED:
                            return "Shizuku未授权·请翻转";
                        case READY:
                            if (!shizukuSnap.jumpSwitchEnabled()) {
                                return "未开增强·请翻转解锁";
                            }
                            break;
                        default:
                            break;
                    }
                }
            }
            return "已入队·请翻转解锁";
        }

        if ("blocked".equals(state)) {
            if (!foregroundSwitchEnabled && (brandRequiresForeground || note.contains("允许跳转官方"))) {
                return "请在主屏开启允许跳转";
            }
            if (note.contains("仅亮屏解锁态可用")) {
                return "高风险需翻转解锁操作";
            }
            if (note.contains("强制停止") || note.contains("未在后台运行")) {
                return "请先点开一次官方App";
            }
            if (note.contains("语音操作等待确认")) {
                return "有语音确认待处理";
            }
            if (note.contains("不可点击")) {
                return "官方按钮暂不可点击";
            }
        }

        if (!note.isEmpty()) {
            return compactRawNote(note, 14);
        }
        return shortAct + " · " + (state.isEmpty() ? "未生效" : state);
    }

    static boolean isAutoLearnedForegroundPromptNote(String rawNote) {
        return rawNote != null && rawNote.contains("允许跳转官方");
    }

    static ExecutionStage classifyRearDispatchStage(
            String rawState,
            String rawNote,
            boolean officialAppConfirmRequired,
            boolean foregroundSwitchEnabled) {
        String state = rawState == null ? "" : rawState.trim();
        String note = rawNote == null ? "" : rawNote.trim();
        if ("dispatched".equals(state)) {
            if (!foregroundSwitchEnabled && isAutoLearnedForegroundPromptNote(note)) {
                return ExecutionStage.NEED_FLIP_UNLOCK;
            }
            return officialAppConfirmRequired
                    ? ExecutionStage.NEED_FLIP_UNLOCK
                    : ExecutionStage.HANDED_OFF;
        }
        if ("waiting_unlock".equals(state)) {
            return (note.contains("正在尝试锁屏跳转") || note.contains("无打扰临时屏"))
                    ? ExecutionStage.RELAYING
                    : ExecutionStage.NEED_FLIP_UNLOCK;
        }
        if ("blocked".equals(state)
                && ((!foregroundSwitchEnabled && isAutoLearnedForegroundPromptNote(note))
                        || note.contains("仅亮屏解锁态可用")
                        || note.contains("翻转"))) {
            return ExecutionStage.NEED_FLIP_UNLOCK;
        }
        return ExecutionStage.FAILED;
    }

    static String formatCompactObservationOutcome(
            ExecutionStage stage,
            String actionLabel,
            String rawDetail) {
        String shortAct = shortenActionName(actionLabel);
        if (stage == null) return "";
        switch (stage) {
            case SENDING:
                return "执行「" + shortAct + "」中…";
            case RELAYING:
                return "虚拟屏接力「" + shortAct + "」…";
            case HANDED_OFF:
                return "已接力「" + shortAct + "」待回传";
            case NEED_FLIP_UNLOCK:
                if (rawDetail != null && rawDetail.contains("Shizuku")) {
                    return compactRawNote(rawDetail, 14);
                }
                return "请翻转手机解锁确认";
            case VERIFIED:
                return "✓ 已完成「" + shortAct + "」";
            case FAILED:
                String reason = (rawDetail == null || rawDetail.trim().isEmpty())
                        ? "官方返回失败"
                        : compactRawNote(rawDetail.trim(), 10);
                return "✗ " + reason;
            case TIMEOUT_UNVERIFIED:
                return "已发送·请核对车况";
            default:
                return "";
        }
    }

    static long holdDurationForStage(ExecutionStage stage) {
        if (stage == null) return 4_000L;
        switch (stage) {
            case SENDING:
            case RELAYING:
            case HANDED_OFF:
                return SENDING_FEEDBACK_HOLD_MS;
            case VERIFIED:
            case TIMEOUT_UNVERIFIED:
                return VERIFIED_FEEDBACK_HOLD_MS;
            case FAILED:
            case NEED_FLIP_UNLOCK:
                return FAILURE_FEEDBACK_HOLD_MS;
            default:
                return 4_000L;
        }
    }

    static int subtitleColorForStage(ExecutionStage stage, boolean pendingSecondTap) {
        if (pendingSecondTap) {
            return 0xFFFFD166;
        }
        if (stage == null) {
            return 0xB8FFFFFF;
        }
        switch (stage) {
            case VERIFIED:
                return 0xFF5EEAD4;
            case FAILED:
            case NEED_FLIP_UNLOCK:
                return 0xFFFFB4A2;
            case SENDING:
            case RELAYING:
            case HANDED_OFF:
                return 0xFF93C5FD;
            default:
                return 0xB8FFFFFF;
        }
    }

    static String subtitleColorHexForStage(ExecutionStage stage, boolean pendingSecondTap) {
        int argb = subtitleColorForStage(stage, pendingSecondTap);
        return String.format("#%08X", argb);
    }

    static int mamlSlotStateCode(XiaomiRearScreenModel.SlotVisualState state) {
        if (state == null) return 3;
        switch (state) {
            case READY_IDLE:
                return 0;
            case ACTIVE:
                return 1;
            case CONFIRM_WAIT:
                return 2;
            case DISABLED:
            default:
                return 3;
        }
    }

    static String shortenActionName(String label) {
        if (label == null || label.trim().isEmpty()) return "车控";
        String clean = XiaomiRearScreenModel.compactActionLabel(label.trim());
        return clean.length() > 4 ? clean.substring(0, 4) : clean;
    }

    private static String compactRawNote(String raw, int maxCodePoints) {
        if (raw == null) return "";
        String s = raw.trim();
        int paren = s.indexOf('（');
        if (paren > 4) {
            s = s.substring(0, paren).trim();
        }
        int count = s.codePointCount(0, s.length());
        if (count <= maxCodePoints) {
            return s;
        }
        int endIdx = s.offsetByCodePoints(0, Math.max(1, maxCodePoints - 1));
        return s.substring(0, endIdx) + "…";
    }
}
