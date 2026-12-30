package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

/**
 * Universal zero-hardcoding official widget dormancy / force-stop ({@link ApplicationInfo#FLAG_STOPPED})
 * detection, on-demand wake-up + auto-refresh self-healing, and safety-isolated control recovery policy
 * shared across all built-in and external brand packs.
 *
 * <p>Enforces three strict safety isolation guardrails:
 * <ol>
 *     <li><b>Preserve normal {@code 0ms click -> +180ms launch} &amp; healthy silent control</b>:
 *     Healthy background-direct brands execute with zero foreground jump; {@code foregroundLaunch: true}
 *     brands (such as Chery / Exeed / Jetour / iCAR) keep their native {@code 0ms} static-receiver click
 *     followed by {@code +180ms} Activity launch unless the package is explicitly {@code FLAG_STOPPED}.</li>
 *     <li><b>Exempt read-only &amp; auto-push refreshless widgets</b>: Read-only packs and cards without
 *     a manual refresh trigger are excluded from wake-up self-healing.</li>
 *     <li><b>Never blindly re-click vehicle controls on {@code 5s 帧rev+0} timeout, and never pop onto
 *     the main display while locked / screen-off / BLE proximity</b>: Control {@code 5s} zero-frame
 *     timeouts only diagnose dormancy and optionally wake + refresh telemetry; post-wake control
 *     dispatch re-verifies directional state to prevent reverse-toggling.</li>
 * </ol>
 */
final class OfficialWidgetWakePolicy {
    static final int APP_INFO_FLAG_STOPPED = ApplicationInfo.FLAG_STOPPED;
    static final long PROVIDER_NUDGE_AFTER_WAKE_MS = 800L;
    static final long WAKE_SETTLE_DELAY_MS = 1_800L;
    static final long POST_WAKE_LOADING_GRACE_MS = 700L;
    static final long POST_WAKE_REFRESH_TIMEOUT_MS = 6_500L;
    static final long WAKE_COOLDOWN_MS = 20_000L;
    static final long OFFSCREEN_WAKE_DISPLAY_HOLD_MS = 3_800L;
    static final long MAX_REFRESH_RECOVERY_EXTENSION_MS =
            ShizukuJump.PREPARE_MS + WAKE_SETTLE_DELAY_MS + POST_WAKE_REFRESH_TIMEOUT_MS;

    private OfficialWidgetWakePolicy() {}

    static final class PackageRuntimeState {
        static final PackageRuntimeState UNKNOWN =
                new PackageRuntimeState(false, false, false, true, false);

        private final boolean installed;
        private final boolean forceStopped;
        private final boolean hasProviderInfo;
        private final boolean providerExported;
        private final boolean providerPermissionLocked;

        PackageRuntimeState(
                boolean installed,
                boolean forceStopped,
                boolean hasProviderInfo,
                boolean providerExported,
                boolean providerPermissionLocked) {
            this.installed = installed;
            this.forceStopped = forceStopped;
            this.hasProviderInfo = hasProviderInfo;
            this.providerExported = providerExported;
            this.providerPermissionLocked = providerPermissionLocked;
        }

        boolean installed() {
            return installed;
        }

        boolean forceStopped() {
            return installed && forceStopped;
        }

        boolean hasProviderInfo() {
            return hasProviderInfo;
        }

        boolean providerExported() {
            return providerExported;
        }

        boolean providerPermissionLocked() {
            return providerPermissionLocked;
        }

        boolean isProviderBroadcastLocked() {
            return hasProviderInfo && (!providerExported || providerPermissionLocked);
        }
    }

    enum DormancyReason {
        NONE,
        FORCE_STOPPED,
        NO_FRAME_TIMEOUT
    }

    enum WakeChannel {
        NONE,
        SHIZUKU_OFFSCREEN,
        FOREGROUND_LAUNCHER
    }

    enum RefreshPreWakeDecision {
        NONE,
        WAKE_AND_REFRESH
    }

    enum RefreshTimeoutDecision {
        FINISH_TIMEOUT,
        WAKE_AND_RETRY_ONCE
    }

    enum ControlPreWakeDecision {
        NONE,
        PRE_WAKE_THEN_CLICK
    }

    enum PostWakeControlCheck {
        PROCEED_CLICK,
        ALREADY_AT_TARGET_DIRECTION,
        ABORT_UNUSABLE_OR_CHANGED
    }

    static PackageRuntimeState fromPackageMetadata(
            boolean installed,
            int appInfoFlags,
            boolean hasProviderInfo,
            boolean providerExported,
            String providerPermission) {
        if (!installed) {
            return PackageRuntimeState.UNKNOWN;
        }
        boolean stopped = (appInfoFlags & APP_INFO_FLAG_STOPPED) != 0;
        boolean permLocked = hasProviderInfo
                && providerPermission != null
                && !providerPermission.trim().isEmpty();
        boolean exported = !hasProviderInfo || providerExported;
        return new PackageRuntimeState(true, stopped, hasProviderInfo, exported, permLocked);
    }

    static PackageRuntimeState inspect(Context context, String packageName, ComponentName provider) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) {
            return PackageRuntimeState.UNKNOWN;
        }
        String pkg = packageName.trim();
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return PackageRuntimeState.UNKNOWN;
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if (ai == null) return PackageRuntimeState.UNKNOWN;
            boolean hasProvider = false;
            boolean exported = true;
            String permission = "";
            if (provider != null) {
                try {
                    ActivityInfo ri = pm.getReceiverInfo(provider, 0);
                    if (ri != null) {
                        hasProvider = true;
                        exported = ri.exported;
                        permission = ri.permission == null ? "" : ri.permission;
                    }
                } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                    // Provider metadata is optional; ApplicationInfo.FLAG_STOPPED remains authoritative.
                }
            }
            return fromPackageMetadata(true, ai.flags, hasProvider, exported, permission);
        } catch (PackageManager.NameNotFoundException notInstalled) {
            return PackageRuntimeState.UNKNOWN;
        } catch (RuntimeException pmFailure) {
            return PackageRuntimeState.UNKNOWN;
        }
    }

    static DormancyReason resolveDormancyReason(
            PackageRuntimeState pkgState,
            long noFrameDormantAtRevision,
            long currentRevision) {
        if (pkgState != null && pkgState.forceStopped()) {
            return DormancyReason.FORCE_STOPPED;
        }
        if (noFrameDormantAtRevision >= 0L
                && currentRevision >= 0L
                && currentRevision <= noFrameDormantAtRevision) {
            return DormancyReason.NO_FRAME_TIMEOUT;
        }
        return DormancyReason.NONE;
    }

    static boolean shouldClearNoFrameDormancy(long noFrameDormantAtRevision, long currentRevision) {
        return noFrameDormantAtRevision >= 0L && currentRevision > noFrameDormantAtRevision;
    }

    /**
     * Strictly distinguishes {@code 帧rev+0} (zero {@code RemoteViews} frames returned -> official
     * background service or dynamic receiver dormant / force-stopped) from {@code 帧rev>0}
     * (official process is alive and redrew the card, even if cloud timestamp stayed unchanged).
     */
    static boolean shouldRecordNoFrameDormancy(
            boolean timedOut,
            long startRevision,
            long endRevision,
            boolean waitingForButton,
            boolean setupBroadcastFallback,
            boolean officialConfirmationVisible,
            boolean hasOfficialFailure) {
        return timedOut
                && !waitingForButton
                && !setupBroadcastFallback
                && !officialConfirmationVisible
                && !hasOfficialFailure
                && startRevision >= 0L
                && endRevision <= startRevision;
    }

    /**
     * Guardrail 2: Excludes read-only packs (e.g. Deepal v1 read-only, Feifan, Ford) and auto-push
     * refreshless widgets (e.g. OnStar cards without a refresh button).
     */
    static boolean isCardEligibleForRefreshWake(
            boolean readOnlyBrand,
            boolean hasBoundCard,
            boolean needsConfiguration,
            boolean officialConfirmationVisible,
            boolean hasRefreshButton,
            boolean isLynkNormalLayout,
            boolean showsSetupOrUnavailable) {
        if (readOnlyBrand || !hasBoundCard || needsConfiguration || officialConfirmationVisible) {
            return false;
        }
        return hasRefreshButton || isLynkNormalLayout || showsSetupOrUnavailable;
    }

    static boolean isWithinWakeCooldown(long lastWakeElapsedMs, long nowElapsedMs) {
        return lastWakeElapsedMs > 0L
                && nowElapsedMs >= lastWakeElapsedMs
                && (nowElapsedMs - lastWakeElapsedMs) < WAKE_COOLDOWN_MS;
    }

    static WakeChannel resolveRefreshWakeChannel(
            boolean userInitiatedForegroundRefresh,
            boolean proximityRefresh,
            boolean shizukuOffscreenReady,
            boolean phoneVisible,
            boolean screenInteractive,
            boolean keyguardLocked) {
        if (proximityRefresh) {
            return WakeChannel.NONE;
        }
        if (shizukuOffscreenReady) {
            return WakeChannel.SHIZUKU_OFFSCREEN;
        }
        if (userInitiatedForegroundRefresh && phoneVisible && screenInteractive && !keyguardLocked) {
            return WakeChannel.FOREGROUND_LAUNCHER;
        }
        return WakeChannel.NONE;
    }

    static WakeChannel resolveControlWakeChannel(
            boolean proximityEntry,
            boolean phoneWidgetEntry,
            boolean shizukuOffscreenReady,
            boolean phoneVisible,
            boolean screenInteractive,
            boolean keyguardLocked,
            boolean userForegroundOverrideWithOverlay) {
        if (proximityEntry) {
            return WakeChannel.NONE;
        }
        if (shizukuOffscreenReady) {
            return WakeChannel.SHIZUKU_OFFSCREEN;
        }
        if (!screenInteractive || keyguardLocked) {
            return WakeChannel.NONE;
        }
        if (phoneWidgetEntry && phoneVisible) {
            return WakeChannel.FOREGROUND_LAUNCHER;
        }
        if (userForegroundOverrideWithOverlay) {
            return WakeChannel.FOREGROUND_LAUNCHER;
        }
        return WakeChannel.NONE;
    }

    static RefreshPreWakeDecision evaluateRefreshPreWake(
            boolean cardEligible,
            DormancyReason dormancy,
            WakeChannel channel,
            boolean withinCooldown) {
        if (!cardEligible
                || dormancy == null
                || dormancy == DormancyReason.NONE
                || channel == null
                || channel == WakeChannel.NONE
                || withinCooldown) {
            return RefreshPreWakeDecision.NONE;
        }
        return RefreshPreWakeDecision.WAKE_AND_REFRESH;
    }

    static RefreshTimeoutDecision evaluateRefreshTimeoutRecovery(
            boolean cardEligible,
            boolean shouldRecordDormancy,
            boolean autoWakeAlreadyAttempted,
            WakeChannel channel,
            boolean withinCooldown) {
        if (!cardEligible
                || !shouldRecordDormancy
                || autoWakeAlreadyAttempted
                || channel == null
                || channel == WakeChannel.NONE
                || withinCooldown) {
            return RefreshTimeoutDecision.FINISH_TIMEOUT;
        }
        return RefreshTimeoutDecision.WAKE_AND_RETRY_ONCE;
    }

    /**
     * Guardrail 1: Never alters healthy background-direct control (zero foreground jump) or normal
     * {@code 0ms click -> +180ms supplement launch} for {@code foregroundLaunch: true} brands
     * (Chery / Exeed / Jetour / iCAR), pre-waking foreground-declared brands only when
     * {@link DormancyReason#FORCE_STOPPED} canceled their {@code PendingIntent}s.
     */
    static ControlPreWakeDecision evaluateControlPreWake(
            boolean readOnlyBrand,
            boolean proximityEntry,
            boolean brandDeclaresForeground,
            DormancyReason dormancy,
            WakeChannel channel,
            boolean withinCooldown) {
        if (readOnlyBrand
                || proximityEntry
                || dormancy == null
                || dormancy == DormancyReason.NONE) {
            return ControlPreWakeDecision.NONE;
        }
        if (brandDeclaresForeground && dormancy != DormancyReason.FORCE_STOPPED) {
            return ControlPreWakeDecision.NONE;
        }
        if (channel == null || channel == WakeChannel.NONE || withinCooldown) {
            return ControlPreWakeDecision.NONE;
        }
        return ControlPreWakeDecision.PRE_WAKE_THEN_CLICK;
    }

    static PostWakeControlCheck evaluatePostWakeControlSafety(
            boolean stillArmedAndAuthorized,
            boolean antiCrossoverAllowed,
            boolean controlUsable,
            String expectedSlot,
            String currentSlot,
            ControlDirection expectedDirection,
            ControlDirection currentDirection) {
        if (!stillArmedAndAuthorized || !antiCrossoverAllowed || !controlUsable) {
            return PostWakeControlCheck.ABORT_UNUSABLE_OR_CHANGED;
        }
        if (expectedSlot != null && !expectedSlot.isEmpty() && !expectedSlot.equals(currentSlot)) {
            return PostWakeControlCheck.ABORT_UNUSABLE_OR_CHANGED;
        }
        if (expectedDirection != null && currentDirection != null && expectedDirection != currentDirection) {
            return PostWakeControlCheck.ALREADY_AT_TARGET_DIRECTION;
        }
        return PostWakeControlCheck.PROCEED_CLICK;
    }

    /**
     * Guardrail 3: After a {@code 5s TIMEOUT_NO_FRAME} ({@code 帧rev+0}) on a vehicle control click,
     * never replay the control click; allow waking + telemetry-only refresh when an eligible wake
     * channel is available.
     */
    static boolean shouldWakeAndRefreshOnlyAfterControlNoFrameTimeout(
            boolean readOnlyBrand,
            boolean proximityEntry,
            boolean foregroundLaunchAlreadyUsed,
            boolean shouldRecordDormancy,
            WakeChannel channel,
            boolean withinCooldown) {
        if (readOnlyBrand || proximityEntry || foregroundLaunchAlreadyUsed || !shouldRecordDormancy) {
            return false;
        }
        return channel != null && channel != WakeChannel.NONE && !withinCooldown;
    }

    static String safeAppName(String appName) {
        if (appName == null) return "官方 App";
        String trimmed = appName.trim();
        return trimmed.isEmpty() ? "官方 App" : trimmed;
    }

    static String formatRefreshWakeProgressNote(String appName, DormancyReason reason) {
        String safe = safeAppName(appName);
        if (reason == DormancyReason.FORCE_STOPPED) {
            return "检测到" + safe + "已被强停，正在自动唤醒并重刷车况…";
        }
        return "暂未收到" + safe + "卡片回传，正在自动唤醒并重刷车况…";
    }

    static String formatRefreshTimeoutNote(
            String appName,
            PackageRuntimeState pkgState,
            boolean waitingForButton,
            boolean redrawnPendingConfirm,
            boolean redrawn,
            boolean receivedSameTime,
            boolean hasPreviousReading,
            String updatedLabel,
            boolean autoWakeAttempted) {
        if (waitingForButton) {
            return "领克右上角刷新控件未提供可点击动作";
        }
        if (redrawnPendingConfirm) {
            return WidgetReadBackJudge.PENDING_CONFIRM_PROMPT;
        }
        if (receivedSameTime) {
            return "卡片已回传，车况时间仍为 " + (updatedLabel == null ? "" : updatedLabel);
        }
        if (redrawn) {
            return hasPreviousReading ? "刷新超时，仍显示上次车况" : "刷新超时，尚未取得真实车况";
        }
        String safe = safeAppName(appName);
        boolean forceStopped = pkgState != null && pkgState.forceStopped();
        if (forceStopped) {
            return autoWakeAttempted
                    ? ("已尝试唤醒" + safe + "，仍未收到卡片回传；请确认已在" + safe + "登录并开启自启动")
                    : ("检测到" + safe + "已被系统强停，小组件无响应；请打开一次" + safe + "并开启后台自启动");
        }
        return autoWakeAttempted
                ? ("已尝试唤醒" + safe + "，暂未收到新卡片帧；请在" + safe + "内下拉刷新一次")
                : ("暂未收到" + safe + "卡片回传（后台可能已休眠），请打开一次" + safe + "恢复连接");
    }

    static String formatForceStoppedControlBlockedNote(String appName) {
        String safe = safeAppName(appName);
        return "检测到" + safe + "已被系统强停，小组件按钮已失效；请打开一次" + safe + "恢复连接";
    }

    static String formatControlPreWakeDispatchedNote(
            String appName,
            String actionLabel,
            DormancyReason reason) {
        String safe = safeAppName(appName);
        String label = (actionLabel == null || actionLabel.trim().isEmpty()) ? "车控指令" : actionLabel.trim();
        if (reason == DormancyReason.FORCE_STOPPED) {
            return "检测到" + safe + "已强停，正在唤醒并执行「" + label + "」";
        }
        return "检测到" + safe + "后台休眠，正在唤醒并执行「" + label + "」";
    }

    static String formatPostWakeAlreadySatisfiedNote(String appName, String actionLabel) {
        String safe = safeAppName(appName);
        String label = (actionLabel == null || actionLabel.trim().isEmpty()) ? "目标状态" : actionLabel.trim();
        return "已唤醒" + safe + "并同步最新车况，「" + label + "」状态已满足，无需重复执行";
    }

    static String formatPostWakeControlAbortedNote(String appName, String actionLabel) {
        String safe = safeAppName(appName);
        String label = (actionLabel == null || actionLabel.trim().isEmpty()) ? "车控操作" : actionLabel.trim();
        return "已唤醒" + safe + "，请待卡片状态同步完成后再点击「" + label + "」";
    }

    static String formatControlNoFrameTimeoutTitle(String appName, PackageRuntimeState pkgState) {
        String safe = safeAppName(appName);
        if (pkgState != null && pkgState.forceStopped()) {
            return "检测到" + safe + "已被系统强停，小组件未响应指令";
        }
        return "未收到" + safe + "小组件回传（后台可能已休眠）";
    }

    static String formatControlNoFrameTimeoutHint(
            String appName,
            PackageRuntimeState pkgState,
            boolean autoWakeTriggered) {
        String safe = safeAppName(appName);
        boolean lockedBroadcast = pkgState != null && pkgState.isProviderBroadcastLocked();
        String keepAliveTip = lockedBroadcast
                ? "，并在系统设置中将「" + safe + "」设为允许后台自启动与无限制省电"
                : "，并确认「" + safe + "」允许后台运行与自启动";
        if (autoWakeTriggered) {
            return "已自动唤醒" + safe + "并刷新核对车况（为防误触未重复发送车控指令）" + keepAliveTip;
        }
        return "请打开一次" + safe + "恢复小组件后台连接后再试" + keepAliveTip;
    }

    static String formatControlNoFrameDiagNote(PackageRuntimeState pkgState) {
        if (pkgState != null && pkgState.forceStopped()) {
            return "官方卡片0回帧(FLAG_STOPPED强停)";
        }
        if (pkgState != null && pkgState.isProviderBroadcastLocked()) {
            return "官方卡片0回帧(疑似后台休眠/私有广播锁定)";
        }
        return "官方卡片0回帧(疑似官方App后台休眠)";
    }
}
