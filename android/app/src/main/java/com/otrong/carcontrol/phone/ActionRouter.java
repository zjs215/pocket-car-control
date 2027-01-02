package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import com.otrong.carcontrol.phone.MiHomeVoiceStatus.ControlStage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** The phone core is the only caller allowed to dispatch a resolved control. */
final class ActionRouter {
    private static final String TAG = "GarageApp";
    private static final int CONFIRM_NOTICE = 2;
    private static final String CONFIRM_CHANNEL = "galaxy_confirmation";
    private static final int FOREGROUND_LAUNCH_NOTICE = 9;
    private static final int LOCKED_QUEUE_NOTICE = 10;
    private static final int PROXIMITY_SHIZUKU_LOCK_ALERT_NOTICE = 14;
    private static final String FOREGROUND_LAUNCH_CHANNEL = "foreground_launch_handoff";
    private static final String PROXIMITY_SHIZUKU_LOCK_ALERT_CHANNEL = "proximity_shizuku_lock_alert";
    private static final long PROXIMITY_LOCK_ALERT_COOLDOWN_MS = 25_000L;
    private final LockedActionQueue lockedQueue = new LockedActionQueue();
    private android.content.BroadcastReceiver lockedQueueReceiver;
    private static final String UNMAPPED = "请在手机核对银河小组件配置";
    private static final String DISPATCHED = "已发送命令";
    private static final long CONTROL_WAIT_MS = 5_000;
    private static final long LYNK_PROXIMITY_WAIT_MS = 9_000;

    enum ControlPause {
        NONE("", ""),
        DISPATCH("blocked", "正在同步银河车况"),
        FUNCTION("blocked", "该功能正在处理中"),
        PHONE_CONFIRM("phone_confirm", "请在手机确认银河操作"),
        WIDGET_UPDATE("blocked", "已处理，等待银河更新");

        final String status;
        final String message;

        ControlPause(String status, String message) {
            this.status = status;
            this.message = message;
        }

        String messageForBrand(String brandName) {
            if (message.isEmpty()) return "";
            String resolved = (brandName == null || brandName.trim().isEmpty()) ? "官方" : brandName.trim();
            return message.replace("银河", resolved);
        }

        String messageForBrand(BrandConfig brand) {
            return messageForBrand(brand == null ? null : brand.name);
        }
    }

    enum VoiceRoute { REJECTED, TEST, CONFIRMATION_PAGE, LEGACY_MI_HOME_CONTROL }
    enum LegacyEntry { MI_HOME, WEAR, PHONE_KEY, QUICK_ISLAND, QUICK_TILE, PROXIMITY, LYNK_PROXIMITY, GENERIC_PROXIMITY, PHONE_WIDGET }

    private record AuthorizedTarget(LegacyEntry entry, WearTransport.Session session, CarAction action,
                                    BrandAdapter.Target target, LynkConfirmation expected, String voiceTitle,
                                    ControlDirection proximityDirection, BooleanSupplier confirmationSource,
                                    boolean allowStaleLock, boolean allowDisconnectLock) {
        AuthorizedTarget(LegacyEntry entry, WearTransport.Session session, CarAction action,
                         BrandAdapter.Target target, LynkConfirmation expected, String voiceTitle) {
            this(entry, session, action, target, expected, voiceTitle, null, null, false, false);
        }
    }
    private record VoiceObservation(String title, long previousReadingAt) {}
    private static final List<String> OFFICIAL_CONTROL_FAILURE_TOKENS = List.of(
            "指令执行失败", "指令发送失败", "远程控制失败", "车控执行失败",
            "控制执行失败", "操作执行失败", "控制失败", "操作失败", "执行失败");

    static String extractOfficialControlFailure(String detail) {
        if (detail == null) return "";
        String trimmed = detail.trim();
        if (trimmed.isEmpty()) return "";
        for (String token : OFFICIAL_CONTROL_FAILURE_TOKENS) {
            if (trimmed.contains(token)) return token;
        }
        return "";
    }

    static String officialControlFailureHint(String appName,
                                             boolean officialBatteryRestricted,
                                             boolean screenLockedOrOff) {
        return officialControlFailureHint(appName, officialBatteryRestricted, screenLockedOrOff, false);
    }

    static String officialControlFailureHint(String appName,
                                             boolean officialBatteryRestricted,
                                             boolean screenLockedOrOff,
                                             boolean lockAttempt) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        String lockPreconditionSuffix = lockAttempt
                ? "；若为闭锁失败，请核对车门/尾门是否关严、钥匙是否在车内及车辆是否已完全下电"
                : "";
        if (officialBatteryRestricted) {
            return "请将「" + safeName + "」省电策略设为无限制，并开启自启动与后台运行" + lockPreconditionSuffix;
        }
        if (screenLockedOrOff) {
            if (lockAttempt) {
                return "请先核对车门/尾门是否关严、车钥匙是否在车内或车辆是否已完全下电；若实车状态正常，请确认「"
                        + safeName + "」允许锁屏联网（连续失败后请亮屏打开一次恢复）";
            }
            return "请核对车辆当前状态是否允许远控，或确认「" + safeName + "」允许锁屏联网与后台运行（连续失败后请亮屏打开一次恢复）";
        }
        if (lockAttempt) {
            return "请核对车门/尾门是否关严、车钥匙是否在车内或车辆是否已完全下电，并打开「" + safeName + "」核对网络与车辆连接状态";
        }
        return "请打开「" + safeName + "」核对网络与车辆连接状态";
    }

    static ControlDirection resolveLockOrUnlockDirection(CarAction action,
                                                         ControlDirection phoneLockDirection,
                                                         ControlDirection targetDirection,
                                                         GenericKeyEligibility.LockMode lockMode) {
        if (phoneLockDirection == ControlDirection.LOCK || phoneLockDirection == ControlDirection.UNLOCK) {
            return phoneLockDirection;
        }
        if (targetDirection == ControlDirection.LOCK || targetDirection == ControlDirection.UNLOCK) {
            return targetDirection;
        }
        if (action == CarAction.UNLOCK || action == CarAction.LYNK_UNLOCK) {
            return ControlDirection.UNLOCK;
        }
        if (action == CarAction.LOCK && lockMode == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
            return ControlDirection.LOCK;
        }
        return null;
    }

    static boolean isLockAttempt(CarAction action,
                                 ControlDirection phoneLockDirection,
                                 ControlDirection targetDirection,
                                 GenericKeyEligibility.LockMode lockMode) {
        return resolveLockOrUnlockDirection(action, phoneLockDirection, targetDirection, lockMode)
                == ControlDirection.LOCK;
    }

    static String proximityDispatchedNote(boolean separateButtons) {
        return separateButtons ? "已点按官方小组件，等待官方状态回执" : "已点按官方小组件，等待锁态回读";
    }

    enum CoreDispatchStage {
        WAITING_UNLOCK(BandMessage.WAITING_UNLOCK_FEATURE),
        AWAITING_USER_CONFIRM("awaiting_confirm"),
        DISPATCHED("dispatched"),
        VERIFIED("verified"),
        SATISFIED("satisfied"),
        BLOCKED("blocked"),
        UNKNOWN("unknown");

        final String code;

        CoreDispatchStage(String code) {
            this.code = code;
        }
    }

    enum ReadBackVerdict {
        NO_UPDATE,
        VEHICLE_MISMATCH,
        REFRESHED_PENDING_VERIFY,
        VERIFIED_TARGET_STATE
    }

    record LockedQueueWireSnapshot(long queueId, long remainingMs, String stage) {}

    static String toLegacyWearExecuteReplyState(boolean supportsWaitingUnlock, String coreState) {
        if (BandMessage.WAITING_UNLOCK_FEATURE.equals(coreState) && !supportsWaitingUnlock) {
            return CoreDispatchStage.DISPATCHED.code;
        }
        return coreState;
    }

    record Dispatch(int cardId, long widgetRevision, long dispatchedWall, CarAction action, String slot, String targetKey,
                    LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                    ControlDirection phoneLockDirection, ControlDirection targetDirection, LegacyEntry entry,
                    boolean foregroundLaunch, boolean foregroundWakeAttempt,
                    String initialDetail, String vehicleId, long initialReadingUpdatedAt) {
        Dispatch(int cardId, long widgetRevision, long dispatchedWall, CarAction action, String slot, String targetKey,
                 LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                 ControlDirection phoneLockDirection, ControlDirection targetDirection, LegacyEntry entry,
                 boolean foregroundLaunch, boolean foregroundWakeAttempt,
                 String initialDetail) {
            this(cardId, widgetRevision, dispatchedWall, action, slot, targetKey, lynkAttempt, voice,
                    phoneLockDirection, targetDirection, entry, foregroundLaunch, foregroundWakeAttempt,
                    initialDetail, "", 0L);
        }

        Dispatch(int cardId, long widgetRevision, long dispatchedWall, CarAction action, String slot, String targetKey,
                 LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                 ControlDirection phoneLockDirection, LegacyEntry entry,
                 boolean foregroundLaunch, boolean foregroundWakeAttempt,
                 String initialDetail) {
            this(cardId, widgetRevision, dispatchedWall, action, slot, targetKey, lynkAttempt, voice,
                    phoneLockDirection, null, entry, foregroundLaunch, foregroundWakeAttempt, initialDetail, "", 0L);
        }

        Dispatch(int cardId, long widgetRevision, long dispatchedWall, CarAction action, String slot, String targetKey,
                 LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                 ControlDirection phoneLockDirection, LegacyEntry entry,
                 boolean foregroundLaunch, boolean foregroundWakeAttempt) {
            this(cardId, widgetRevision, dispatchedWall, action, slot, targetKey, lynkAttempt, voice,
                    phoneLockDirection, null, entry, foregroundLaunch, foregroundWakeAttempt, "");
        }

        Dispatch(int cardId, long widgetRevision, long dispatchedWall, CarAction action, String slot, String targetKey,
                 LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                 ControlDirection phoneLockDirection, LegacyEntry entry) {
            this(cardId, widgetRevision, dispatchedWall, action, slot, targetKey, lynkAttempt, voice,
                    phoneLockDirection, null, entry, false, false, "");
        }
    }
    private final class PendingControl {
        final Dispatch dispatch;
        final String function;
        final boolean exclusive;
        final boolean clicked;
        final Runnable timeout = () -> finishControlObservation(this, false, true);
        final LynkKeyAutomation.Run lynkRun;
        final GenericKeyAutomation.Run genericRun;
        final long galaxySession;
        final long manualSequence;
        final long preOfficialUpdatedAtMs;
        final String preCoreSignature;
        final Boolean preSeparateSlotLocked;
        final long diagTraceId;
        final ControlReceipts.Entry receipt;
        long jumpGeneration;
        boolean sharedConfirmation;
        boolean confirmationSubmitted;
        boolean sawNonFailureDetail;
        String observedOfficialFailure = "";
        ReadBackVerdict readBackVerdict = ReadBackVerdict.NO_UPDATE;
        WidgetReadBackJudge.Verdict unifiedVerdict = WidgetReadBackJudge.Verdict.NO_UPDATE;

        void applyUnifiedVerdict(WidgetReadBackJudge.Verdict next) {
            if (next == null) return;
            if (next == WidgetReadBackJudge.Verdict.VEHICLE_MISMATCH) {
                this.unifiedVerdict = next;
                this.readBackVerdict = ReadBackVerdict.VEHICLE_MISMATCH;
                return;
            }
            if (next == WidgetReadBackJudge.Verdict.TARGET_MATCHED) {
                this.unifiedVerdict = next;
                this.readBackVerdict = ReadBackVerdict.VERIFIED_TARGET_STATE;
                return;
            }
            if (this.unifiedVerdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED) {
                return;
            }
            if (next == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) {
                this.unifiedVerdict = next;
                this.readBackVerdict = ReadBackVerdict.REFRESHED_PENDING_VERIFY;
            } else if (next == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM
                    && this.unifiedVerdict != WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) {
                this.unifiedVerdict = next;
                this.readBackVerdict = ReadBackVerdict.REFRESHED_PENDING_VERIFY;
            }
        }

        PendingControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked) {
            this.dispatch = dispatch;
            lynkRun = dispatch.entry() == LegacyEntry.LYNK_PROXIMITY ? app.lynkKey.run() : null;
            genericRun = dispatch.entry() == LegacyEntry.GENERIC_PROXIMITY ? app.genericKey.run() : null;
            galaxySession = (dispatch.entry() == LegacyEntry.PROXIMITY && app.loadedCarKey() != null)
                    ? app.loadedCarKey().sessionId() : 0L;
            manualSequence = ledger.nonProximityDispatchSeq();
            this.function = function;
            this.exclusive = exclusive;
            this.clicked = clicked;
            this.sawNonFailureDetail = extractOfficialControlFailure(dispatch.initialDetail()).isEmpty();
            VehicleStatus preReading = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
            this.preOfficialUpdatedAtMs = preReading.updatedAt();
            this.preCoreSignature = WidgetReadBackJudge.buildSettledCoreSignature(preReading, dispatch.initialDetail());
            GenericKeyEligibility.LockMode preLockMode = app.genericKey == null
                    ? GenericKeyEligibility.LockMode.NONE
                    : app.genericKey.lockMode();
            this.preSeparateSlotLocked = (app.widgets != null
                    && isSeparateButtonsReadBackMode(app.brand, preLockMode, null)
                    && app.widgets.primaryRevision() == dispatch.widgetRevision())
                    ? app.widgets.separateLockSlotsExplicitState(null)
                    : null;
            this.diagTraceId = beginControlMicroTrace(dispatch, clicked);
            String vehicle = dispatch.vehicleId();
            if (vehicle == null || vehicle.isBlank()) vehicle = app.activeVehicleId();
            ControlDirection direction = dispatch.targetDirection() != null
                    ? dispatch.targetDirection() : dispatch.phoneLockDirection();
            receipt = receipts.begin(vehicle, dispatch.dispatchedWall(),
                    receiptLabel(dispatch.entry(), dispatch.action(), direction),
                    clicked ? ControlReceipts.Stage.WAITING : ControlReceipts.Stage.UNKNOWN);
        }
    }
    record DispatchResult(String state, String note) {}
    record ProximityLockCheck(BrandAdapter.Target widget, OfficialKeyNotifications.Button notice,
                              String reason, boolean needsRefresh) {
        ProximityLockCheck(String reason) { this(null, null, reason, false); }

        boolean ready() { return widget != null || notice != null; }
    }
    record DispatchHistoryEntry(long timeMs, String entry, String action, String state, String note) {}
    private final ActionDispatchLedger ledger = new ActionDispatchLedger();

    private final GarageApp app;
    private final Handler main;
    final ConfirmationCoordinator confirmations;
    final ShizukuJump jump;
    private final LegacyLynkConfirmation legacyLynk;
    private final ControlDispatches<PendingControl> inFlight = new ControlDispatches<>();
    private final ControlReceipts receipts = new ControlReceipts();

    String recentControls(boolean latestOnly) {
        return receipts.render(app.activeVehicleId(), latestOnly);
    }

    private String receiptLabel(LegacyEntry entry, CarAction action, ControlDirection direction) {
        String source = entry == null ? "手机" : switch (entry) {
            case MI_HOME -> "米家";
            case WEAR -> "穿戴";
            case PHONE_KEY -> "手机";
            case QUICK_ISLAND -> "快捷入口";
            case QUICK_TILE -> "快捷开关";
            case PHONE_WIDGET -> "桌面组件";
            case PROXIMITY, LYNK_PROXIMITY, GENERIC_PROXIMITY -> "无感钥匙";
        };
        String label = resolvedLockscreenActionLabel(action, null);
        if (direction == ControlDirection.LOCK) label = "上锁";
        if (direction == ControlDirection.UNLOCK) label = "解锁";
        return source + " · " + label;
    }

    private String resolvedLockscreenActionLabel(CarAction action, BrandAdapter.Target target) {
        BrandConfig brand = app.brand;
        BrandAdapter.Control ctrl = app.widgets == null || action == null ? null : control(action);
        String slotLabel = ctrl != null && !ctrl.slotLabel().isEmpty()
                ? ctrl.slotLabel()
                : (target != null && brand != null && brand.canonicalControlAction(action) == CarAction.FIND
                        ? target.title() : "");
        return LockedActionQueue.actionDisplayLabel(brand, action, slotLabel);
    }
    private boolean confirmationVisible;
    private int handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;

    ActionRouter(GarageApp app, SharedPreferences prefs, Handler main) {
        this.app = app;
        this.main = main;
        jump = new ShizukuJump(app);
        confirmations = new ConfirmationCoordinator(app, prefs, main);
        legacyLynk = new LegacyLynkConfirmation(app);
    }

    private record LiPending(WearTransport.Session session, String token, CarAction action,
                             BrandAdapter.Target target, LegacyEntry entry,
                             BooleanSupplier entryReady,
                             LiAuto.Confirmation window, GalaxyWidgets.RefreshResult result,
                             boolean doubleTap, long minDelayMs, long startedElapsed,
                             String vehicleIdentity, JumpRelayActivity relay) {}
    private LiPending liPending;
    private int relayConfirmCard = AppWidgetManager.INVALID_APPWIDGET_ID;
    private volatile boolean busyForRelay;

    // Publish on the main thread. The APK streaming worker must never inspect a widget or inFlight.
    private void publishRelayBusy() {
        busyForRelay = liPending != null || pendingDormantControlWake != null
                || pendingProximityJump != null || !inFlight.isEmpty()
                || relayConfirmCard != AppWidgetManager.INVALID_APPWIDGET_ID
                || handledConfirmation != AppWidgetManager.INVALID_APPWIDGET_ID;
    }

    boolean busyForRelay() { return busyForRelay; }
    private long liGeneration;

    void disconnect(WearTransport.Session session) {
        confirmations.disconnect(session);
        if (liPending != null && session.equals(liPending.session())) finishLi(liPending, false);
        if (pendingDormantControlWake != null && Objects.equals(session, pendingDormantControlWake.session)) {
            cancelPendingDormantControlWake();
        }
    }

    private String activeWearLockedQueueToken = "";
    private long activeWearLockedQueueSlotId = -1L;

    LockedQueueWireSnapshot activeLockedQueueSnapshot() {
        long now = SystemClock.elapsedRealtime();
        LockedActionQueue.QueuedContinuation slot = lockedQueue.peek(now);
        if (slot == null) return null;
        return new LockedQueueWireSnapshot(
                slot.id(),
                slot.remainingMillis(now),
                slot.awaitingPostUnlockConfirm() ? "awaiting_confirm" : BandMessage.WAITING_UNLOCK_FEATURE);
    }

    void cancel(WearTransport.Session session, String token) {
        cancelFromWear(session, token, false);
    }

    LockedActionQueue.CancelOutcome cancelFromWear(WearTransport.Session session, BandMessage request) {
        if (request == null) return null;
        return cancelFromWear(session, request.token(), request.wantsCancelAck());
    }

    private LockedActionQueue.CancelOutcome cancelFromWear(
            WearTransport.Session session, String token, boolean forceQueueOutcome) {
        confirmations.cancel(session, token);
        if (app.trip != null && !hasPendingWidgetObservation()) app.trip.stopResources();
        if (liPending != null && session.equals(liPending.session()) && liPending.token().equals(token)) {
            finishLi(liPending, false);
        }
        boolean matchesBoundToken = token != null && !token.isEmpty() && token.equals(activeWearLockedQueueToken);
        boolean isSentinelQueueCancel = BandMessage.LOCKED_QUEUE_CANCEL_TOKEN.equals(token);
        if (!matchesBoundToken && !isSentinelQueueCancel && !forceQueueOutcome) {
            return null;
        }
        long targetSlotId = matchesBoundToken
                ? activeWearLockedQueueSlotId
                : (activeWearLockedQueueSlotId > 0L ? activeWearLockedQueueSlotId : 0L);
        LockedActionQueue.CancelOutcome outcome =
                lockedQueue.cancelForWear(targetSlotId, SystemClock.elapsedRealtime());
        if (outcome.status() == LockedActionQueue.CancelStatus.CANCELLED && outcome.continuation() != null) {
            activeWearLockedQueueToken = "";
            clearQueuedObserveMeta(outcome.continuation().id());
            unregisterLockedQueueReceiverAndDismissNotice();
            app.note("穿戴端已取消锁屏待续发车控",
                    outcome.continuation().appName() + " · " + outcome.continuation().actionLabel(), false);
        }
        return outcome;
    }

    private String resolveWearExecuteReplyState(BandMessage request, String dispatchState) {
        LockedActionQueue.QueuedContinuation queued = lockedQueue.peek(SystemClock.elapsedRealtime());
        if ((BandMessage.WAITING_UNLOCK_FEATURE.equals(dispatchState)
                || ("dispatched".equals(dispatchState) && preparingJump == null))
                && queued != null) {
            activeWearLockedQueueToken = request.token();
            activeWearLockedQueueSlotId = queued.id();
            if (jump.enabled() && !request.supportsWaitingUnlock() && preparingJump == null
                    && queued.shouldClickWidget()) return "unknown";
            return toLegacyWearExecuteReplyState(request.supportsWaitingUnlock(), BandMessage.WAITING_UNLOCK_FEATURE);
        }
        return toLegacyWearExecuteReplyState(request.supportsWaitingUnlock(), dispatchState);
    }

    static boolean canCompleteSecondTap(boolean hasControls,
                                        boolean armed,
                                        boolean entryReady,
                                        boolean brandDeclaresForeground,
                                        boolean foregroundLaunchEnabled,
                                        boolean screenInteractive,
                                        boolean keyguardLocked) {
        return hasControls
                && armed
                && entryReady
                && !ForegroundLaunchPolicy.shouldBlockDispatch(
                        brandDeclaresForeground, foregroundLaunchEnabled, screenInteractive, keyguardLocked);
    }

    private void finishLi(LiPending pending, boolean prompt) {
        if (liPending != pending) return;
        liPending = null;
        publishRelayBusy();
        String appName = externalCarApp();
        String brandName = externalCarBrand();
        boolean hasControls = app.brand.controls != null;
        ForegroundLaunchPolicy.ExecutionDecision execDecision = ForegroundLaunchPolicy.resolveExecution(
                app.brand, pending.action(), pending.target().direction(),
                confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot());
        boolean brandDeclaresForeground = execDecision.declaredForeground();
        boolean foregroundLaunch = execDecision.effectiveForegroundLaunch();
        boolean gateRequired = execDecision.requiresForegroundGate();
        boolean screenInteractive = gateRequired && app.widgets.isScreenInteractive();
        boolean keyguardLocked = gateRequired && app.widgets.isKeyguardLocked();
        boolean foregroundWakeAttempt = pending.relay() == null && ForegroundLaunchPolicy.needsDispatchWakeAttempt(
                brandDeclaresForeground, foregroundLaunch, screenInteractive, keyguardLocked);
        PowerManager.WakeLock wakeLock = foregroundWakeAttempt ? acquireForegroundWakeLock() : null;
        boolean clicked = false;
        try {
            if (canCompleteSecondTap(hasControls, app.isArmed(), pending.entryReady().getAsBoolean(),
                    brandDeclaresForeground, foregroundLaunch, screenInteractive, keyguardLocked)
                    && pending.window().consume(SystemClock.elapsedRealtime(), prompt)
                    && app.widgets.withJumpCaller(pending.relay(),
                            () -> app.widgets.confirmLi(pending.action(), pending.target(), foregroundLaunch))) {
                clicked = true;
                handledConfirmation = pending.target().cardId();
                publishRelayBusy();
                ForegroundLaunchPolicy.ClickTargetKind secondClickKind = app.widgets == null
                        ? ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT
                        : app.widgets.lastClickTargetKind();
                if (ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                        foregroundLaunch, true, pending.entry() == LegacyEntry.QUICK_TILE, secondClickKind)) {
                    supplement(pending.relay(), app.brand.packageName, appName, pending.action());
                }
                String note = foregroundLaunch
                        ? ForegroundLaunchPolicy.dispatchedNote(
                                appName, foregroundWakeAttempt, !brandDeclaresForeground)
                        : "已转交" + appName + "，请核对车况";
                pending.result().accept("dispatched", note);
                return;
            }
        } catch (RuntimeException unavailable) {
            pending.result().accept("unknown", "请在" + appName + " App 核对结果");
            return;
        } finally {
            if (wakeLock != null) {
                if (clicked) {
                    scheduleReleaseWakeLock(wakeLock);
                } else {
                    releaseWakeLockQuietly(wakeLock);
                }
            }
        }
        pending.window().cancel();
        // A cancelled jump must not click a third-party overlay after the session has ended.
        if (pending.relay() == null && app.widgets != null) {
            app.widgets.cancelOfficialOverlayIfVisible(pending.target().cardId());
        }
        pending.result().accept("blocked", brandName + "确认已取消、超时或卡片变化");
    }

    private void scheduleSecondTapPending(AuthorizedTarget authorized,
                                          String token,
                                          long startedElapsed,
                                          BooleanSupplier entryReady,
                                          GalaxyWidgets.RefreshResult result) {
        scheduleSecondTapPending(authorized, token, startedElapsed, entryReady, result, null);
    }

    private void scheduleSecondTapPending(AuthorizedTarget authorized, String token, long startedElapsed,
                                          BooleanSupplier entryReady, GalaxyWidgets.RefreshResult result,
                                          JumpRelayActivity relay) {
        ControlDirection dir = authorized.target() == null ? null : authorized.target().direction();
        boolean doubleTap = app.brand.requiresDoubleTapConfirm(authorized.action(), dir);
        long timeoutMs = app.brand.secondTapTimeoutMs(authorized.action(), dir);
        long minDelayMs = app.brand.secondTapMinDelayMs(authorized.action(), dir);
        String vehicleIdentity = (app.widgets != null && !app.brand.mileageValue.isEmpty())
                ? app.widgets.liVehicle() : "";
        LiPending pending = new LiPending(
                authorized.session(),
                token,
                authorized.action(),
                authorized.target(),
                authorized.entry(),
                entryReady,
                new LiAuto.Confirmation(startedElapsed, timeoutMs),
                result,
                doubleTap,
                minDelayMs,
                startedElapsed,
                vehicleIdentity, relay);
        liPending = pending;
        publishRelayBusy();
        if (doubleTap) {
            main.postDelayed(() -> tryCompleteDoubleTap(pending, false), minDelayMs);
            main.postDelayed(() -> tryCompleteDoubleTap(pending, true), timeoutMs);
        } else {
            main.postDelayed(() -> finishLi(pending, false), timeoutMs);
        }
    }

    private void tryCompleteDoubleTap(LiPending pending, boolean timedOut) {
        if (liPending != pending || !pending.doubleTap()) return;
        String appName = externalCarApp();
        String brandName = externalCarBrand();
        boolean hasControls = app.brand.controls != null;
        ForegroundLaunchPolicy.ExecutionDecision execDecision = ForegroundLaunchPolicy.resolveExecution(
                app.brand, pending.action(), pending.target().direction(),
                confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot());
        boolean brandDeclaresForeground = execDecision.declaredForeground();
        boolean foregroundLaunch = execDecision.effectiveForegroundLaunch();
        boolean gateRequired = execDecision.requiresForegroundGate();
        boolean screenInteractive = gateRequired && app.widgets.isScreenInteractive();
        boolean keyguardLocked = gateRequired && app.widgets.isKeyguardLocked();
        if (!canCompleteSecondTap(hasControls, app.isArmed(), pending.entryReady().getAsBoolean(),
                brandDeclaresForeground, foregroundLaunch, screenInteractive, keyguardLocked)) {
            liPending = null;
            publishRelayBusy();
            pending.window().cancel();
            pending.result().accept("blocked", brandName + "确认已取消、超时或卡片变化");
            return;
        }
        boolean foregroundWakeAttempt = pending.relay() == null && ForegroundLaunchPolicy.needsDispatchWakeAttempt(
                brandDeclaresForeground, foregroundLaunch, screenInteractive, keyguardLocked);
        PowerManager.WakeLock wakeLock = foregroundWakeAttempt ? acquireForegroundWakeLock() : null;
        boolean dispatched = false;
        try {
            long nowElapsed = SystemClock.elapsedRealtime();
            // A delayed timer or stale loading view cannot authorize a new secondary-display click.
            if (pending.relay() != null && (timedOut || !pending.window().isOpen(nowElapsed))) {
                liPending = null;
                publishRelayBusy();
                pending.window().cancel();
                pending.result().accept("unknown", "确认窗口已结束，请解锁核对官方车况");
                return;
            }
            GalaxyWidgets.SecondTapOutcome outcome = app.widgets.withJumpCaller(pending.relay(),
                    () -> app.widgets.attemptDoubleTap(pending.action(), pending.target(),
                            pending.vehicleIdentity(), foregroundLaunch));
            if (outcome == GalaxyWidgets.SecondTapOutcome.WAIT_SLOT_LOADING && !timedOut) {
                return;
            }
            liPending = null;
            publishRelayBusy();
            boolean withinWindow = pending.window().consume(nowElapsed, true);
            if ((outcome == GalaxyWidgets.SecondTapOutcome.CLICKED_SECOND_TAP && (withinWindow || timedOut))
                    || outcome == GalaxyWidgets.SecondTapOutcome.ALREADY_COMPLETED_FIRST_TAP
                    || (outcome == GalaxyWidgets.SecondTapOutcome.WAIT_SLOT_LOADING && timedOut)) {
                dispatched = true;
                if (outcome == GalaxyWidgets.SecondTapOutcome.CLICKED_SECOND_TAP) {
                    ForegroundLaunchPolicy.ClickTargetKind doubleTapKind = app.widgets == null
                            ? ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT
                            : app.widgets.lastClickTargetKind();
                    if (ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                            foregroundLaunch, true, pending.entry() == LegacyEntry.QUICK_TILE, doubleTapKind)) {
                        supplement(pending.relay(), app.brand.packageName, appName, pending.action());
                    }
                    String function = ControlDispatches.function(pending.action(), pending.target(), "");
                    Dispatch secondDispatch = new Dispatch(
                            pending.target().cardId(),
                            app.widgets.primaryRevision(),
                            System.currentTimeMillis(),
                            pending.action(),
                            pending.target().slot(),
                            pending.target().key(),
                            null,
                            null,
                            null,
                            pending.entry(),
                            foregroundLaunch,
                            foregroundWakeAttempt);
                    observeControl(secondDispatch, function, false, true, pending.relay());
                }
                String note = foregroundLaunch
                        ? ForegroundLaunchPolicy.dispatchedNote(
                                appName, foregroundWakeAttempt, !brandDeclaresForeground)
                        : "已转交" + appName + "，请核对车况";
                pending.result().accept("dispatched", note);
                return;
            }
        } catch (RuntimeException unavailable) {
            liPending = null;
            publishRelayBusy();
            pending.window().cancel();
            pending.result().accept("unknown", "请在" + appName + " App 核对结果");
            return;
        } finally {
            if (wakeLock != null) {
                if (dispatched) {
                    scheduleReleaseWakeLock(wakeLock);
                } else {
                    releaseWakeLockQuietly(wakeLock);
                }
            }
        }
        pending.window().cancel();
        pending.result().accept("blocked", brandName + "二次点击未完成，请核对小组件状态");
    }

    private void resetLi() {
        liGeneration++;
        if (liPending != null) finishLi(liPending, false);
    }

    void revoke() {
        if (app.trip != null) app.trip.stopResources();
        cancelPendingProximityJump("车控授权已撤销，已取消无感临时屏");
        resetLi();
        clearLockedContinuationQueue(false);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        confirmations.clearOppoPage();
        legacyLynk.revoke();
    }

    void onMiHomeDisabled() {
        confirmations.clearMiHome();
        legacyLynk.revoke();
    }

    void onBrandChanged() {
        if (app.trip != null) app.trip.reset();
        cancelPendingProximityJump("座驾已切换，已取消无感临时屏");
        lastProximityLockAlertElapsedMs = -1L;
        resetLi();
        for (PendingControl pending : inFlight.snapshot()) {
            main.removeCallbacks(pending.timeout);
            pending.receipt.finish(ControlReceipts.Stage.INTERRUPTED);
        }
        inFlight.clear();
        relayConfirmCard = AppWidgetManager.INVALID_APPWIDGET_ID;
        ledger.clearReceipts();
        ledger.clearEffectiveLockState();
        nextGenericKeyActionAt = 0L;
        lastGenericAutoDispatch = null;
        lastGenericSeparateDirection = null;
        lastGenericSeparateManualSeq = 0L;
        handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
        publishRelayBusy();
        updateConfirmationNotice();
    }

    boolean hasPendingWidgetObservation() {
        return !inFlight.isEmpty()
                || liPending != null
                || pendingProximityJump != null
                || confirmations.hasPendingPhonePrompt()
                || handledConfirmation != AppWidgetManager.INVALID_APPWIDGET_ID;
    }

    void onWidgetChange(int id) {
        if (app.brand == BrandConfig.LYNKCO) confirmations.clearWearable();
        ConfirmationCoordinator.VoiceConfirmation pending = confirmations.currentMiHome();
        if (pending != null && !voiceTargetMatches(pending, control(pending.action()))) {
            confirmations.clearMiHome();
            app.reportMiHomeControl(pending.title(), ControlStage.BLOCKED, "车控按钮已变化，确认已取消");
        }
        boolean confirming = app.widgets.hasOfficialConfirmation(id);
        if (confirming) relayConfirmCard = id;
        else if (relayConfirmCard == id) relayConfirmCard = AppWidgetManager.INVALID_APPWIDGET_ID;
        publishRelayBusy();
        if (liPending != null && !liPending.doubleTap() && liPending.target().cardId() == id && confirming) {
            finishLi(liPending, true);
            return;
        }
        if (liPending != null && liPending.doubleTap() && liPending.target().cardId() == id) {
            if (SystemClock.elapsedRealtime() - liPending.startedElapsed() >= liPending.minDelayMs()) {
                tryCompleteDoubleTap(liPending, false);
            }
            return;
        }
        if (handledConfirmation == id && !confirming) {
            handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
            publishRelayBusy();
        }
        if (confirming) {
            for (PendingControl flight : confirmationCandidates(id)) {
                if (!flight.sharedConfirmation) finishControlObservation(flight, false);
            }
        } else {
            List<PendingControl> flights = inFlight.snapshot();
            if (!flights.isEmpty()) {
                Map<CarAction, BrandAdapter.Control> current = app.activeBrand().resolve();
                VehicleStatus liveReading = app.widgets.read();
                String activeVehId = app.activeVehicleId();
                for (PendingControl flight : flights) {
                    Dispatch sent = flight.dispatch;
                    if (sent.cardId() != id) continue;
                    WidgetReadBackJudge.Verdict verdict = evaluateLiveFlightReadBack(
                            flight, current, liveReading, activeVehId);
                    if (verdict == WidgetReadBackJudge.Verdict.VEHICLE_MISMATCH) {
                        inFlight.remove(flight.function, flight);
                        publishRelayBusy();
                        flight.receipt.finish(ControlReceipts.Stage.INTERRUPTED);
                        main.removeCallbacks(flight.timeout);
                        continue;
                    }
                    flight.applyUnifiedVerdict(verdict);
                    if (verdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED) {
                        finishControlObservation(flight, true);
                        continue;
                    }
                    if (flight.clicked) {
                        String currentDetail = liveReading.motion();
                        String failure = extractOfficialControlFailure(currentDetail);
                        if (failure.isEmpty() && verdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE) {
                            failure = OFFICIAL_SLOT_BADGE_FAILURE_TEXT;
                        }
                        if (failure.isEmpty()) {
                            flight.sawNonFailureDetail = true;
                        } else if (verdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE
                                || flight.sawNonFailureDetail
                                || !currentDetail.equals(sent.initialDetail())) {
                            flight.observedOfficialFailure = failure;
                            finishControlObservation(flight, true);
                        }
                    }
                }
            }
        }
        updateConfirmationNotice();
    }

    private List<PendingControl> confirmationCandidates(int cardId) {
        List<PendingControl> flights = new ArrayList<>();
        for (PendingControl flight : inFlight.snapshot()) {
            if (flight.dispatch.cardId() == cardId) flights.add(flight);
        }
        // A card-level prompt does not identify a command when several commands overlap.
        if (flights.size() > 1) {
            for (PendingControl flight : flights) flight.sharedConfirmation = true;
        }
        return flights;
    }

    static VoiceRoute classifyVoice(VoiceAdapter.Proposal proposal, BrandConfig brand) {
        if (brand.readOnly() || proposal.source() == null || !brand.namespace.equals(proposal.namespace())) return VoiceRoute.REJECTED;
        boolean hasControl = proposal.action() != null || proposal.toggle() != null || proposal.direction() != null;
        if (proposal.kind() == VoiceAdapter.Kind.TEST && !hasControl) return VoiceRoute.TEST;
        if (proposal.source() == ModuleRegistry.Voice.OPPO) {
            return proposal.kind() == VoiceAdapter.Kind.OPEN_CONFIRMATION && !hasControl
                    ? VoiceRoute.CONFIRMATION_PAGE : VoiceRoute.REJECTED;
        }
        return proposal.source() == ModuleRegistry.Voice.MI_HOME && proposal.kind() == VoiceAdapter.Kind.CONTROL && hasControl
                ? VoiceRoute.LEGACY_MI_HOME_CONTROL : VoiceRoute.REJECTED;
    }

    boolean isVoiceControlImmediatelyReady(VoiceAdapter.Proposal proposal) {
        if (proposal == null) return false;
        if (proposal.kind() != VoiceAdapter.Kind.CONTROL) return true;
        if (!app.isArmed()) return false;
        LynkConfirmation toggle = proposal.toggle();
        if (toggle != null) {
            LynkVoiceSelection selection = selectLynkVoiceControl(
                    app.activeBrand().resolve(), toggle, proposal.direction());
            return selection.control() != null
                    && selection.control().ready()
                    && selection.control().target() != null
                    && app.widgets != null
                    && app.widgets.hasValidReading(selection.control().target().cardId());
        }
        ResolvedVoiceControl resolved = resolveVoiceControl(
                app.activeBrand().resolve(), proposal.action(), proposal.direction());
        return resolved.control() != null && resolved.control().ready();
    }

    boolean onVoiceProposal(VoiceIngress.Accepted accepted) {
        VoiceAdapter.Proposal proposal = accepted.proposal();
        if (!app.voiceEnabled(proposal.source())) return false;
        VoiceRoute route = classifyVoice(proposal, app.activeBrand().config());
        if (route == VoiceRoute.REJECTED) return false;
        boolean miHome = proposal.source() == ModuleRegistry.Voice.MI_HOME;
        String source = miHome ? "米家" : "小布";
        Log.i(TAG, "event=voice_notification_received id=" + accepted.id() + " source=" + proposal.source()
                + " kind=" + proposal.kind() + " field=" + proposal.matchedField());
        app.appendEvent(source + "通知已接收", "已匹配「" + proposal.label() + "」 · " + proposal.matchedField(), false);
        switch (route) {
            case TEST -> app.recordVoiceTest(proposal);
            case CONFIRMATION_PAGE -> {
                confirmations.requestOppoPage(accepted.id(), proposal.postedAt());
                app.changed();
            }
            case LEGACY_MI_HOME_CONTROL -> routeMiHome(accepted.id(), proposal);
            case REJECTED -> { }
        }
        return true;
    }

    static final long MI_HOME_TRANSIENT_RETRY_INTERVAL_MS = 250L;
    static final int MI_HOME_TRANSIENT_MAX_RETRIES = 3;

    static boolean shouldRetryMiHomeTransientLoading(boolean hasExternalControls,
                                                     BrandAdapter.Control control,
                                                     int retriesRemaining) {
        return hasExternalControls
                && retriesRemaining > 0
                && control != null
                && ControlPolicy.isTransientWidgetBlock(control.slotState(), control.blockedReason());
    }

    private void routeMiHome(String id, VoiceAdapter.Proposal proposal) {
        routeMiHome(id, proposal, MI_HOME_TRANSIENT_MAX_RETRIES);
    }

    private void routeMiHome(String id, VoiceAdapter.Proposal proposal, int transientRetriesRemaining) {
        LynkConfirmation toggle = proposal.toggle();
        CarAction action;
        BrandAdapter.Control control;
        if (toggle != null) {
            String function = toggle.functionName();
            LynkVoiceSelection selection = selectLynkVoiceControl(
                    app.activeBrand().resolve(), toggle, proposal.direction());
            if (selection.ambiguous()) {
                app.reportMiHomeControl(proposal.label(), ControlStage.BLOCKED,
                        "官方卡片有多个" + function + "按钮，请在穿戴端选择");
                return;
            }
            if (selection.control() == null) {
                String notice = liveControlNotice(controlPause(), false);
                app.reportMiHomeControl(proposal.label(), ControlStage.BLOCKED,
                        notice.isEmpty() ? "未识别到可用的领克" + function + "按钮" : notice);
                return;
            }
            action = selection.action();
            control = selection.control();
        } else {
            Map<CarAction, BrandAdapter.Control> controls = app.activeBrand().resolve();
            ResolvedVoiceControl resolved = resolveVoiceControl(controls, proposal.action(), proposal.direction());
            action = resolved.action();
            control = resolved.control();
            if (shouldRetryMiHomeTransientLoading(
                    app.brand != null && app.brand.controls != null,
                    control,
                    transientRetriesRemaining)) {
                BrandConfig expectedBrand = app.brand;
                int nextRetries = transientRetriesRemaining - 1;
                main.postDelayed(() -> {
                    if (app.brand != expectedBrand || !app.miHomeReady()) return;
                    routeMiHome(id, proposal, nextRetries);
                }, MI_HOME_TRANSIENT_RETRY_INTERVAL_MS);
                return;
            }
        }
        boolean stateCheck = confirmations.switchStateCheckEnabled();
        String blocked = voiceBlockedReason(action, control, proposal.direction(), proposal.label(), stateCheck);
        if (blocked.isEmpty()) {
            if (toggle != null && !app.widgets.hasValidReading(control.target().cardId())) {
                blocked = "当前卡片状态不可读，请先刷新领克车况";
            }
            if (blocked.isEmpty() && stateCheck) {
                blocked = proposal.directionBlock(control.wearDirection());
            }
        }
        if (confirmations.currentMiHome() != null && confirmations.pendingMiHome() == null) confirmations.clearMiHome();
        DispatchResult result;
        if (!blocked.isEmpty()) {
            result = new DispatchResult("blocked", blocked);
        } else if (confirmations.pendingMiHome() != null) {
            result = new DispatchResult("blocked", "已有语音指令等待手机确认");
        } else if (confirmations.confirmationSettings(action, control.target()).voice()) {
            String title = app.brand.controls == null ? proposal.label() : control.target().title();
            confirmations.requestMiHome(id, action, control.target(), title, toggle);
            result = new DispatchResult("confirm", "请在手机确认米家语音操作");
        } else if (app.brand.controls != null) {
            String title = control.target().title();
            Log.i(TAG, "event=dispatch_result id=" + id + " type=voice action=" + action.id
                    + " result=direct_refresh");
            confirmLi(app.brand, action, control, LegacyEntry.MI_HOME, title, app::miHomeReady,
                    (state, note) -> reportMiHomeResult(title, new DispatchResult(state, note)));
            return;
        } else if (app.brand.ownerButtons != null) {
            result = dispatchOwnerControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, action,
                    control.target(), null, control.target().title()));
        } else {
            result = dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, action, control.target(),
                    inCardVoiceConfirmation(action, control.target(), toggle), proposal.label()));
        }
        Log.i(TAG, "event=dispatch_result id=" + id + " type=voice action=" + action.id
                + " result=" + result.state());
        if (!"dispatched".equals(result.state())
                && !BandMessage.WAITING_UNLOCK_FEATURE.equals(result.state())) {
            recordDispatch(LegacyEntry.MI_HOME.name(), action.id, result.state(), result.note());
        }
        reportMiHomeResult(proposal.label(), result);
    }

    static ControlStage mapMiHomeControlStage(String dispatchState) {
        if (dispatchState == null) return ControlStage.UNKNOWN;
        return switch (dispatchState) {
            case BandMessage.WAITING_UNLOCK_FEATURE -> ControlStage.WAITING_UNLOCK;
            case "awaiting_confirm" -> ControlStage.AWAITING_CONFIRM;
            case "confirm", "phone_confirm" -> ControlStage.CONFIRM;
            case "dispatched", "satisfied" -> ControlStage.DISPATCHED;
            case "verified" -> ControlStage.READ_BACK;
            case "blocked" -> ControlStage.BLOCKED;
            default -> ControlStage.UNKNOWN;
        };
    }

    private void reportMiHomeResult(String title, DispatchResult result) {
        ControlStage stage = mapMiHomeControlStage(result.state());
        String detail = switch (stage) {
            case DISPATCHED -> "satisfied".equals(result.state()) ? result.note() : "";
            case UNKNOWN -> (result.note() == null || result.note().isEmpty())
                    ? ("请到" + app.brand.appName + " App 查看") : result.note();
            default -> result.note();
        };
        app.reportMiHomeControl(title, stage, detail);
    }

    record ResolvedVoiceControl(CarAction action, BrandAdapter.Control control) {}

    static ResolvedVoiceControl resolveVoiceControl(
            Map<CarAction, BrandAdapter.Control> controls,
            CarAction requestedAction,
            ControlDirection requiredDirection) {
        if (controls == null || requestedAction == null) {
            return new ResolvedVoiceControl(requestedAction, null);
        }
        CarAction action = requestedAction;
        if (action == CarAction.WINDOW_OPEN) {
            if (requiredDirection == ControlDirection.CLOSE) {
                action = WindowControl.preferredCloseAction(controls);
            } else if (requiredDirection == null) {
                action = WindowControl.preferredToggleAction(controls);
            }
        }
        BrandAdapter.Control primary = controls.get(action);
        if (requiredDirection != null) {
            if (primary != null && primary.wearDirection() == requiredDirection) {
                return new ResolvedVoiceControl(action, primary);
            }
            CarAction companion = GalaxyWidgets.companionDirectionalAction(requestedAction);
            if (companion != null) {
                BrandAdapter.Control secondary = controls.get(companion);
                if (secondary != null && (secondary.wearDirection() == requiredDirection || primary == null)) {
                    return new ResolvedVoiceControl(companion, secondary);
                }
            }
        }
        return new ResolvedVoiceControl(action, primary);
    }

    boolean hasVoiceCommand(CarAction action, BrandAdapter.Target target) {
        CarAction canonical = app.brand.canonicalControlAction(action);
        for (MiHomeVoice.Command command : MiHomeVoice.commands(app.brand.namespace)) {
            if (command == MiHomeVoice.Command.TEST) continue;
            LynkConfirmation toggle = MiHomeVoice.toggle(app.brand.namespace, command);
            CarAction cmdAction = MiHomeVoice.action(app.brand, command);
            if (toggle == null ? (action == cmdAction || canonical == cmdAction) : matchesLynkToggle(target, toggle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean voiceTargetMatches(ConfirmationCoordinator.VoiceConfirmation pending, BrandAdapter.Control control) {
        return control != null && control.target() != null && pending.targetKey().equals(control.target().key());
    }

    void respondToVoiceConfirmation(ConfirmationCoordinator.VoiceConfirmation pending, boolean accept,
                                    BooleanSupplier screenReady) {
        if (!pending.equals(confirmations.pendingMiHome())) {
            app.setResult("米家语音确认已失效，请重新触发");
            return;
        }
        confirmations.clearMiHome();
        if (!accept) {
            app.reportMiHomeControl(pending.title(), ControlStage.CANCELLED, "");
            return;
        }
        BrandAdapter.Control control = control(pending.action());
        boolean stateCheck = confirmations.switchStateCheckEnabled();
        ControlDirection requiredDir = pending.toggle() == null ? null : pending.toggle().requiredDirection();
        String blocked = voiceBlockedReason(pending.action(), control, requiredDir, pending.title(), stateCheck);
        if (!app.voiceEnabled() || pending.brand() != app.brand || !voiceTargetMatches(pending, control)) blocked = "车控授权或按钮已变化";
        else if (pending.toggle() != null && !app.widgets.hasValidReading(control.target().cardId())) {
            blocked = "当前卡片状态不可读，请先刷新领克车况";
        } else if (blocked.isEmpty() && requiredDir != null
                && stateCheck
                && requiredDir != control.wearDirection()) {
            blocked = MiHomeVoice.formatDirectionBlockMessage(
                    app.brand.namespace, pending.action(), requiredDir, pending.title(), control.wearDirection());
        }
        if (blocked.isEmpty() && app.brand.controls != null) {
            confirmLi(app.brand, pending.action(), control, LegacyEntry.MI_HOME,
                    () -> screenReady.getAsBoolean() && app.miHomeReady(),
                    (state, note) -> reportMiHomeResult(pending.title(), new DispatchResult(state, note)));
            return;
        }
        if (blocked.isEmpty() && app.brand.ownerButtons != null) {
            if (!screenReady.getAsBoolean() || !app.miHomeReady()) {
                blocked = "请在已解锁的手机上确认并保持米家通知监听";
            } else {
                DispatchResult result = dispatchOwnerControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null,
                        pending.action(), control.target(), null, pending.title()));
                Log.i(TAG, "event=dispatch_result id=" + pending.id() + " type=voice_confirmation action="
                        + pending.action().id + " result=" + result.state());
                reportMiHomeResult(pending.title(), result);
                return;
            }
        }
        DispatchResult result = blocked.isEmpty()
                ? dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, pending.action(), control.target(),
                        inCardVoiceConfirmation(pending.action(), control.target(), pending.toggle()), pending.title()))
                : new DispatchResult("blocked", blocked);
        Log.i(TAG, "event=dispatch_result id=" + pending.id() + " type=voice_confirmation action="
                + pending.action().id + " result=" + result.state());
        reportMiHomeResult(pending.title(), result);
    }

    record LynkVoiceSelection(CarAction action, BrandAdapter.Control control, boolean ambiguous) {}

    static LynkVoiceSelection selectLynkVoiceControl(
            Map<CarAction, BrandAdapter.Control> controls,
            LynkConfirmation toggle,
            ControlDirection requiredDirection) {
        if (controls == null || toggle == null) return new LynkVoiceSelection(null, null, false);
        List<Map.Entry<CarAction, BrandAdapter.Control>> matches = new ArrayList<>();
        for (var entry : controls.entrySet()) {
            BrandAdapter.Control candidate = entry.getValue();
            if (candidate == null || candidate.target() == null) continue;
            if (matchesLynkToggle(candidate.target(), toggle)) {
                matches.add(entry);
            }
        }
        if (matches.isEmpty()) return new LynkVoiceSelection(null, null, false);
        if (matches.size() == 1) {
            var single = matches.get(0);
            return new LynkVoiceSelection(single.getKey(), single.getValue(), false);
        }
        if (toggle == LynkConfirmation.CLOSE && requiredDirection == ControlDirection.CLOSE) {
            boolean hasVent = false;
            boolean hasFull = false;
            for (var entry : matches) {
                if ("车窗微开".equals(entry.getValue().target().lynkCategory())) hasVent = true;
                else hasFull = true;
            }
            if (hasVent && hasFull && matches.size() == 2) {
                List<Map.Entry<CarAction, BrandAdapter.Control>> closable = new ArrayList<>();
                Map.Entry<CarAction, BrandAdapter.Control> unknown = null;
                for (var entry : matches) {
                    ControlDirection dir = entry.getValue().wearDirection();
                    if (dir == ControlDirection.CLOSE) closable.add(entry);
                    else if (dir == null && unknown == null) unknown = entry;
                }
                if (closable.size() == 1) {
                    var chosen = closable.get(0);
                    return new LynkVoiceSelection(chosen.getKey(), chosen.getValue(), false);
                }
                if (closable.isEmpty()) {
                    var fallback = unknown != null ? unknown : matches.get(0);
                    return new LynkVoiceSelection(fallback.getKey(), fallback.getValue(), false);
                }
            }
        }
        return new LynkVoiceSelection(null, null, true);
    }

    static boolean matchesLynkToggle(BrandAdapter.Target target, LynkConfirmation toggle) {
        if (target == null || toggle == null) return false;
        return switch (toggle) {
            case WINDOW_TOGGLE, CLOSE -> target.isLynkWindow();
            case VENT -> target.isLynkWindow() && "车窗微开".equals(target.lynkCategory());
            case OPEN -> target.isLynkWindow() && !"车窗微开".equals(target.lynkCategory());
            case LOCK_TOGGLE, LOCK, UNLOCK -> target.isLynkLock();
            case TRUNK_TOGGLE, TRUNK_OPEN, TRUNK_CLOSE -> target.isLynkTrunk();
            case CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE -> target.isLynkClimate();
            case FIND -> target.isLynkFind();
            case ENGINE, ENGINE_OPEN, ENGINE_CLOSE -> target.isLynkEngine();
            case SUNROOF, SUNROOF_OPEN, SUNROOF_CLOSE -> target.isLynkSunroof();
            case SUNSHADE -> target.isLynkSunshade();
            case HEAT, HEAT_OPEN, HEAT_CLOSE -> target.isLynkHeat();
            case COOL, COOL_OPEN, COOL_CLOSE -> target.isLynkCool();
            case PURIFY, PURIFY_OPEN, PURIFY_CLOSE -> target.isLynkPurify();
            case DEFROST, DEFROST_OPEN, DEFROST_CLOSE -> target.isLynkDefrost();
            case SENTRY, SENTRY_OPEN, SENTRY_CLOSE -> target.isLynkSentry();
            case CHARGE_PORT -> target.isLynkChargePort();
            default -> false;
        };
    }

    private static boolean legacyWear(WearTransport.Session session) {
        return session.transport() == ModuleRegistry.Wear.VELA
                || session.transport() == ModuleRegistry.Wear.SPP
                || session.transport() == ModuleRegistry.Wear.BLUEOS_BLE
                || session.transport() == ModuleRegistry.Wear.ZEPP_LOOPBACK
                || session.transport() == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
    }

    static boolean missingRequiredDirection(BandMessage request) {
        return request.direction() == null && (request.action() == CarAction.LI_REMOTE
                || request.action() == CarAction.CHARGE_PORT);
    }

    static boolean isControlUsableWithStatePolicy(BrandAdapter.Control control, boolean switchStateCheck) {
        return control != null
                && control.target() != null
                && (control.ready() || (!switchStateCheck && GarageApp.isDirectionUnknownBlock(control)));
    }

    private boolean isControlUsable(BrandAdapter.Control control) {
        return isControlUsableWithStatePolicy(control, confirmations.switchStateCheckEnabled());
    }

    private boolean isUnnecessaryForegroundLaunch() {
        return isUnnecessaryForegroundLaunch(null, null);
    }

    private boolean isUnnecessaryForegroundLaunch(CarAction action, ControlDirection direction) {
        return ForegroundLaunchPolicy.resolveExecution(
                app.brand, action, direction,
                confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot())
                .unnecessaryUserForegroundOverride();
    }

    private void maybePrewarmShizukuOnPrepare(CarAction action, ControlDirection direction) {
        app.trip.prepareWear();
        if (!jump.enabled()) return;
        ForegroundLaunchPolicy.ExecutionDecision decision = ForegroundLaunchPolicy.resolveExecution(
                app.brand, action, direction,
                confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot());
        if (decision.deferUntilUnlocked()) {
            jump.prewarmForUpcomingExecute();
        }
    }

    static String resolveJumpFallbackReplyNote(String detailedReason,
                                               String lastFailureFromJump,
                                               String compactWearReceipt,
                                               boolean forWearable) {
        String cleanDetail = (detailedReason == null || detailedReason.trim().isEmpty())
                ? "临时屏幕未就绪" : detailedReason.trim();
        if (forWearable
                && compactWearReceipt != null
                && !compactWearReceipt.trim().isEmpty()
                && cleanDetail.equals(lastFailureFromJump)) {
            return compactWearReceipt.trim();
        }
        return cleanDetail + "，未点击，按原设置解锁后继续";
    }

    private boolean acceptsWearTarget(WearTransport.Session session, BandMessage request) {
        long candidates = request.vehicleId().isEmpty() ? app.boundVehicles().stream()
                .filter(v -> v.brandId().equals(app.brand.id)).limit(2).count() : 0;
        if (WearVehicleSwitchProtocol.matchesControlTarget(request.vehicleId(), app.activeVehicleId(), candidates)) {
            return true;
        }
        app.reply(session, request, "blocked", request.vehicleId().isEmpty()
                ? "同品牌多车，请更新穿戴端并刷新车况" : "座驾已切换，请刷新车况后重新选择");
        return false;
    }

    void prepare(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session) || !acceptsWearTarget(session, request)) return;
        if (app.brand.controls == null) {
            prepareCurrent(session, request);
            return;
        }
        if (!app.brand.id.equals(request.brand())
                || (confirmations.switchStateCheckEnabled()
                && !app.brand.controls.isStatelessTap(request.action())
                && missingRequiredDirection(request))) {
            app.reply(session, request, "blocked", "请核对品牌和车控方向后重新选择");
            return;
        }
        String earlyFgBlock = ForegroundLaunchPolicy.prepareBlockedHint(
                app.brand, request.action(), request.direction(), false,
                confirmations.foregroundLaunchEnabled(), externalCarApp(), true,
                jump.prereqSnapshot(), app.learnedForegroundSnapshot());
        if (!earlyFgBlock.isEmpty()) {
            app.reply(session, request, "blocked", earlyFgBlock);
            return;
        }
        maybePrewarmShizukuOnPrepare(request.action(), request.direction());
        if (!confirmations.strictRefreshEnabled()) {
            BrandAdapter.Control current = control(request.action());
            if (!app.isArmed() || liPending != null || controlPause() != ControlPause.NONE
                    || !isControlUsable(current)) {
                app.reply(session, request, "blocked", "请核对" + externalCarBrand() + "小组件和车控授权");
                return;
            }
            prepareCurrent(session, request);
            return;
        }
        refreshLi(request.action(), control(request.action()), () -> app.hasService() && app.link.isCurrent(session),
                target -> prepareCurrent(session, request), (state, note) -> app.reply(session, request, state, note));
    }

    static final String OFFICIAL_SLOT_BADGE_FAILURE_TEXT = "指令执行失败";
    static final long REFRESH_CALLBACK_LIMIT_MS = 10_500L;

    static boolean canAcceptRefreshResult(String state, boolean canUseCachedCard, boolean minutePrecision,
                                          long previousTime, long updatedAt, long ageMs, long elapsedMs) {
        return canAcceptRefreshResult(state, canUseCachedCard, false, minutePrecision,
                previousTime, updatedAt, ageMs, elapsedMs);
    }

    static boolean canAcceptRefreshResult(String state, boolean canUseCachedCard,
                                          boolean bypassMissingRefreshButton, boolean minutePrecision,
                                          long previousTime, long updatedAt, long ageMs, long elapsedMs) {
        return canAcceptRefreshResult(state, canUseCachedCard, bypassMissingRefreshButton,
                minutePrecision, false, previousTime, updatedAt, ageMs, elapsedMs);
    }

    static boolean canAcceptRefreshResult(String state, boolean canUseCachedCard,
                                          boolean bypassMissingRefreshButton, boolean minutePrecision,
                                          boolean contentChanged,
                                          long previousTime, long updatedAt, long ageMs, long elapsedMs) {
        if (elapsedMs < 0L || elapsedMs > REFRESH_CALLBACK_LIMIT_MS) return false;
        boolean cachedFreshCard = "cached".equals(state) && canUseCachedCard;
        boolean allowStaleWithoutRefreshButton = cachedFreshCard && bypassMissingRefreshButton;
        if (ageMs < 0L || ageMs == Long.MAX_VALUE
                || (!allowStaleWithoutRefreshButton && ageMs > GalaxyWidgets.EXTERNAL_CONTROL_MAX_AGE_MS)) {
            return false;
        }
        if (updatedAt <= 0L || updatedAt < previousTime) return false;
        if (!"refreshed".equals(state) && !cachedFreshCard) return false;
        boolean sameTimeAllowed = minutePrecision || contentChanged || cachedFreshCard;
        return updatedAt > previousTime || sameTimeAllowed;
    }

    static final String STRICT_REFRESH_DISABLE_SUFFIX =
            "（可在「车控授权 → 授权确认」关闭「控车前强制刷新」即点即发）";

    static String refreshFailureMessage(String brandName, String state, long elapsedMs, long ageMs) {
        return refreshFailureMessage(brandName, state, elapsedMs, ageMs, false);
    }

    static String refreshFailureMessage(String brandName, String state, long elapsedMs, long ageMs,
                                        boolean strictRefreshEnabled) {
        boolean expired = ageMs < 0L || ageMs > GalaxyWidgets.EXTERNAL_CONTROL_MAX_AGE_MS;
        boolean timedOut = elapsedMs > REFRESH_CALLBACK_LIMIT_MS
                || (!"refreshed".equals(state) && elapsedMs >= 8_500L);
        String suffix = (strictRefreshEnabled && (timedOut || expired))
                ? STRICT_REFRESH_DISABLE_SUFFIX : "";
        if (timedOut && expired) return brandName + "刷新超时（9 秒未回帧）且车况已超过 10 分钟，请稍后重试" + suffix;
        if (timedOut) return brandName + "刷新超时（9 秒未回帧），请稍后重试" + suffix;
        if (expired) return brandName + "车况数据已过期（超过 10 分钟），请稍后重试" + suffix;
        return brandName + "车况未更新，请稍后重试";
    }

    private void refreshLi(CarAction action, BrandAdapter.Control before, BooleanSupplier entryReady,
                           java.util.function.Consumer<BrandAdapter.Target> ready, GalaxyWidgets.RefreshResult result) {
        String brandName = externalCarBrand();
        if (!entryReady.getAsBoolean() || !app.isArmed() || !isControlUsable(before)) {
            result.accept("blocked", "请核对" + brandName + "小组件和车控授权");
            return;
        }
        ControlPause pause = controlPause();
        if (liPending != null || pause != ControlPause.NONE) {
            String notice = liveControlNotice(pause == ControlPause.NONE ? ControlPause.DISPATCH : pause, false);
            result.accept("blocked", notice.isEmpty() ? ("正在同步" + brandName + "车况") : notice);
            return;
        }
        long generation = ++liGeneration;
        confirmations.clearWearable();
        var widgets = app.widgets;
        var card = widgets.primary();
        boolean hasVehicleName = !app.brand.mileageValue.isEmpty();
        String vehicle = hasVehicleName ? widgets.liVehicle() : "";
        CarImage.Packaged beforeImage = hasVehicleName ? null : widgets.carImage();
        String beforeImageHash = beforeImage == null ? "" : beforeImage.hash();
        VehicleStatus beforeReading = widgets.read();
        long previousTime = beforeReading.updatedAt();
        String beforeCoreSig = WidgetReadBackJudge.buildSettledCoreSignature(beforeReading, "");
        long started = SystemClock.elapsedRealtime();
        widgets.refresh((state, note) -> {
            var reading = widgets.read();
            long age = widgets.externalControlReadingAgeMs(System.currentTimeMillis());
            long elapsed = SystemClock.elapsedRealtime() - started;
            boolean canUseCached = app.brand.controls != null && widgets.canUseCachedControlReading();
            boolean bypassMissingRefresh = app.brand.controls != null && widgets.canBypassMissingRefreshButton();
            boolean minutePrecision = (app.brand.controls != null && app.brand.controls.minutePrecision())
                    || BrandPack.hasRelativeTimestampPrecision(reading.updatedLabel());
            String afterCoreSig = WidgetReadBackJudge.buildSettledCoreSignature(reading, beforeReading.motion());
            boolean contentChanged = !beforeCoreSig.equals(afterCoreSig)
                    || WidgetReadBackJudge.CONTENT_REFRESHED_NOTE.equals(note);
            if (generation != liGeneration || !entryReady.getAsBoolean() || !app.isArmed()
                    || widgets != app.widgets || card != widgets.primary()
                    || !canAcceptRefreshResult(state, canUseCached, bypassMissingRefresh, minutePrecision,
                            contentChanged, previousTime, reading.updatedAt(), age, elapsed)) {
                result.accept("blocked", refreshFailureMessage(
                        brandName, state, elapsed, age, confirmations.strictRefreshEnabled()));
                return;
            }
            verifyRefreshedLiControl(
                    generation,
                    brandName,
                    action,
                    before,
                    widgets,
                    card,
                    hasVehicleName,
                    vehicle,
                    beforeImageHash,
                    entryReady,
                    ready,
                    result,
                    POST_REFRESH_TRANSIENT_MAX_RETRIES);
        });
    }

    static final long POST_REFRESH_TRANSIENT_RETRY_INTERVAL_MS = 250L;
    static final int POST_REFRESH_TRANSIENT_MAX_RETRIES = 4;

    enum PostRefreshCheckOutcome {
        READY,
        WAIT_TRANSIENT,
        BLOCK_TRANSIENT_TIMEOUT,
        BLOCK_CHANGED
    }

    static boolean isTransientRefreshControl(BrandAdapter.Control control, boolean cardLoadingOrConfirmVisible) {
        if (cardLoadingOrConfirmVisible) return true;
        if (control == null) return false;
        return ControlPolicy.isTransientWidgetBlock(control.slotState(), control.blockedReason());
    }

    static PostRefreshCheckOutcome evaluatePostRefreshControl(
            boolean vehicleChanged,
            BrandAdapter.Control before,
            BrandAdapter.Control after,
            boolean switchStateCheck,
            boolean cardLoadingOrConfirmVisible) {
        if (vehicleChanged) {
            return cardLoadingOrConfirmVisible
                    ? PostRefreshCheckOutcome.WAIT_TRANSIENT
                    : PostRefreshCheckOutcome.BLOCK_CHANGED;
        }
        if (isTransientRefreshControl(after, cardLoadingOrConfirmVisible)) {
            return PostRefreshCheckOutcome.WAIT_TRANSIENT;
        }
        if (!isControlUsableWithStatePolicy(after, switchStateCheck)
                || before == null || before.target() == null
                || !before.target().slot().equals(after.target().slot())
                || !before.target().title().equals(after.target().title())
                || (switchStateCheck && before.target().direction() != after.target().direction())) {
            return PostRefreshCheckOutcome.BLOCK_CHANGED;
        }
        return PostRefreshCheckOutcome.READY;
    }

    static String postRefreshBlockMessage(String brandName, PostRefreshCheckOutcome outcome) {
        if (outcome == PostRefreshCheckOutcome.BLOCK_TRANSIENT_TIMEOUT) {
            return brandName + "小组件仍在刷新，请稍后重试";
        }
        return brandName + "按钮或方向已变化，请重新选择";
    }

    private void verifyRefreshedLiControl(long generation,
                                          String brandName,
                                          CarAction action,
                                          BrandAdapter.Control before,
                                          GalaxyWidgets widgets,
                                          GalaxyWidgets.Card card,
                                          boolean hasVehicleName,
                                          String vehicle,
                                          String beforeImageHash,
                                          BooleanSupplier entryReady,
                                          java.util.function.Consumer<BrandAdapter.Target> ready,
                                          GalaxyWidgets.RefreshResult result,
                                          int retriesRemaining) {
        if (generation != liGeneration || !entryReady.getAsBoolean() || !app.isArmed()
                || widgets != app.widgets || card != widgets.primary()) {
            result.accept("blocked", brandName + "车况或确认已失效，请重新选择");
            return;
        }
        CarImage.Packaged afterImage = hasVehicleName ? null : widgets.carImage();
        String afterImageHash = afterImage == null ? "" : afterImage.hash();
        boolean vehicleChanged = hasVehicleName
                ? (vehicle.isEmpty() || !vehicle.equals(widgets.liVehicle()))
                : (widgets.showsSetup(card)
                        || (!beforeImageHash.isEmpty() && !afterImageHash.isEmpty()
                                && !beforeImageHash.equals(afterImageHash)));
        boolean cardLoadingOrConfirm = widgets.effectiveCardLoading(card)
                || widgets.hasOfficialConfirmation(card.id);
        BrandAdapter.Control after = control(action);
        PostRefreshCheckOutcome outcome = evaluatePostRefreshControl(
                vehicleChanged,
                before,
                after,
                confirmations.switchStateCheckEnabled(),
                cardLoadingOrConfirm);
        if (outcome == PostRefreshCheckOutcome.WAIT_TRANSIENT) {
            if (retriesRemaining > 0) {
                int nextRetries = retriesRemaining - 1;
                main.postDelayed(() -> verifyRefreshedLiControl(
                        generation, brandName, action, before, widgets, card,
                        hasVehicleName, vehicle, beforeImageHash, entryReady, ready, result,
                        nextRetries), POST_REFRESH_TRANSIENT_RETRY_INTERVAL_MS);
                return;
            }
            result.accept("blocked", postRefreshBlockMessage(
                    brandName, PostRefreshCheckOutcome.BLOCK_TRANSIENT_TIMEOUT));
            return;
        }
        if (outcome != PostRefreshCheckOutcome.READY) {
            result.accept("blocked", postRefreshBlockMessage(brandName, outcome));
            return;
        }
        ready.accept(after.target());
    }

    void confirmExternalOnPhone(BrandConfig brand, CarAction action, BrandAdapter.Control selected,
                          BooleanSupplier screenReady, GalaxyWidgets.RefreshResult result) {
        if (brand.ownerButtons != null) {
            if (!screenReady.getAsBoolean() || app.brand != brand || !isControlUsable(selected)
                    || !selected.equals(control(action))) {
                result.accept("blocked", "车控按钮已变化，请重新选择");
                return;
            }
            DispatchResult sent = dispatchOwnerControl(new AuthorizedTarget(LegacyEntry.PHONE_WIDGET, null,
                    action, selected.target(), null, null));
            result.accept(sent.state(), sent.note());
            return;
        }
        confirmLi(brand, action, selected, LegacyEntry.PHONE_WIDGET, screenReady, result);
    }

    private boolean rearTriggerScopeActive;
    private boolean rearTriggerAllowWhileLocked;
    private boolean rearTriggerDoubleTapVerified;
    private CarAction lastRearObservedAction;
    private String lastRearObservedVehicleId = "";
    private String lastRearObservedLabel = "";
    private long lastRearObservedElapsedMs;
    private long phoneWidgetRecordedSeq;

    void recordRearScreenDiagnosticHistory(String actionId, String state, String note) {
        String safeAct = (actionId == null || actionId.trim().isEmpty()) ? "unknown" : actionId.trim();
        String safeState = (state == null || state.trim().isEmpty()) ? "blocked" : state.trim();
        ledger.recordHistoryOnly(System.currentTimeMillis(), "REAR_CARD", safeAct, safeState, note);
    }

    void clearRearObservationTracking(CarAction action) {
        if (action == null || lastRearObservedAction == action) {
            lastRearObservedAction = null;
        }
    }

    void prewarmProximityJumpIfNeeded() {
        if (app.brand == null || !jump.enabled()) {
            return;
        }
        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(
                app.brand, app.learnedForegroundSnapshot())) {
            jump.prewarmForProximityApproach();
        }
    }

    void prewarmJumpForRearTap(CarAction action, ControlDirection direction) {
        maybePrewarmShizukuOnPrepare(action, direction);
    }

    void confirmRearCockpitOnPhone(
            BrandConfig brand,
            CarAction action,
            String displayLabel,
            BrandAdapter.Control selected,
            boolean allowWhileLocked,
            boolean doubleTapVerified,
            BooleanSupplier screenReady,
            GalaxyWidgets.RefreshResult result) {
        this.rearTriggerScopeActive = true;
        this.rearTriggerAllowWhileLocked = allowWhileLocked;
        this.rearTriggerDoubleTapVerified = doubleTapVerified;
        this.lastRearObservedAction = action;
        this.lastRearObservedVehicleId = app.activeVehicleId() == null ? "" : app.activeVehicleId();
        this.lastRearObservedLabel = (displayLabel == null || displayLabel.trim().isEmpty())
                ? (action == null ? "车控" : action.label)
                : displayLabel.trim();
        this.lastRearObservedElapsedMs = SystemClock.elapsedRealtime();
        final long seqBefore = this.phoneWidgetRecordedSeq;
        GalaxyWidgets.RefreshResult trackedResult = (state, note) -> {
            if (!"dispatched".equals(state)) {
                clearRearObservationTracking(action);
            }
            if (this.phoneWidgetRecordedSeq == seqBefore) {
                recordRearScreenDiagnosticHistory(
                        action == null ? "unknown" : action.id,
                        state,
                        note);
            }
            if (result != null) {
                result.accept(state, note);
            }
        };
        try {
            confirmPhoneCockpitOnPhone(brand, action, selected, screenReady, trackedResult);
        } finally {
            this.rearTriggerScopeActive = false;
            this.rearTriggerAllowWhileLocked = false;
            this.rearTriggerDoubleTapVerified = false;
        }
    }

    private void notifyRearObservationIfTracked(
            CarAction action,
            String vehicleId,
            XiaomiRearEnhancementPolicy.ExecutionStage stage,
            String detail,
            boolean terminal) {
        if (lastRearObservedAction == null || action != lastRearObservedAction) return;
        String safeVeh = vehicleId == null ? "" : vehicleId;
        if (!lastRearObservedVehicleId.isEmpty() && !safeVeh.isEmpty()
                && !lastRearObservedVehicleId.equals(safeVeh)) {
            return;
        }
        long ageMs = SystemClock.elapsedRealtime() - lastRearObservedElapsedMs;
        if (ageMs < 0L || ageMs > 30_000L) {
            lastRearObservedAction = null;
            return;
        }
        String label = lastRearObservedLabel;
        if (terminal) {
            lastRearObservedAction = null;
        }
        XiaomiRearCardController rear = app.xiaomiRearCard();
        if (rear != null) {
            rear.onExecutionObservationOutcome(stage, label, detail);
        }
    }

    private boolean isPrimaryDisplayOffWithRearInteractive() {
        android.hardware.display.DisplayManager dm =
                app.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display def = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        boolean primaryOff = def != null && def.getState() == android.view.Display.STATE_OFF;
        XiaomiRearCardController rear = app.xiaomiRearCard();
        boolean rearInteractive = rear != null
                && rear.isRearScreenSupported()
                && rear.displayHelper().hasHardwareRearDisplay()
                && rear.displayHelper().isRearDisplayInteractive();
        return primaryOff && rearInteractive;
    }

    void confirmPhoneCockpitOnPhone(BrandConfig brand, CarAction action, BrandAdapter.Control selected,
                                    BooleanSupplier screenReady, GalaxyWidgets.RefreshResult result) {
        if (brand == null || brand.readOnly() || action == null) {
            result.accept("blocked", "当前品牌不支持远程车控");
            return;
        }
        if (brand.externalControl()) {
            confirmExternalOnPhone(brand, action, selected, screenReady, result);
            return;
        }
        if (!screenReady.getAsBoolean() || !app.isArmed() || app.brand != brand
                || confirmations.pendingMiHome() != null) {
            result.accept("blocked", "车控授权已变化或有语音操作等待确认");
            return;
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) {
            result.accept("blocked", blocked);
            return;
        }
        BrandAdapter.Control current = control(action);
        boolean stateCheck = confirmations.switchStateCheckEnabled();
        boolean selectedUsable = isControlUsableWithStatePolicy(selected, stateCheck);
        boolean currentUsable = isControlUsableWithStatePolicy(current, stateCheck);
        if (!selectedUsable || !currentUsable
                || !selected.target().slot().equals(current.target().slot())
                || !selected.target().fingerprint().equals(current.target().fingerprint())
                || (stateCheck && selected.target().direction() != current.target().direction())) {
            result.accept("blocked", "车控按钮或状态已变化，请重新点击");
            return;
        }
        DispatchResult sent = dispatchControl(new AuthorizedTarget(
                LegacyEntry.PHONE_WIDGET, null, action, current.target(),
                inCardConfirmation(action, current.target()), null));
        result.accept(sent.state(), sent.note());
    }

    private void confirmLi(BrandConfig brand, CarAction action, BrandAdapter.Control selected,
                           LegacyEntry entry, BooleanSupplier entryReady, GalaxyWidgets.RefreshResult result) {
        confirmLi(brand, action, selected, entry, null, entryReady, result);
    }

    private void confirmLi(BrandConfig brand, CarAction action, BrandAdapter.Control selected,
                           LegacyEntry entry, String voiceTitle, BooleanSupplier entryReady,
                           GalaxyWidgets.RefreshResult result) {
        if (app.brand != brand || brand.controls == null || selected == null || !selected.equals(control(action))) {
            result.accept("blocked", "车控按钮已变化，请重新选择");
            return;
        }
        ControlDirection selDir = selected.target() == null ? null : selected.target().direction();
        String earlyFgBlock = ForegroundLaunchPolicy.prepareBlockedHint(
                brand, action, selDir, selected.target() != null,
                confirmations.foregroundLaunchEnabled(), externalCarApp(), false,
                jump.prereqSnapshot(), app.learnedForegroundSnapshot());
        if (!earlyFgBlock.isEmpty()) {
            result.accept("blocked", earlyFgBlock);
            return;
        }
        if (!confirmations.strictRefreshEnabled()) {
            String brandName = externalCarBrand();
            if (!entryReady.getAsBoolean() || !app.isArmed() || !isControlUsable(selected)) {
                result.accept("blocked", "请核对" + brandName + "小组件和车控授权");
                return;
            }
            ControlPause pause = controlPause();
            if (liPending != null || pause != ControlPause.NONE) {
                String notice = liveControlNotice(pause == ControlPause.NONE ? ControlPause.DISPATCH : pause, false);
                result.accept("blocked", notice.isEmpty() ? ("正在同步" + brandName + "车况") : notice);
                return;
            }
            dispatchLi(new AuthorizedTarget(entry, null, action, selected.target(), null, voiceTitle),
                    "", entryReady, result);
            return;
        }
        refreshLi(action, selected, entryReady,
                target -> dispatchLi(new AuthorizedTarget(entry, null, action, target, null, voiceTitle),
                        "", entryReady, result), result);
    }

    private String externalCarBrand() {
        if (app.brand.ownerButtons != null) return app.brand.name;
        return app.brand.controls != null && app.brand.controls.isIconButtons() ? app.brand.name : "理想";
    }

    private String externalCarApp() {
        if (app.brand.ownerButtons != null) return app.brand.appName;
        return app.brand.controls != null && app.brand.controls.isIconButtons() ? app.brand.appName : "理想汽车";
    }

    static String dispatchLiEntryOrStaleMessage(String brandName, boolean entryReady, boolean staleStrictReading) {
        if (entryReady && staleStrictReading) {
            return brandName + "车况或确认已失效，请重新选择" + STRICT_REFRESH_DISABLE_SUFFIX;
        }
        return brandName + "车况或确认已失效，请重新选择";
    }

    private void dispatchLi(AuthorizedTarget authorized, String token, BooleanSupplier entryReady,
                            GalaxyWidgets.RefreshResult result) {
        long age = app.widgets.externalControlReadingAgeMs(System.currentTimeMillis());
        boolean bypassMissingRefresh = app.brand.controls != null && app.widgets.canBypassMissingRefreshButton();
        boolean staleStrictReading = confirmations.strictRefreshEnabled()
                && (age < 0L || age == Long.MAX_VALUE
                        || (!bypassMissingRefresh && age > GalaxyWidgets.EXTERNAL_CONTROL_MAX_AGE_MS));
        boolean readyNow = entryReady.getAsBoolean();
        if (!readyNow || staleStrictReading) {
            result.accept("blocked", dispatchLiEntryOrStaleMessage(externalCarBrand(), readyNow, staleStrictReading));
            return;
        }
        long started = SystemClock.elapsedRealtime();
        if (!app.isArmed() || app.brand.controls == null || liPending != null) {
            result.accept("blocked", externalCarBrand() + "车控授权已失效或有操作等待确认");
            return;
        }
        DispatchResult sent = executeDispatchControl(authorized);
        recordAuthorizedDispatch(authorized, sent);
        boolean waitPrompt = authorized != null && authorized.action() != null
                && app.brand.requiresSecondTap(authorized.action(),
                        authorized.target() == null ? null : authorized.target().direction());
        if (!"dispatched".equals(sent.state()) || !waitPrompt) {
            result.accept(sent.state(), sent.note());
            return;
        }
        scheduleSecondTapPending(authorized, token, started, entryReady, result);
    }

    private void prepareCurrent(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        if (!acceptsWearTarget(session, request)) return;
        if (request.brand().isEmpty() && app.brand.recognizedIconsOnly()) {
            app.reply(session, request, "blocked", "请更新穿戴端后使用" + app.brand.name + "车控");
            return;
        }
        if (!request.brand().isEmpty() && !app.brand.id.equals(request.brand())) {
            app.reply(session, request, "blocked", "车辆品牌已切换，请核对车况后重新选择");
            return;
        }
        BrandAdapter.Control control = control(request.action());
        if (replyIfControlPending(session, request, control)) return;
        String blocked = wearBlockedReason(control);
        if (!blocked.isEmpty()) {
            if (request.action() == CarAction.LOCK) {
                app.appendEvent("车锁准备被拦截", blocked + " · 车辆状态「" + app.widgets.read().motion() + "」", true);
            }
            app.reply(session, request, "blocked", blocked);
            return;
        }
        BrandAdapter.Target target = control.target();
        if (confirmations.switchStateCheckEnabled()
                && app.brand != BrandConfig.LYNKCO
                && (missingRequiredDirection(request)
                || request.direction() == null && target.direction() == ControlDirection.CLOSE)) {
            app.reply(session, request, "blocked", "请更新手环端后使用「" + target.title() + "」");
            return;
        }
        if (confirmations.switchStateCheckEnabled()
                && (app.brand.ownerButtons != null || request.direction() != null)
                && request.direction() != target.direction()) {
            app.reply(session, request, "blocked", "按钮状态已变化，请重新选择");
            return;
        }
        String fgBlocked = ForegroundLaunchPolicy.prepareBlockedHint(
                app.brand, request.action(), target.direction(), true,
                confirmations.foregroundLaunchEnabled(), externalCarApp(), true,
                jump.prereqSnapshot(), app.learnedForegroundSnapshot());
        if (!fgBlocked.isEmpty()) {
            app.reply(session, request, "blocked", fgBlocked);
            return;
        }
        maybePrewarmShizukuOnPrepare(request.action(), target.direction());
        String token = confirmations.prepare(session, request.action(), target);
        LynkConfirmation known = lynkConfirmation(target);
        String title = known == null ? target.title() : "领克 · " + known.label;
        boolean confirmationRequired = confirmations.confirmationSettings(request.action(), target).wearable();
        app.send(session, request.id(), () -> BandMessage.reply(request.id(), "confirm", title)
                .put("token", token).put("action", request.action().id)
                .put("confirmationRequired", confirmationRequired));
    }

    void execute(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        if (!acceptsWearTarget(session, request)) return;
        if (preparingJump != null && preparingJump.wearRequest != null
                && session.equals(preparingJump.authorized.session())
                && java.util.Objects.equals(request.id(), preparingJump.wearRequest.id())) {
            if (!request.equals(preparingJump.wearRequest)) app.reply(session, request, "blocked", "请求已变化");
            return;
        }
        if (liPending != null) {
            if (!liPending.token().equals(request.token()) || !session.equals(liPending.session()))
                app.reply(session, request, "blocked", "正在等待" + externalCarApp() + "确认");
            return;
        }
        ActionDispatchLedger.Receipt previous = ledger.findReceipt(receiptKey(session, request));
        if (previous != null) {
            if (previous.request().equals(request)) {
                Log.i(TAG, "event=receipt_replayed" + requestFields(request) + " result=" + previous.state());
                app.reply(session, request, previous.state(), previous.note());
            } else {
                dispatchReply(session, request, "blocked", "请求已失效，请重新选择");
            }
            return;
        }
        CarAction executing = request.action();
        BrandAdapter.Control control = control(executing);
        String confirmedKey = null;
        if (replyIfControlPending(session, request, control)) return;
        BrandAdapter.Target target;
        if (app.brand.ownerButtons == null) {
            target = isControlUsable(control) ? control.target() : null;
        } else {
            // wireState() refreshes controls while the execute reply is assembled. Verify against
            // the action and target key bound to the one-time token before consuming it.
            CarAction confirmedAction = confirmations.currentWearableAction(session);
            confirmedKey = confirmations.currentWearableTarget(session);
            if (confirmedAction == null || confirmedKey == null || confirmedAction != executing) {
                confirmations.cancel(session, request.token());
                dispatchReply(session, request, "blocked", "确认已失效或按钮已变化，请重新选择");
                return;
            }
            BrandAdapter.Control confirmed = control(executing);
            target = !isControlUsable(confirmed)
                    || !confirmedKey.equals(confirmed.target().key()) ? null : confirmed.target();
            if (target == null) {
                confirmations.cancel(session, request.token());
                dispatchReply(session, request, "blocked", "确认已失效或按钮已变化，请重新选择");
                return;
            }
        }
        String key = target == null ? "" : target.key();
        boolean confirmed = confirmations.consume(session, executing, request.token(), key);
        String blocked = target == null ? wearBlockedReason(control) : "";
        if (!blocked.isEmpty()) {
            dispatchReply(session, request, "blocked", blocked);
            return;
        }
        if (!confirmed) {
            dispatchReply(session, request, "blocked", "确认已失效或按钮已变化，请重新选择");
            return;
        }
        LynkConfirmation expected = inCardConfirmation(executing, target);
        var authorized = new AuthorizedTarget(LegacyEntry.WEAR, session, executing, target, expected, null);
        if (app.brand.controls != null) {
            dispatchLi(authorized, request.token(), () -> app.hasService() && app.link.isCurrent(session),
                    (state, note) -> receipt(session, request, resolveWearExecuteReplyState(request, state), note));
            return;
        }
        if (app.brand.ownerButtons != null) {
            // Existing wear clients do not repeat the selected brand or direction in execute.
            // The one-time confirmation token and current card revision authorize this request.
            if (confirmations.switchStateCheckEnabled()
                    && request.direction() != null && request.direction() != target.direction()) {
                dispatchReply(session, request, "blocked", "请核对品牌和车控方向后重新选择");
                return;
            }
            DispatchResult sent = dispatchOwnerControl(authorized);
            receipt(session, request, resolveWearExecuteReplyState(request, sent.state()), sent.note());
            return;
        }
        DispatchResult result = dispatchControl(authorized);
        String note = result.note();
        if ("dispatched".equals(result.state())) {
            String command = target.title();
            if (target.brand() == BrandConfig.Brand.LYNKCO) {
                String label = expected == null ? target.lynkShortLabel() : expected.label;
                if (!label.isEmpty()) command = label;
            }
            note = "已发送「" + command + "」";
        }
        receipt(session, request, resolveWearExecuteReplyState(request, result.state()), note);
    }

    GalaxyWidgets.PhoneLockCheck checkGalaxyPhoneLock() {
        if (!canUseGalaxyPhoneKey()) {
            return new GalaxyWidgets.PhoneLockCheck(null, "请解锁手机并打开口袋车控的无感钥匙页面");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new GalaxyWidgets.PhoneLockCheck(null, blocked);
        return app.widgets.checkGalaxyPhoneLock(System.currentTimeMillis());
    }

    String executeGalaxyPhoneLock(BrandAdapter.Target reviewed) {
        GalaxyWidgets.PhoneLockCheck check = checkGalaxyPhoneLock();
        String note;
        if (check.target() == null) {
            note = check.reason();
        } else if (!reviewed.equals(check.target())) {
            note = "官方卡片已变化，请重新核对按钮和车辆";
        } else {
            DispatchResult result = dispatchControl(new AuthorizedTarget(LegacyEntry.PHONE_KEY, null,
                    CarAction.LOCK, reviewed, null, null));
            note = result.state().equals("dispatched") ? "已点按官方小组件，请核对实车锁态" : result.note();
        }
        app.setResult("无感钥匙 · " + reviewed.title() + " · " + note);
        return note;
    }

    private long nextTileAt;

    private boolean tileAuthorized() {
        KeyguardManager guard = app.getSystemService(KeyguardManager.class);
        return app.quickTilesEnabled() && app.widgets != null && app.isArmed()
                && guard != null && !guard.isKeyguardLocked() && !guard.isDeviceLocked();
    }

    DispatchResult executeQuickTileControl(CarAction action, QuickSettingsTilePolicy.Request request) {
        if (action == null) return new DispatchResult("blocked", "不支持的控制功能");
        if (app.brand.externalControl()) return new DispatchResult("blocked", "请先确认" + externalCarBrand() + "车控操作");
        if (!app.quickTilesEnabled()) {
            return new DispatchResult("blocked", QuickTiles.QUICK_TILES_DISABLED_HINT);
        }
        if (!tileAuthorized()) return new DispatchResult("blocked", "请解锁手机并开启允许车控");
        if (SystemClock.elapsedRealtime() < nextTileAt || confirmations.pendingMiHome() != null) {
            return new DispatchResult("blocked", "已有车控请求，请稍后再试");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new DispatchResult("blocked", blocked);
        QuickTiles.ResolvedTile resolved = QuickTiles.resolveTile(app.brand, app.activeBrand().resolve(), action);
        BrandAdapter.Control control = resolved == null ? null : resolved.control();
        if (control == null) {
            return new DispatchResult("blocked", app.brand.defaultActionLabel(action) + " 未在官方小组件映射");
        }
        if (!isControlUsable(control)) {
            return new DispatchResult("blocked", ControlPolicy.decoratePhoneDirectionBlockReason(
                    control.blockedReason(),
                    GarageApp.isDirectionUnknownBlock(control),
                    confirmations.switchStateCheckEnabled()));
        }
        long now = SystemClock.elapsedRealtime();
        if (request == null || !request.consume(action, control, now, confirmations.switchStateCheckEnabled())) {
            return new DispatchResult("blocked", "操作已过期或卡片已变化，请重新点击");
        }
        CarAction dispatchAction = resolved.dispatchAction() == null ? action : resolved.dispatchAction();
        nextTileAt = now + 2000L;
        BrandAdapter.Target target = control.target();
        return dispatchControl(new AuthorizedTarget(LegacyEntry.QUICK_TILE, null, dispatchAction,
                target, inCardConfirmation(dispatchAction, target), null));
    }

    void confirmLiTile(BrandConfig brand, CarAction action, QuickSettingsTilePolicy.Request request,
                       GalaxyWidgets.RefreshResult result) {
        if (app.brand != brand || !brand.externalControl() || !tileAuthorized()
                || confirmations.pendingMiHome() != null) {
            result.accept("blocked", "车控授权已变化或有语音操作等待确认");
            return;
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) {
            result.accept("blocked", blocked);
            return;
        }
        QuickTiles.ResolvedTile resolved = QuickTiles.resolveTile(brand, app.activeBrand().resolve(), action);
        var current = resolved == null ? null : resolved.control();
        long now = SystemClock.elapsedRealtime();
        if (now < nextTileAt || request == null || !request.consume(action, current, now, confirmations.switchStateCheckEnabled())) {
            result.accept("blocked", "操作已过期或卡片已变化，请重新点击");
            return;
        }
        CarAction dispatchAction = resolved.dispatchAction() == null ? action : resolved.dispatchAction();
        nextTileAt = now + 2000L;
        if (brand.ownerButtons != null) {
            DispatchResult sent = dispatchOwnerControl(new AuthorizedTarget(
                    LegacyEntry.QUICK_TILE, null, dispatchAction, current.target(), null, null));
            result.accept(sent.state(), sent.note());
            return;
        }
        confirmLi(brand, dispatchAction, current, LegacyEntry.QUICK_TILE, this::tileAuthorized, result);
    }

    DispatchResult executeGalaxyQuickNoticeControl(GalaxyProximity.Binding selected, ControlDirection direction) {
        return executeGalaxyQuickNoticeControl(selected, direction, false);
    }

    DispatchResult executeGalaxyQuickNoticeControl(GalaxyProximity.Binding selected, ControlDirection direction,
                                                   boolean requireKnownDirection) {
        if (direction != ControlDirection.UNLOCK && direction != ControlDirection.LOCK) {
            return new DispatchResult("blocked", "不支持的车控方向");
        }
        if (app.brand != BrandConfig.GALAXY || app.widgets == null || !app.isArmed()) {
            return new DispatchResult("blocked", "请先核对银河官方卡片并开启允许车控");
        }
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity == null || !proximity.running() || !proximity.nearQuickNoticeEnabled()
                || !proximity.matchesAuthorizedCard(selected)) {
            return new DispatchResult("blocked", "近距离快捷通知或车辆绑定已变化");
        }
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked() || !proximity.matchesCardSignature(selected)) {
            return new DispatchResult("blocked", "请解锁手机并核对车辆绑定");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new DispatchResult("blocked", blocked);
        if (confirmations.pendingMiHome() != null) {
            return new DispatchResult("blocked", "已有语音车控在等待确认");
        }
        long now = System.currentTimeMillis();
        if (app.voiceListenerConnected() && proximity.hasUniqueConnectedVehicle(selected)
                && app.galaxyKeyNotifications.identifies(selected.address(), now)) {
            OfficialKeyNotifications.Button direct = app.galaxyKeyNotifications.button(direction);
            if (direct != null) {
                return dispatchGalaxyKeyNotification(selected, direction, direct, false, LegacyEntry.QUICK_ISLAND);
            }
        }
        boolean stateCheck = requireKnownDirection || confirmations.switchStateCheckEnabled();
        GalaxyWidgets.PhoneLockCheck evidence = app.widgets.checkGalaxyPhoneLock(
                now,
                !stateCheck && direction == ControlDirection.UNLOCK ? ControlDirection.UNLOCK : null,
                !stateCheck && direction == ControlDirection.UNLOCK);
        BrandAdapter.Target target = evidence.target();
        if (target == null && !stateCheck) {
            BrandAdapter.Control fallback = control(CarAction.LOCK);
            if (fallback != null && fallback.ready()) target = fallback.target();
        }
        if (target == null) {
            return new DispatchResult("blocked", evidence.reason());
        }
        if (stateCheck && target.direction() != direction) {
            String staleSkipReason = galaxyStaleLockedSkipReason(
                    selected, direction, target, evidence.observedAtWallMs(), now);
            if (!staleSkipReason.isEmpty()) {
                if (!app.widgets.showingPrimaryRefresh()) {
                    refresh((state, note) -> {});
                }
                return new DispatchResult("blocked", staleSkipReason);
            }
            return new DispatchResult("satisfied", direction == ControlDirection.LOCK ? "卡片当前已锁" : "卡片当前已解锁");
        }
        return dispatchControl(new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null,
                CarAction.LOCK, target, LynkConfirmation.forLockDirection(direction), null));
    }

    DispatchResult executeLynkQuickNoticeControl(LynkKeyAutomation.Run run, ControlDirection direction) {
        return executeLynkQuickNoticeControl(run, direction, false);
    }

    DispatchResult executeLynkQuickNoticeControl(LynkKeyAutomation.Run run, ControlDirection direction,
                                                 boolean requireKnownDirection) {
        if (direction != ControlDirection.UNLOCK && direction != ControlDirection.LOCK) {
            return new DispatchResult("blocked", "不支持的车控方向");
        }
        if (app.brand != BrandConfig.LYNKCO || !(app.widgets instanceof LynkWidgets widgets) || !app.isArmed()) {
            return new DispatchResult("blocked", "请先核对顶部领克小组件并开启允许车控");
        }
        if (!app.lynkKey.current(run) || !app.lynkKey.nearQuickNoticeEnabled()) {
            return new DispatchResult("blocked", "近距离快捷通知或车辆绑定已变化");
        }
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked()
                || !app.lynkKey.matchesWidget()) {
            return new DispatchResult("blocked", "请解锁手机并核对车辆绑定");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new DispatchResult("blocked", blocked);
        if (confirmations.pendingMiHome() != null) {
            return new DispatchResult("blocked", "已有语音车控在等待确认");
        }
        boolean stateCheck = requireKnownDirection || confirmations.switchStateCheckEnabled();
        var check = widgets.checkAutomaticLock(
                System.currentTimeMillis(),
                !stateCheck && direction == ControlDirection.UNLOCK ? ControlDirection.UNLOCK : null,
                !stateCheck && direction == ControlDirection.UNLOCK);
        if (!stateCheck && check.needsRefresh()) {
            for (var entry : widgets.resolve().entrySet()) {
                var candidate = entry.getValue().target();
                if (entry.getValue().ready() && candidate != null && candidate.isLynkLock()) {
                    return dispatchControl(new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null, entry.getKey(),
                            candidate, LynkConfirmation.forLockDirection(direction), null,
                            direction, this::canUseQuickIsland, false, false));
                }
            }
        }
        if (check.needsRefresh()) {
            if (!widgets.showingPrimaryRefresh()) {
                refresh((state, note) -> app.lynkKey.recheckMonitoring());
            }
            return new DispatchResult("blocked", "正在刷新领克车况，请稍后重试");
        }
        if (stateCheck && check.locked() != null && check.locked() == (direction == ControlDirection.LOCK)) {
            return new DispatchResult("satisfied", check.locked() ? "卡片当前已锁" : "卡片当前已解锁");
        }
        if (check.action() == null || check.target() == null || (stateCheck && check.direction() != direction)) {
            return new DispatchResult("blocked", check.reason().isEmpty() ? "领克小组件车锁方向未核对" : check.reason());
        }
        return dispatchControl(new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null, check.action(),
                check.target(), LynkConfirmation.forLockDirection(direction), null,
                direction, this::canUseQuickIsland, false, false));
    }

    DispatchResult executeGenericQuickNoticeControl(GenericKeyAutomation.Run run, ControlDirection direction) {
        return executeGenericQuickNoticeControl(run, direction, false);
    }

    DispatchResult executeGenericQuickNoticeControl(GenericKeyAutomation.Run run, ControlDirection direction,
                                                    boolean requireKnownDirection) {
        if (direction != ControlDirection.UNLOCK && direction != ControlDirection.LOCK) {
            return new DispatchResult("blocked", "不支持的车控方向");
        }
        if (!app.genericKey.supportedForCurrentBrand() || app.widgets == null || !app.isArmed()) {
            return new DispatchResult("blocked", "请先核对" + app.brand.name + "官方卡片并开启允许车控");
        }
        if (app.genericKey.blockedByForegroundLaunch()) {
            return new DispatchResult("blocked", app.genericKey.foregroundBlockGuidance());
        }
        if (!app.genericKey.current(run) || !app.genericKey.nearQuickNoticeEnabled()) {
            return new DispatchResult("blocked", "近距离快捷通知或钥匙绑定已变化");
        }
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked()
                || !app.genericKey.matchesWidget()) {
            return new DispatchResult("blocked", "请解锁手机并核对车辆绑定");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new DispatchResult("blocked", blocked);
        if (liPending != null) {
            return new DispatchResult("blocked", "正在等待" + externalCarApp() + "确认");
        }
        if (confirmations.pendingMiHome() != null) {
            return new DispatchResult("blocked", "已有语音车控在等待确认");
        }
        boolean stateCheck = requireKnownDirection || confirmations.switchStateCheckEnabled();
        var check = app.widgets.checkGenericAutomaticLock(
                System.currentTimeMillis(),
                direction,
                !stateCheck && direction == ControlDirection.UNLOCK ? ControlDirection.UNLOCK : null,
                !stateCheck && direction == ControlDirection.UNLOCK);
        if (!stateCheck && check.needsRefresh() && !check.separateButtons()) {
            BrandAdapter.Control fallback = control(CarAction.LOCK);
            if (fallback != null && fallback.ready() && fallback.target() != null) {
                AuthorizedTarget authorized = new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null,
                        CarAction.LOCK, fallback.target(), null, null, direction, this::canUseQuickIsland, false, false);
                return app.brand.ownerButtons != null
                        ? dispatchOwnerControl(authorized)
                        : dispatchGenericQuickOrProximityControl(authorized, "无感钥匙");
            }
        }
        if (check.needsRefresh()) {
            if (!app.widgets.showingPrimaryRefresh()) {
                refresh((state, note) -> app.genericKey.recheckMonitoring());
            }
            return new DispatchResult("blocked", "正在刷新" + app.brand.name + "车况，请稍后重试");
        }
        if (check.separateButtons()) {
            if (check.action() == null || check.target() == null) {
                return new DispatchResult("blocked", check.reason().isEmpty() ? "官方卡片车锁按钮不可用" : check.reason());
            }
            AuthorizedTarget authorized = new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null,
                    check.action(), check.target(), null, null, direction, this::canUseQuickIsland, false, false);
            return app.brand.ownerButtons != null
                    ? dispatchOwnerControl(authorized)
                    : dispatchGenericQuickOrProximityControl(authorized, "无感钥匙");
        }
        if (stateCheck && check.locked() != null && check.locked() == (direction == ControlDirection.LOCK)) {
            return new DispatchResult("satisfied", check.locked() ? "卡片当前已锁" : "卡片当前已解锁");
        }
        if (check.action() == null || check.target() == null || (stateCheck && check.direction() != direction)) {
            return new DispatchResult("blocked", check.reason().isEmpty() ? "官方卡片车锁方向未证实，请核对" : check.reason());
        }
        AuthorizedTarget authorized = new AuthorizedTarget(LegacyEntry.QUICK_ISLAND, null,
                check.action(), check.target(), null, null, direction, this::canUseQuickIsland, false, false);
        return app.brand.ownerButtons != null
                ? dispatchOwnerControl(authorized)
                : dispatchGenericQuickOrProximityControl(authorized, "无感钥匙");
    }

    private long nextLynkKeyActionAt;
    private Dispatch lastLynkAutoDispatch;

    DispatchResult executeLynkAutoLock(LynkKeyAutomation.Run run, ControlDirection direction,
                                       boolean requireConfirmedLock, long minimumLockObservedAt, BooleanSupplier stillEligible,
                                       BooleanSupplier canConfirm) {
        return executeLynkAutoLock(run, direction, requireConfirmedLock, minimumLockObservedAt,
                stillEligible, canConfirm, false);
    }

    DispatchResult executeLynkAutoLock(LynkKeyAutomation.Run run, ControlDirection direction,
                                       boolean requireConfirmedLock, long minimumLockObservedAt, BooleanSupplier stillEligible,
                                       BooleanSupplier canConfirm, boolean allowStaleForLock) {
        return executeLynkAutoLock(run, direction, requireConfirmedLock, minimumLockObservedAt,
                stillEligible, canConfirm, allowStaleForLock, false);
    }

    DispatchResult executeLynkAutoLock(LynkKeyAutomation.Run run, ControlDirection direction,
                                       boolean requireConfirmedLock, long minimumLockObservedAt, BooleanSupplier stillEligible,
                                       BooleanSupplier canConfirm, boolean allowStaleForLock, boolean allowDisconnectGrace) {
        return executeLynkAutoLock(run, direction, requireConfirmedLock, minimumLockObservedAt,
                stillEligible, canConfirm, allowStaleForLock, allowDisconnectGrace, false);
    }

    static String nonEmptyAutoLockReason(String reason, String fallback) {
        return (reason != null && !reason.isEmpty()) ? reason : fallback;
    }

    static String validateSeparateAutoLockTarget(CarAction checkAction,
                                                 BrandAdapter.Target checkTarget,
                                                 ControlDirection requestedDirection,
                                                 String checkReason,
                                                 String missingTargetFallback) {
        if (requestedDirection != ControlDirection.LOCK && requestedDirection != ControlDirection.UNLOCK) {
            return "不支持的车控方向";
        }
        if (checkAction == null || checkTarget == null) {
            return nonEmptyAutoLockReason(checkReason, missingTargetFallback);
        }
        return "";
    }

    static String validateStatefulAutoLockTarget(CarAction checkAction,
                                                 BrandAdapter.Target checkTarget,
                                                 ControlDirection checkDirection,
                                                 ControlDirection requestedDirection,
                                                 boolean inferredOverride,
                                                 String checkReason,
                                                 String missingTargetFallback,
                                                 String directionMismatchFallback) {
        if (requestedDirection != ControlDirection.LOCK && requestedDirection != ControlDirection.UNLOCK) {
            return "不支持的车控方向";
        }
        if (checkAction == null || checkTarget == null) {
            return nonEmptyAutoLockReason(checkReason, missingTargetFallback);
        }
        boolean directionMatches = checkDirection == requestedDirection
                || (inferredOverride && requestedDirection == ControlDirection.UNLOCK && checkDirection != null);
        if (!directionMatches) {
            return nonEmptyAutoLockReason(checkReason, directionMismatchFallback);
        }
        return "";
    }

    static boolean matchesDispatchedProximityWidgetTarget(CarAction authorizedAction,
                                                          BrandAdapter.Target authorizedTarget,
                                                          ControlDirection authorizedDirection,
                                                          boolean allowStaleLock,
                                                          boolean separateButtons,
                                                          CarAction liveAction,
                                                          BrandAdapter.Target liveTarget,
                                                          ControlDirection liveDirection) {
        if (authorizedAction == null || authorizedTarget == null || authorizedDirection == null
                || liveAction == null || liveTarget == null) {
            return false;
        }
        if (liveAction != authorizedAction || !Objects.equals(authorizedTarget, liveTarget)) {
            return false;
        }
        if (separateButtons) {
            return true;
        }
        return liveDirection == authorizedDirection
                || (allowStaleLock && authorizedDirection == ControlDirection.UNLOCK && liveDirection != null);
    }

    static boolean hasValidAuthorizedTargetParts(Object entry, CarAction action, BrandAdapter.Target target) {
        return entry != null && action != null && target != null;
    }

    DispatchResult executeLynkAutoLock(LynkKeyAutomation.Run run, ControlDirection direction,
                                       boolean requireConfirmedLock, long minimumLockObservedAt, BooleanSupplier stillEligible,
                                       BooleanSupplier canConfirm, boolean allowStaleForLock, boolean allowDisconnectGrace,
                                       boolean allowInferredStaleUnlock) {
        if (run == null
                || (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK)
                || stillEligible == null
                || !app.lynkKey.current(run) || !run.enabled(direction) || !stillEligible.getAsBoolean()) {
            return new DispatchResult("blocked", "自动动作或本车距离证据已失效");
        }
        if (SystemClock.elapsedRealtime() < nextLynkKeyActionAt || controlPause() != ControlPause.NONE
                || confirmations.pendingMiHome() != null) {
            return new DispatchResult("waiting", "等待当前车控操作完成");
        }
        if (!app.lynkKey.matchesWidget() || !(app.widgets instanceof LynkWidgets widgets)) {
            return new DispatchResult("blocked", "顶部小组件或授权已变化，请重新核对本车");
        }
        ControlDirection staleDirection = allowStaleForLock && direction == ControlDirection.UNLOCK
                ? direction : null;
        boolean inferredOverride = staleDirection != null && allowInferredStaleUnlock;
        var check = widgets.checkAutomaticLock(System.currentTimeMillis(), staleDirection, inferredOverride);
        if (check == null) {
            return new DispatchResult("blocked", "领克小组件车锁按钮不可用");
        }
        if (check.needsRefresh()) return new DispatchResult("readback", check.reason());
        if (check.action() == null || check.target() == null) {
            return new DispatchResult("blocked",
                    nonEmptyAutoLockReason(check.reason(), "领克小组件车锁按钮不可用"));
        }
        if (staleDirection == null && minimumLockObservedAt > 0L && check.observedAt() < minimumLockObservedAt) {
            return new DispatchResult("readback", "等待连上本车后的官方锁态");
        }
        Dispatch last = lastLynkAutoDispatch;
        long staleCooldownMs = confirmations.switchStateCheckEnabled() ? 45_000L : 15_000L;
        if (last != null && check.target().cardId() == last.cardId()
                && !check.newerThan(last.widgetRevision(), last.dispatchedWall())) {
            if (staleDirection == null || System.currentTimeMillis() - last.dispatchedWall() < staleCooldownMs) {
                return new DispatchResult("readback", "等待上次自动车锁操作之后的新车况");
            }
        }
        if (check.locked() != null && check.locked() == (direction == ControlDirection.LOCK) && !inferredOverride) {
            return new DispatchResult("satisfied", check.locked() ? "顶部卡片已显示闭锁" : "顶部卡片已显示解锁");
        }
        if (requireConfirmedLock && !Boolean.TRUE.equals(check.locked()) && !inferredOverride) {
            return new DispatchResult("blocked", "领克小组件尚未确认车辆已锁");
        }
        String statefulTargetBlock = validateStatefulAutoLockTarget(
                check.action(), check.target(), check.direction(), direction, inferredOverride,
                check.reason(), "领克小组件车锁按钮不可用", "车锁方向或本车距离证据已变化");
        if (!statefulTargetBlock.isEmpty() || !stillEligible.getAsBoolean()) {
            return new DispatchResult("blocked", !statefulTargetBlock.isEmpty()
                    ? statefulTargetBlock
                    : nonEmptyAutoLockReason(check.reason(), "车锁方向或本车距离证据已变化"));
        }
        var result = dispatchControl(new AuthorizedTarget(LegacyEntry.LYNK_PROXIMITY, null, check.action(),
                check.target(), LynkConfirmation.forLockDirection(direction), null, direction, canConfirm,
                staleDirection != null, allowDisconnectGrace && direction == ControlDirection.LOCK));
        if ("dispatched".equals(result.state())) nextLynkKeyActionAt = SystemClock.elapsedRealtime() + 2_000L;
        return result;
    }

    private long nextGenericKeyActionAt;
    private Dispatch lastGenericAutoDispatch;
    private ControlDirection lastGenericSeparateDirection;
    private long lastGenericSeparateManualSeq;

    DispatchResult executeGenericAutoLock(GenericKeyAutomation.Run run,
                                          ControlDirection direction,
                                          boolean requireConfirmedLock,
                                          long minimumLockObservedAt,
                                          BooleanSupplier stillEligible,
                                          BooleanSupplier canConfirm,
                                          boolean allowStaleForLock,
                                          boolean allowDisconnectGrace,
                                          boolean allowInferredStaleUnlock) {
        if (run == null
                || (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK)
                || stillEligible == null
                || canConfirm == null
                || !app.genericKey.current(run) || !run.enabled(direction) || !stillEligible.getAsBoolean()) {
            return new DispatchResult("blocked", "自动动作或蓝牙距离证据已失效");
        }
        if (app.genericKey.blockedByForegroundLaunch()) {
            return new DispatchResult("blocked", app.genericKey.foregroundBlockGuidance());
        }
        if (SystemClock.elapsedRealtime() < nextGenericKeyActionAt
                || liPending != null
                || controlPause() != ControlPause.NONE
                || confirmations.pendingMiHome() != null) {
            return new DispatchResult("waiting", "等待当前车控操作完成");
        }
        if (!app.genericKey.matchesWidget() || app.widgets == null) {
            return new DispatchResult("blocked", "顶部小组件或授权已变化，请重新保存钥匙绑定");
        }
        ControlDirection staleDirection = allowStaleForLock && direction == ControlDirection.UNLOCK
                ? direction : null;
        boolean inferredOverride = staleDirection != null && allowInferredStaleUnlock;
        long nowWall = System.currentTimeMillis();
        var check = app.widgets.checkGenericAutomaticLock(nowWall, direction, staleDirection, inferredOverride);
        if (check == null) {
            return new DispatchResult("blocked", "车锁按钮不可用");
        }
        if (check.needsRefresh()) return new DispatchResult("readback", check.reason());

        if (check.separateButtons()) {
            String separateTargetBlock = validateSeparateAutoLockTarget(
                    check.action(), check.target(), direction, check.reason(), "车锁按钮不可用");
            if (!separateTargetBlock.isEmpty()) {
                return new DispatchResult("blocked", separateTargetBlock);
            }
            Dispatch last = lastGenericAutoDispatch;
            boolean sameManualEpoch = ledger.matchesManualSequence(lastGenericSeparateManualSeq);
            if (last != null && sameManualEpoch && check.target().cardId() == last.cardId()
                    && lastGenericSeparateDirection == direction
                    && nowWall - last.dispatchedWall() < 15_000L) {
                return new DispatchResult("satisfied", direction == ControlDirection.LOCK ? "刚刚已发送上锁" : "刚刚已发送解锁");
            }
            if (last != null && sameManualEpoch && check.target().cardId() == last.cardId()
                    && lastGenericSeparateDirection == ControlDirection.LOCK
                    && direction == ControlDirection.UNLOCK
                    && nowWall >= last.dispatchedWall()
                    && nowWall - last.dispatchedWall() < SeparateButtonLockGuard.POST_LOCK_REVERSE_UNLOCK_HOLD_MS) {
                return new DispatchResult("waiting", "刚完成离开上锁，等待离车信号稳定");
            }
            if (!stillEligible.getAsBoolean() || !canConfirm.getAsBoolean()) {
                return new DispatchResult("blocked", "蓝牙距离证据已变化或过期");
            }
            var result = dispatchGenericProximityControl(new AuthorizedTarget(
                    LegacyEntry.GENERIC_PROXIMITY, null, check.action(), check.target(), null, null,
                    direction, canConfirm, false, allowDisconnectGrace && direction == ControlDirection.LOCK));
            if ("dispatched".equals(result.state())) {
                nextGenericKeyActionAt = SystemClock.elapsedRealtime() + 2_500L;
                lastGenericSeparateDirection = direction;
                lastGenericSeparateManualSeq = ledger.nonProximityDispatchSeq();
            }
            return result;
        }

        if (check.action() == null || check.target() == null) {
            return new DispatchResult("blocked", nonEmptyAutoLockReason(check.reason(), "车锁按钮不可用"));
        }
        if (staleDirection == null && minimumLockObservedAt > 0L && check.observedAt() < minimumLockObservedAt) {
            return new DispatchResult("readback", "等待接近后的最新官方锁态");
        }
        Dispatch last = lastGenericAutoDispatch;
        long staleCooldownMs = confirmations.switchStateCheckEnabled() ? 45_000L : 15_000L;
        if (last != null && check.target().cardId() == last.cardId()
                && !check.newerThan(last.widgetRevision(), last.dispatchedWall())) {
            if (staleDirection == null || nowWall - last.dispatchedWall() < staleCooldownMs) {
                return new DispatchResult("readback", "等待上次自动车锁操作之后的新车况");
            }
        }
        if (check.locked() != null && check.locked() == (direction == ControlDirection.LOCK) && !inferredOverride) {
            return new DispatchResult("satisfied", check.locked() ? "顶部卡片已显示闭锁" : "顶部卡片已显示解锁");
        }
        if (requireConfirmedLock && !Boolean.TRUE.equals(check.locked()) && !inferredOverride) {
            return new DispatchResult("blocked", app.brand.name + "小组件尚未确认车辆已锁");
        }
        String statefulTargetBlock = validateStatefulAutoLockTarget(
                check.action(), check.target(), check.direction(), direction, inferredOverride,
                check.reason(), "车锁按钮不可用", "车锁方向或距离证据已变化");
        if (!statefulTargetBlock.isEmpty() || !stillEligible.getAsBoolean() || !canConfirm.getAsBoolean()) {
            return new DispatchResult("blocked", !statefulTargetBlock.isEmpty()
                    ? statefulTargetBlock
                    : nonEmptyAutoLockReason(check.reason(), "车锁方向或距离证据已变化"));
        }
        var result = dispatchGenericProximityControl(new AuthorizedTarget(
                LegacyEntry.GENERIC_PROXIMITY, null, check.action(), check.target(), null, null,
                direction, canConfirm, staleDirection != null, allowDisconnectGrace && direction == ControlDirection.LOCK));
        if ("dispatched".equals(result.state())) {
            nextGenericKeyActionAt = SystemClock.elapsedRealtime() + 2_000L;
        }
        return result;
    }

    private DispatchResult dispatchGenericProximityControl(AuthorizedTarget authorized) {
        return dispatchGenericQuickOrProximityControl(authorized, app.brand.name + "自动车锁");
    }

    private DispatchResult dispatchGenericQuickOrProximityControl(AuthorizedTarget authorized, String resultPrefix) {
        long started = SystemClock.elapsedRealtime();
        DispatchResult sent = executeDispatchControl(authorized);
        recordAuthorizedDispatch(authorized, sent);
        if ("dispatched".equals(sent.state())
                && pendingProximityJump == null
                && pendingDormantControlWake == null
                && authorized != null && authorized.action() != null
                && app.brand.requiresSecondTap(authorized.action(),
                        authorized.target() == null ? null : authorized.target().direction())) {
            BooleanSupplier confirmReady = authorized.confirmationSource() != null
                    ? authorized.confirmationSource() : app::isArmed;
            scheduleSecondTapPending(authorized, "", started, confirmReady,
                    (state, note) -> app.setResult(resultPrefix + " · " + note));
        }
        return sent;
    }

    private boolean canUseQuickIsland() {
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked()
                || app.widgets == null || !app.isArmed()) {
            return false;
        }
        if (app.brand == BrandConfig.GALAXY) {
            GalaxyProximity proximity = app.loadedCarKey();
            return proximity != null && proximity.running()
                    && proximity.nearQuickNoticeEnabled()
                    && proximity.matchesAuthorizedCard(proximity.binding())
                    && proximity.matchesCardSignature(proximity.binding());
        }
        if (app.brand == BrandConfig.LYNKCO) {
            var run = app.lynkKey.run();
            return app.lynkKey.current(run)
                    && app.lynkKey.nearQuickNoticeEnabled()
                    && app.lynkKey.matchesWidget();
        }
        var run = app.genericKey.run();
        return app.genericKey.current(run)
                && app.genericKey.nearQuickNoticeEnabled()
                && !app.genericKey.blockedByForegroundLaunch()
                && app.genericKey.matchesWidget();
    }

    private boolean canUseGalaxyPhoneKey() {
        if (app.brand != BrandConfig.GALAXY) return false;
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        return app.widgets != null && app.phoneVisible() && keyguard != null && !keyguard.isKeyguardLocked();
    }

    boolean canDirectUnlockViaNotification(GalaxyProximity.Binding selected) {
        GalaxyProximity proximity = app.loadedCarKey();
        return app.voiceListenerConnected()
                && proximity != null
                && proximity.running()
                && proximity.enabled(ControlDirection.UNLOCK)
                && proximity.hasUniqueConnectedVehicle(selected)
                && proximity.cardSignatureState(selected) != GalaxyProximity.SignatureState.CHANGED
                && app.galaxyKeyNotifications.hasDedicatedAction(ControlDirection.UNLOCK);
    }

    ProximityLockCheck checkGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                               boolean preferNotification) {
        return checkGalaxyProximityLock(selected, direction, preferNotification, false, false);
    }

    ProximityLockCheck checkGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                               boolean preferNotification, boolean allowStaleForLock) {
        return checkGalaxyProximityLock(selected, direction, preferNotification, allowStaleForLock, false);
    }

    ProximityLockCheck checkGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                               boolean preferNotification, boolean allowStaleForLock,
                                               boolean allowInferredStaleUnlock) {
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity == null || !proximity.running() || !proximity.enabled(direction)
                || !proximity.matchesAuthorizedCard(selected)) {
            return new ProximityLockCheck("自动车锁授权或当前卡片已变化");
        }
        String blocked = liveControlNotice(controlPause(), false);
        if (!blocked.isEmpty()) return new ProximityLockCheck(blocked);
        if (confirmations.pendingMiHome() != null) {
            return new ProximityLockCheck("已有语音车控在等待确认");
        }
        long now = System.currentTimeMillis();
        // Priority 1 (MOD-01): UNLOCK prefers live official notification's dedicated UNLOCK action (0ms BLE link).
        if (direction == ControlDirection.UNLOCK && app.voiceListenerConnected()) {
            OfficialKeyNotifications.Button directUnlock = app.galaxyKeyNotifications.button(ControlDirection.UNLOCK);
            if (directUnlock != null && proximity.hasUniqueConnectedVehicle(selected)
                    && proximity.cardSignatureState(selected) != GalaxyProximity.SignatureState.CHANGED) {
                return new ProximityLockCheck(null, directUnlock, "", false);
            }
        }
        OfficialKeyNotifications.Button notice = preferNotification
                ? automaticKeyButton(direction, now, allowStaleForLock) : null;
        if (notice != null && proximity.hasUniqueConnectedVehicle(selected) && proximity.matchesCardSignature(selected)) {
            return new ProximityLockCheck(null, notice, "", false);
        }
        GalaxyWidgets.PhoneLockCheck evidence = app.widgets.checkGalaxyPhoneLock(
                now, allowStaleForLock ? direction : null,
                allowStaleForLock && direction == ControlDirection.UNLOCK && allowInferredStaleUnlock);
        if (evidence.target() != null && proximity.cardSignatureState(selected) == GalaxyProximity.SignatureState.CHANGED) {
            return new ProximityLockCheck("车辆图或官方 App 版本已变化，请重新核对绑定");
        }
        if (evidence.target() != null && !evidence.needsRefresh()) {
            String staleSkipReason = galaxyStaleLockedSkipReason(
                    selected, direction, evidence.target(), evidence.observedAtWallMs(), now);
            if (!staleSkipReason.isEmpty()) {
                return new ProximityLockCheck(null, null, staleSkipReason, true);
            }
        }
        return new ProximityLockCheck(evidence.target(), null, evidence.reason(), evidence.needsRefresh());
    }

    private String galaxyStaleLockedSkipReason(GalaxyProximity.Binding selected,
                                               ControlDirection direction,
                                               BrandAdapter.Target target,
                                               long observedAtWallMs,
                                               long nowWallMs) {
        if (target == null || direction != ControlDirection.LOCK || target.direction() == ControlDirection.LOCK) {
            return "";
        }
        Boolean noticeLock = (selected != null
                && app.voiceListenerConnected()
                && app.galaxyKeyNotifications.identifies(selected.address(), nowWallMs))
                ? app.galaxyKeyNotifications.explicitLockState() : null;
        long noticePostedAt = noticeLock != null ? app.galaxyKeyNotifications.postedAt() : 0L;
        return GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                direction,
                target.direction(),
                observedAtWallMs,
                ledger.effectiveLockStampForCard(target.cardId()),
                noticeLock,
                noticePostedAt,
                nowWallMs);
    }

    private OfficialKeyNotifications.Button automaticKeyButton(ControlDirection direction, long now, boolean staleUnlock) {
        var notices = app.galaxyKeyNotifications;
        long postedAt = notices.postedAt();
        boolean fresh = !GalaxyKeyLockDeliveryPolicy.isStaleNotification(postedAt, now);
        boolean boundedFallback = staleUnlock && Boolean.TRUE.equals(notices.explicitLockState())
                && KeyLockRefreshCoordinator.canFallbackToStaleState(direction, true, now, postedAt);
        return fresh || boundedFallback ? notices.button(direction) : null;
    }

    DispatchResult executeGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                              boolean preferNotification, BooleanSupplier stillConnected, BooleanSupplier stillInRange) {
        return executeGalaxyProximityLock(selected, direction, preferNotification, stillConnected, stillInRange, false, false);
    }

    DispatchResult executeGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                              boolean preferNotification, BooleanSupplier stillConnected, BooleanSupplier stillInRange,
                                              boolean allowStaleForLock) {
        return executeGalaxyProximityLock(selected, direction, preferNotification, stillConnected, stillInRange,
                allowStaleForLock, false);
    }

    DispatchResult executeGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                              boolean preferNotification, BooleanSupplier stillConnected, BooleanSupplier stillInRange,
                                              boolean allowStaleForLock, boolean allowInferredStaleUnlock) {
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity == null || !stillConnected.getAsBoolean()) {
            return new DispatchResult("blocked", "系统未能复核已绑定车机的蓝牙连接");
        }
        ProximityLockCheck check = checkGalaxyProximityLock(
                selected, direction, preferNotification, allowStaleForLock, allowInferredStaleUnlock);
        if (!check.ready()) return new DispatchResult("blocked", check.reason());
        BrandAdapter.Target target = check.widget();
        boolean inferredToggleOverride = direction == ControlDirection.UNLOCK && allowStaleForLock && allowInferredStaleUnlock;
        if (target != null && target.direction() != direction && !inferredToggleOverride) {
            return new DispatchResult("satisfied", direction == ControlDirection.LOCK ? "卡片当前已锁" : "卡片当前已解锁");
        }
        if (!stillInRange.getAsBoolean()) return new DispatchResult("blocked", "蓝牙距离证据已变化或过期");
        if (check.notice() != null) return dispatchGalaxyKeyNotification(selected, direction, check.notice(), allowStaleForLock);
        lastNotificationLockPostedAt = -1L;
        return dispatchControl(new AuthorizedTarget(LegacyEntry.PROXIMITY, null, CarAction.LOCK, target, null, null,
                direction, null, direction == ControlDirection.UNLOCK && allowStaleForLock, false));
    }

    private long lastNotificationLockPostedAt = -1L;

    long consumeLastNotificationLockPostedAt() {
        long postedAt = lastNotificationLockPostedAt;
        lastNotificationLockPostedAt = -1L;
        return postedAt;
    }

    DispatchResult retryGalaxyProximityLock(GalaxyProximity.Binding selected, boolean preferNotification,
                                              BooleanSupplier stillInRange) {
        return retryGalaxyProximityLock(selected, preferNotification, stillInRange, false);
    }

    DispatchResult retryGalaxyProximityLock(GalaxyProximity.Binding selected, boolean preferNotification,
                                              BooleanSupplier stillInRange, boolean allowStaleForLock) {
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity != null && proximity.cardSignatureState(selected) == GalaxyProximity.SignatureState.LOADING) {
            return new DispatchResult("waiting", "官方卡片加载中，等待恢复车况");
        }
        ProximityLockCheck check = checkGalaxyProximityLock(selected, ControlDirection.LOCK,
                preferNotification, allowStaleForLock);
        if (check.needsRefresh()) return new DispatchResult("waiting", check.reason());
        if (!check.ready()) return new DispatchResult("blocked", check.reason());
        BrandAdapter.Target target = check.widget();
        if (target != null && target.direction() != ControlDirection.LOCK) {
            return new DispatchResult("satisfied", "卡片当前已锁");
        }
        if (!stillInRange.getAsBoolean()) return new DispatchResult("blocked", "补锁期限或蓝牙距离证据已失效");
        if (check.notice() != null) {
            return dispatchGalaxyKeyNotification(selected, ControlDirection.LOCK, check.notice(), false);
        }
        return dispatchControl(new AuthorizedTarget(LegacyEntry.PROXIMITY, null, CarAction.LOCK, target, null, null));
    }

    private DispatchResult dispatchGalaxyKeyNotification(GalaxyProximity.Binding selected, ControlDirection direction,
                                                         OfficialKeyNotifications.Button button, boolean allowStaleForUnlock) {
        return dispatchGalaxyKeyNotification(selected, direction, button, allowStaleForUnlock, LegacyEntry.PROXIMITY);
    }

    private DispatchResult dispatchGalaxyKeyNotification(GalaxyProximity.Binding selected, ControlDirection direction,
                                                         OfficialKeyNotifications.Button button, boolean allowStaleForUnlock,
                                                         LegacyEntry entry) {
        long postedAt = app.galaxyKeyNotifications.postedAt();
        try {
            if (!button.send()) return new DispatchResult("unknown", "官方通知按钮未确认交付，请核对实车");
        } catch (PendingIntent.CanceledException canceled) {
            OfficialKeyNotifications.Button refreshed = automaticKeyButton(
                    direction, System.currentTimeMillis(), allowStaleForUnlock);
            if (refreshed != null && refreshed != button) {
                postedAt = app.galaxyKeyNotifications.postedAt();
                try {
                    if (!refreshed.send()) return new DispatchResult("unknown", "官方通知按钮未确认交付，请核对实车");
                } catch (PendingIntent.CanceledException | RuntimeException retryFailed) {
                    return new DispatchResult("blocked", "官方通知按钮已失效，请核对官方钥匙通知");
                }
            } else {
                return new DispatchResult("blocked", "官方通知按钮已失效，等待下一次有效接近或离开");
            }
        } catch (RuntimeException unavailable) {
            return new DispatchResult("unknown", "官方通知交付结果未知，请核对实车");
        }
        lastNotificationLockPostedAt = direction == ControlDirection.LOCK ? postedAt : -1L;
        LegacyEntry resolvedEntry = entry == null ? LegacyEntry.PROXIMITY : entry;
        VehicleStatus preReading = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
        long preRevision = app.widgets == null ? -1L : app.widgets.primaryRevision();
        Dispatch dispatch = new Dispatch(selected.cardId(), preRevision, System.currentTimeMillis(),
                CarAction.LOCK, "", "", null, null, direction, direction, resolvedEntry,
                false, false, preReading.motion(), app.activeVehicleId(), preReading.updatedAt());
        if (direction == ControlDirection.LOCK || direction == ControlDirection.UNLOCK) {
            ledger.recordEffectiveLockDispatch(
                    dispatch.cardId(),
                    dispatch.widgetRevision(),
                    dispatch.initialDetail(),
                    dispatch.dispatchedWall(),
                    direction);
            if (resolvedEntry != LegacyEntry.PROXIMITY) {
                ledger.recordManualLockDirection(direction);
            }
        }
        observeControl(dispatch, CarAction.LOCK.id, true, true);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        String action = direction == ControlDirection.UNLOCK ? "解锁" : "上锁";
        return new DispatchResult("dispatched", "已通过官方通知派发" + action + "，请核对实车锁态");
    }

    private DispatchResult dispatchOwnerControl(AuthorizedTarget authorized) {
        DispatchResult result = executeDispatchControl(authorized);
        if ("dispatched".equals(result.state())) {
            result = new DispatchResult(result.state(), "已转交" + app.brand.name + "，请核对车况");
        }
        recordAuthorizedDispatch(authorized, result);
        return result;
    }

    private DispatchResult dispatchControl(AuthorizedTarget authorized) {
        if (app.brand.externalControl()) {
            return new DispatchResult("blocked", "请在手机或穿戴端确认" + externalCarBrand() + "操作");
        }
        DispatchResult result = executeDispatchControl(authorized);
        recordAuthorizedDispatch(authorized, result);
        return result;
    }

    private void recordAuthorizedDispatch(AuthorizedTarget authorized, DispatchResult result) {
        if (result == null) return;
        if (authorized != null && authorized.entry() == LegacyEntry.PHONE_WIDGET) {
            this.phoneWidgetRecordedSeq++;
        }
        String entryName = (authorized == null || authorized.entry() == null)
                ? "UNKNOWN" : authorized.entry().name();
        String actionId = (authorized == null || authorized.action() == null)
                ? "unknown" : authorized.action().id;
        recordDispatch(entryName, actionId, result.state(), result.note());
    }

    private void recordDispatch(String entry, String action, String state, String note) {
        ledger.recordDispatch(System.currentTimeMillis(), entry, action, state, note);
    }

    long nonProximityDispatchSeq() {
        return ledger.nonProximityDispatchSeq();
    }

    ControlDirection lastNonProximityLockDirection() {
        return ledger.lastNonProximityLockDirection();
    }

    ActionDispatchLedger.EffectiveLockStamp effectiveLockStampForCard(int cardId) {
        return ledger.effectiveLockStampForCard(cardId);
    }

    void observeProximityInferredLocked(int cardId, long widgetRevision, String motion, long observedWallMs) {
        ledger.observeInferredLocked(cardId, widgetRevision, motion, observedWallMs);
    }

    List<DispatchHistoryEntry> recentDispatches() {
        return ledger.recentDispatches();
    }

    private boolean sourceReady(AuthorizedTarget authorized) {
        GalaxyProximity proximity = app.loadedCarKey();
        return switch (authorized.entry()) {
            case MI_HOME -> app.miHomeReady();
            case PHONE_WIDGET -> !app.brand.readOnly();
            case WEAR -> app.hasService() && app.link.isCurrent(authorized.session());
            case PHONE_KEY -> canUseGalaxyPhoneKey();
            case QUICK_ISLAND -> canUseQuickIsland();
            case QUICK_TILE -> tileAuthorized();
            case PROXIMITY -> proximity != null && proximity.running()
                    && authorized.target().direction() != null
                    && proximity.enabled(authorized.target().direction());
            case LYNK_PROXIMITY -> canDispatchLynkWidget(authorized);
            case GENERIC_PROXIMITY -> canDispatchGenericWidget(authorized);
        };
    }

    private DispatchResult executeDispatchControl(AuthorizedTarget authorized) {
        if (authorized == null
                || !hasValidAuthorizedTargetParts(authorized.entry(), authorized.action(), authorized.target())) {
            return new DispatchResult("blocked", "车控目标无效，请核对卡片按钮");
        }
        boolean fromVoice = authorized.entry() == LegacyEntry.MI_HOME
                && authorized.voiceTitle() != null && !authorized.voiceTitle().isEmpty();
        GalaxyProximity proximity = app.loadedCarKey();
        boolean sourceReady = sourceReady(authorized);
        BrandAdapter.Target target = authorized.target();
        CarAction action = authorized.action();
        if (!sourceReady || !app.isArmed() || target.brand() != app.brand.brand) {
            return new DispatchResult("blocked", "车控授权或连接已变化");
        }
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        if (!antiCrossover.allowRemoteControl()) {
            String prompt = authorized.entry() == LegacyEntry.WEAR
                    ? antiCrossover.wearPrompt(app.brand.appName)
                    : antiCrossover.userPrompt();
            return new DispatchResult("blocked", prompt);
        }
        boolean exclusive = authorized.entry() == LegacyEntry.QUICK_ISLAND
                || authorized.entry() == LegacyEntry.PHONE_KEY || authorized.entry() == LegacyEntry.PROXIMITY
                || authorized.entry() == LegacyEntry.LYNK_PROXIMITY || authorized.entry() == LegacyEntry.GENERIC_PROXIMITY
                || (authorized.entry() == LegacyEntry.QUICK_TILE && (action == CarAction.LOCK || action == CarAction.LYNK_UNLOCK || target.isLynkLock()))
                || lynkRequiresExclusive(target, authorized.expected());
        String function = ControlDispatches.function(action, target, "");
        ControlPause pause = controlPause(function, exclusive);
        if (pause != ControlPause.NONE) return new DispatchResult(pause.status, pause.messageForBrand(app.brand));
        if (action == CarAction.LOCK) {
            if (proximity != null && authorized.entry() != LegacyEntry.PROXIMITY) {
                proximity.onOtherLockAction();
            }
            app.appendEvent("准备" + target.title(), "车辆状态「" + app.widgets.read().motion()
                    + "」 · 锁态「" + target.lockState() + "」", false);
        }
        LegacyLynkConfirmation.Attempt attempt = null;
        if (shouldPrepareInCardConfirmation(app.brand, authorized.entry(), authorized.expected())) {
            BooleanSupplier confirmationReady = switch (authorized.entry()) {
                case MI_HOME -> app::miHomeReady;
                case PHONE_WIDGET -> app::isArmed;
                case QUICK_TILE -> this::tileAuthorized;
                case QUICK_ISLAND -> this::canUseQuickIsland;
                case LYNK_PROXIMITY -> authorized.confirmationSource() != null ? authorized.confirmationSource() : () -> false;
                default -> () -> app.hasService() && app.link.isCurrent(authorized.session());
            };
            attempt = legacyLynk.prepare(target, authorized.expected(), confirmationReady);
        }
        VoiceObservation voice = fromVoice
                ? new VoiceObservation(authorized.voiceTitle(), app.widgets.read().updatedAt()) : null;
        ControlDirection phoneLock = switch (authorized.entry()) {
            case PHONE_KEY, QUICK_ISLAND -> authorized.proximityDirection() != null
                    ? authorized.proximityDirection() : target.direction();
            case PROXIMITY, LYNK_PROXIMITY, GENERIC_PROXIMITY -> authorized.proximityDirection() != null
                    ? authorized.proximityDirection() : target.direction();
            default -> null;
        };
        ForegroundLaunchPolicy.ExecutionDecision execDecision = ForegroundLaunchPolicy.resolveExecution(
                app.brand, action, target.direction(),
                confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot());
        boolean brandDeclaresForeground = execDecision.declaredForeground();
        boolean foregroundLaunch = execDecision.effectiveForegroundLaunch();
        boolean unnecessaryForegroundLaunch = execDecision.unnecessaryUserForegroundOverride();
        boolean perActionOfficialConfirm = execDecision.officialAppConfirm();
        if (authorized.entry() == LegacyEntry.GENERIC_PROXIMITY
                && (execDecision.requiresForegroundGate() || perActionOfficialConfirm)) {
            VehicleStatus preJumpReading = app.widgets.read();
            Dispatch jumpDispatch = new Dispatch(target.cardId(), target.revision(), System.currentTimeMillis(),
                    action, target.slot(), target.key(), attempt, voice,
                    phoneLock, target.direction(), authorized.entry(),
                    true, false, preJumpReading.motion(), app.activeVehicleId(), preJumpReading.updatedAt());
            return dispatchGenericProximityViaShizukuJump(
                    authorized, jumpDispatch, function, exclusive,
                    perActionOfficialConfirm, unnecessaryForegroundLaunch);
        }
        boolean shizukuOnlyVirtualRelay = brandDeclaresForeground
                && !foregroundLaunch
                && !perActionOfficialConfirm
                && !ForegroundLaunchPolicy.requiresTailgOfficialConfirm(app.brand.id, action)
                && jump.enabled()
                && jump.readiness() == null;
        boolean foregroundWakeAttempt = false;
        if (execDecision.requiresForegroundGate() && !shizukuOnlyVirtualRelay) {
            ForegroundLaunchPolicy.Readiness readiness = ForegroundLaunchPolicy.checkReadiness(
                    foregroundLaunch, app.widgets.isScreenInteractive(), app.widgets.isKeyguardLocked());
            if (ForegroundLaunchPolicy.shouldBlock(readiness)) {
                ShizukuJump.PrereqSnapshot shizuku = jump.prereqSnapshot();
                String hint = authorized.entry() == LegacyEntry.WEAR
                        ? ForegroundLaunchPolicy.wearBlockedHint(readiness, externalCarApp(), shizuku)
                        : ForegroundLaunchPolicy.blockedHint(readiness, externalCarApp(), shizuku);
                return new DispatchResult("blocked", hint);
            }
            foregroundWakeAttempt = ForegroundLaunchPolicy.needsWakeAttempt(readiness);
        } else if (perActionOfficialConfirm) {
            foregroundWakeAttempt = !app.widgets.isScreenInteractive() || app.widgets.isKeyguardLocked();
        }
        VehicleStatus preReading = app.widgets.read();
        Dispatch dispatch = new Dispatch(target.cardId(), target.revision(), System.currentTimeMillis(), action,
                target.slot(), target.key(), attempt, voice,
                phoneLock, target.direction(), authorized.entry(),
                foregroundLaunch || shizukuOnlyVirtualRelay || perActionOfficialConfirm, foregroundWakeAttempt,
                preReading.motion(), app.activeVehicleId(), preReading.updatedAt());
        boolean deferUntilUnlocked = execDecision.deferUntilUnlocked() || shizukuOnlyVirtualRelay;
        boolean forceQuietVirtualOnly = shizukuOnlyVirtualRelay && !jump.lockedOff();
        boolean quiet = forceQuietVirtualOnly || TripPolicy.quiet(app.trip.enabled(TripPolicy.Feature.QUIET),
                authorized.entry() == LegacyEntry.WEAR || authorized.entry() == LegacyEntry.MI_HOME,
                app.widgets.isScreenInteractive(), app.widgets.isKeyguardLocked(),
                deferUntilUnlocked, perActionOfficialConfirm,
                jump.enabled());
        if (quiet || shizukuOnlyVirtualRelay || ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(
                deferUntilUnlocked, authorized.entry() == LegacyEntry.QUICK_TILE, app.widgets.isKeyguardLocked())) {
            boolean twoWheel = app.brand.isTwoWheel();
            LockedActionQueue.RiskTier riskTier =
                    LockedActionQueue.classifyRisk(app.brand, action, target.direction());
            String displayActionLabel = resolvedLockscreenActionLabel(action, target);
            LockedActionQueue.HighRiskMode userHighRiskMode = confirmations.highRiskLockscreenMode();
            boolean shizukuRearReady = jump.enabled()
                    && jump.lockedOff()
                    && jump.readiness() == null;
            LockedActionQueue.HighRiskMode highRiskMode =
                    XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                            userHighRiskMode,
                            rearTriggerScopeActive,
                            rearTriggerAllowWhileLocked,
                            rearTriggerDoubleTapVerified,
                            shizukuRearReady);
            if (LockedActionQueue.shouldBlockInUnlockedOnlyMode(riskTier, highRiskMode, true)) {
                return new DispatchResult("blocked", LockedActionQueue.unlockedOnlyBlockedHint(displayActionLabel));
            }
            Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                    app.getPackageManager().getLaunchIntentForPackage(app.brand.packageName));
            boolean rearOriginForFallback = rearTriggerScopeActive;
            LockedActionQueue.QueuedContinuation slot = enqueueLockedContinuation(
                    app.brand.id,
                    app.activeVehicleId(),
                    app.brand.packageName,
                    externalCarApp(),
                    action,
                    target.direction(),
                    twoWheel,
                    riskTier,
                    displayActionLabel,
                    highRiskMode,
                    unnecessaryForegroundLaunch,
                    new QueuedObserveMeta(authorized.entry(), voice, phoneLock, function, exclusive));
            boolean trying = beginJump(slot, authorized, dispatch, launchIntent, quiet);
            if ((quiet || shizukuOnlyVirtualRelay) && !trying) {
                if (slot != null) {
                    lockedQueue.cancelIfMatches(slot.id());
                    clearQueuedObserveMeta(slot.id());
                    unregisterLockedQueueReceiverAndDismissNotice();
                }
                String blockReason = shizukuOnlyVirtualRelay && riskTier == LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL
                        ? ("高风险动作「" + displayActionLabel + "」默认需解锁确认（当前已关闭主屏跳转兜底，请亮屏操作或开启「允许跳转官方 App 执行」）")
                        : "无打扰临时屏不可用或需要本人确认，未点按";
                return new DispatchResult("blocked", blockReason);
            }
            if (!trying) {
                showLockedFallback(slot, launchIntent, rearOriginForFallback);
            }
            confirmations.clearWearable();
            confirmations.clearMiHome();
            boolean jumpEligibleEntry = authorized.entry() != LegacyEntry.PROXIMITY
                    && authorized.entry() != LegacyEntry.LYNK_PROXIMITY
                    && authorized.entry() != LegacyEntry.GENERIC_PROXIMITY
                    && LockedActionQueue.jumpEligible(slot);
            String queuedNote = trying
                    ? (quiet ? "正在准备无打扰临时屏" : "已排队，正在尝试锁屏跳转")
                    : ForegroundLaunchPolicy.lockedFallbackNoteWithShizukuHint(
                            LockedActionQueue.queuedDispatchNoteForLabel(
                                    externalCarApp(), displayActionLabel, riskTier, highRiskMode, unnecessaryForegroundLaunch),
                            jump.enabled(),
                            jumpEligibleEntry,
                            jump.enabled() ? jump.prereqSnapshot() : null);
            return new DispatchResult(CoreDispatchStage.WAITING_UNLOCK.code, queuedNote);
        }
        boolean proximityEntry = authorized.entry() == LegacyEntry.PROXIMITY
                || authorized.entry() == LegacyEntry.LYNK_PROXIMITY
                || authorized.entry() == LegacyEntry.GENERIC_PROXIMITY;
        OfficialWidgetWakePolicy.PackageRuntimeState pkgState = app.widgets.inspectOfficialPackageState();
        OfficialWidgetWakePolicy.DormancyReason dormancy = app.widgets.primaryDormancyReason(pkgState);
        boolean userFgOverrideWithOverlay = foregroundLaunch
                && !brandDeclaresForeground
                && (app.phoneVisible() || ForegroundLaunchPolicy.canDrawOverlays(app));
        OfficialWidgetWakePolicy.WakeChannel controlWakeChannel =
                OfficialWidgetWakePolicy.resolveControlWakeChannel(
                        proximityEntry,
                        authorized.entry() == LegacyEntry.PHONE_WIDGET,
                        jump.canWakeOffscreen(),
                        app.phoneVisible(),
                        app.widgets.isScreenInteractive(),
                        app.widgets.isKeyguardLocked(),
                        userFgOverrideWithOverlay);
        OfficialWidgetWakePolicy.ControlPreWakeDecision preWakeDecision =
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        app.brand.readOnly(),
                        proximityEntry,
                        brandDeclaresForeground,
                        dormancy,
                        controlWakeChannel,
                        isOfficialWakeOnCooldown(app.brand.packageName));
        if (preWakeDecision == OfficialWidgetWakePolicy.ControlPreWakeDecision.PRE_WAKE_THEN_CLICK) {
            DispatchResult preWoken = beginDormantControlPreWake(
                    authorized, dispatch, function, exclusive, foregroundLaunch,
                    perActionOfficialConfirm, unnecessaryForegroundLaunch,
                    controlWakeChannel, dormancy);
            if (preWoken != null) {
                return preWoken;
            }
        }
        return clickAuthorized(authorized, dispatch, function, exclusive, foregroundLaunch,
                perActionOfficialConfirm, unnecessaryForegroundLaunch, null);
    }

    private DispatchResult clickAuthorized(AuthorizedTarget authorized, Dispatch dispatch,
                                           String function, boolean exclusive, boolean foregroundLaunch,
                                           boolean perActionOfficialConfirm, boolean unnecessaryForegroundLaunch,
                                           JumpRelayActivity relay) {
        CarAction action = authorized.action();
        BrandAdapter.Target target = authorized.target();
        ControlDirection phoneLock = dispatch.phoneLockDirection();
        boolean foregroundWakeAttempt = dispatch.foregroundWakeAttempt();
        boolean backgroundCpuHold = relay == null && !foregroundWakeAttempt && !app.widgets.isScreenInteractive();
        PowerManager.WakeLock wakeLock = foregroundWakeAttempt
                ? acquireForegroundWakeLock()
                : (backgroundCpuHold ? acquireBackgroundControlCpuWakeLock() : null);
        boolean clicked = false;
        try {
            app.trip.beforeClick(dispatch.dispatchedWall(), phoneLock == null ? dispatch.targetDirection() : phoneLock,
                    authorized.entry() == LegacyEntry.PROXIMITY || authorized.entry() == LegacyEntry.LYNK_PROXIMITY
                            || authorized.entry() == LegacyEntry.GENERIC_PROXIMITY);
            clicked = app.widgets.withJumpCaller(relay, () -> app.widgets.clickAuthorizedControl(
                    action, target, relay == null && authorized.allowStaleLock(),
                    foregroundLaunch || perActionOfficialConfirm));
            if (!clicked) {
                app.trip.failedClick();
                boolean forceStopped = app.widgets != null
                        && app.widgets.inspectOfficialPackageState().forceStopped();
                String blockedReason = forceStopped
                        ? OfficialWidgetWakePolicy.formatForceStoppedControlBlockedNote(externalCarApp())
                        : "官方按钮当前不可点击";
                receipts.begin(app.activeVehicleId(), System.currentTimeMillis(),
                        receiptLabel(authorized.entry(), action, dispatch.targetDirection()), ControlReceipts.Stage.BLOCKED);
                recordImmediateBlockedMicroTrace(authorized.entry(), action, target == null ? "" : target.slot(),
                        foregroundLaunch, blockedReason);
                return new DispatchResult("blocked", blockedReason);
            }
        } catch (RuntimeException unavailable) {
            if (!exclusive || authorized.entry() == LegacyEntry.LYNK_PROXIMITY
                    || authorized.entry() == LegacyEntry.GENERIC_PROXIMITY) {
                observeControl(dispatch, function, exclusive, false, relay);
            } else {
                receipts.begin(app.activeVehicleId(), dispatch.dispatchedWall(),
                        receiptLabel(dispatch.entry(), action, dispatch.targetDirection()), ControlReceipts.Stage.UNKNOWN);
            }
            return new DispatchResult("unknown", "转交结果未知，请到" + app.brand.appName + " App 查看");
        } finally {
            if (wakeLock != null) {
                if (clicked) {
                    scheduleReleaseWakeLock(wakeLock);
                } else {
                    releaseWakeLockQuietly(wakeLock);
                }
            }
        }
        if (action == CarAction.LOCK || action == CarAction.UNLOCK
                || action == CarAction.LYNK_UNLOCK || target.isLynkLock()) {
            ControlDirection resolved = resolveLockOrUnlockDirection(
                    action, phoneLock, target.direction(), app.genericKey.lockMode());
            if (resolved == ControlDirection.LOCK || resolved == ControlDirection.UNLOCK) {
                ledger.recordEffectiveLockDispatch(
                        dispatch.cardId(),
                        dispatch.widgetRevision(),
                        dispatch.initialDetail(),
                        dispatch.dispatchedWall(),
                        resolved);
                if (authorized.entry() != LegacyEntry.PROXIMITY
                        && authorized.entry() != LegacyEntry.LYNK_PROXIMITY
                        && authorized.entry() != LegacyEntry.GENERIC_PROXIMITY) {
                    ledger.recordManualLockDirection(resolved);
                }
            }
        }
        ForegroundLaunchPolicy.ClickTargetKind clickKind = app.widgets == null
                ? ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT
                : app.widgets.lastClickTargetKind();
        if (!app.brand.requiresSecondTap(action, target == null ? null : target.direction())) {
            boolean effectiveLaunchOnTargetDisplay = foregroundLaunch || relay != null;
            if (ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                    effectiveLaunchOnTargetDisplay, clicked, relay == null && authorized.entry() == LegacyEntry.QUICK_TILE, clickKind)) {
                supplement(relay, app.brand.packageName, externalCarApp(), action);
            }
            observeControl(dispatch, function, exclusive, true, relay);
        }
        // The queued path already consumed these. Do not clear a newer confirmation during preparation.
        if (relay == null) {
            confirmations.clearWearable();
            confirmations.clearMiHome();
        }
        boolean firstClickAutoLearnedActivity = !foregroundLaunch
                && !perActionOfficialConfirm
                && relay == null
                && clickKind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY
                && app.brand.controls != null
                && app.brand.controls.executionMode() == ForegroundLaunchPolicy.ExecutionMode.AUTO;
        if (firstClickAutoLearnedActivity && !app.phoneVisible()) {
            clearRearObservationTracking(action);
        }
        String note = (perActionOfficialConfirm && clickKind != ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN)
                ? perActionOfficialConfirmationNote(externalCarApp(), action, target)
                : foregroundLaunch
                ? (clickKind == ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN
                        ? ForegroundLaunchPolicy.unknownClickTargetNote(externalCarApp())
                        : ForegroundLaunchPolicy.dispatchedNote(
                                externalCarApp(), foregroundWakeAttempt, unnecessaryForegroundLaunch))
                : perActionOfficialConfirm
                ? perActionOfficialConfirmationNote(externalCarApp(), action, target)
                : firstClickAutoLearnedActivity
                ? (authorized.entry() == LegacyEntry.PHONE_WIDGET && app.phoneVisible()
                        ? ForegroundLaunchPolicy.dispatchedNote(externalCarApp(), false, false)
                        : ForegroundLaunchPolicy.autoLearnedForegroundBlockedNote(externalCarApp()))
                : switch (authorized.entry()) {
                    case PROXIMITY, LYNK_PROXIMITY -> proximityDispatchedNote(false);
                    case GENERIC_PROXIMITY -> proximityDispatchedNote(
                            app.genericKey.lockMode() == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS);
                    default -> DISPATCHED;
                };
        return new DispatchResult("dispatched", note);
    }

    private record QueuedObserveMeta(
            LegacyEntry entry,
            VoiceObservation voice,
            ControlDirection phoneLockDirection,
            String function,
            boolean exclusive) {}

    static boolean sameJumpButton(BrandAdapter.Target expected, BrandAdapter.Control current,
                                  ControlDirection direction) {
        return expected != null && current != null && current.ready()
                && java.util.Objects.equals(expected, current.target()) && direction == expected.direction();
    }

    private PendingJump preparingJump;
    private PendingProximityJump pendingProximityJump;
    private long lastProximityLockAlertElapsedMs = -1L;

    enum ProximityJumpGateOutcome {
        PROCEED_SILENT_JUMP,
        WAITING_JUMP_BUSY,
        BLOCKED_OFFICIAL_MANUAL_CONFIRM,
        BLOCKED_SHIZUKU_UNREADY
    }

    enum ProximityJumpClickDecision {
        PROCEED_CLICK,
        SKIP_ALREADY_AT_TARGET,
        ABORT_IN_CABIN_OR_DRIVING,
        ABORT_STATE_CHANGED
    }

    static ProximityJumpGateOutcome evaluateProximityForegroundGate(
            boolean officialAppManualConfirm,
            boolean foregroundSwitchEnabled,
            boolean shizukuJumpEnabled,
            ShizukuJump.PrereqSnapshot shizuku,
            boolean jumpBusyOrInFlight) {
        if (officialAppManualConfirm) {
            return ProximityJumpGateOutcome.BLOCKED_OFFICIAL_MANUAL_CONFIRM;
        }
        if (!GenericKeyEligibility.isShizukuRelayLiveReady(
                foregroundSwitchEnabled, shizukuJumpEnabled, shizuku)) {
            return ProximityJumpGateOutcome.BLOCKED_SHIZUKU_UNREADY;
        }
        if (jumpBusyOrInFlight) {
            return ProximityJumpGateOutcome.WAITING_JUMP_BUSY;
        }
        return ProximityJumpGateOutcome.PROCEED_SILENT_JUMP;
    }

    static ProximityJumpClickDecision evaluateProximityJumpClickSafety(
            boolean relayOwnedAndCanLaunch,
            boolean stillAuthorized,
            boolean antiCrossoverOk,
            ControlDirection requestedLockDirection,
            boolean carAudioInCabin,
            boolean vehicleDriving,
            OfficialWidgetWakePolicy.PostWakeControlCheck postWakeSafety) {
        if (!relayOwnedAndCanLaunch || !stillAuthorized || !antiCrossoverOk) {
            return ProximityJumpClickDecision.ABORT_STATE_CHANGED;
        }
        if (requestedLockDirection == ControlDirection.LOCK && (carAudioInCabin || vehicleDriving)) {
            return ProximityJumpClickDecision.ABORT_IN_CABIN_OR_DRIVING;
        }
        if (vehicleDriving) {
            return ProximityJumpClickDecision.ABORT_IN_CABIN_OR_DRIVING;
        }
        if (postWakeSafety == OfficialWidgetWakePolicy.PostWakeControlCheck.ALREADY_AT_TARGET_DIRECTION) {
            return ProximityJumpClickDecision.SKIP_ALREADY_AT_TARGET;
        }
        if (postWakeSafety != OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK) {
            return ProximityJumpClickDecision.ABORT_STATE_CHANGED;
        }
        return ProximityJumpClickDecision.PROCEED_CLICK;
    }

    static String formatProximityShizukuBlockedReason(
            ControlDirection direction,
            boolean foregroundSwitchEnabled,
            boolean shizukuJumpEnabled,
            ShizukuJump.PrereqSnapshot shizuku,
            String appName) {
        String actionWord = direction == ControlDirection.LOCK ? "离开自动上锁" : "靠近自动解锁";
        String cleanApp = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (!shizukuJumpEnabled) {
            return "未开启「Shizuku 增强模式」，本次未执行" + actionWord;
        }
        if (shizuku == null) {
            return "Shizuku 状态未就绪，本次未通过临时屏执行「" + cleanApp + "」" + actionWord;
        }
        String err = shizuku.readinessError();
        String detail = (err == null || err.trim().isEmpty()) ? ("Shizuku " + shizuku.state().shortLabel()) : err.trim();
        return detail + "，本次未通过临时屏执行「" + cleanApp + "」" + actionWord;
    }

    private DispatchResult dispatchGenericProximityViaShizukuJump(
            AuthorizedTarget authorized,
            Dispatch dispatch,
            String function,
            boolean exclusive,
            boolean perActionOfficialConfirm,
            boolean unnecessaryForegroundLaunch) {
        ControlDirection lockDir = dispatch.phoneLockDirection();
        ShizukuJump.PrereqSnapshot snap = jump.prereqSnapshot();
        boolean busy = pendingProximityJump != null
                || preparingJump != null
                || pendingDormantControlWake != null
                || !jump.canStartProximitySilent();
        ProximityJumpGateOutcome gate = evaluateProximityForegroundGate(
                perActionOfficialConfirm,
                confirmations.foregroundLaunchEnabled(),
                jump.enabled(),
                snap,
                busy);
        if (gate == ProximityJumpGateOutcome.BLOCKED_OFFICIAL_MANUAL_CONFIRM) {
            return new DispatchResult("blocked", "当前车型该操作需在官方 App 内手动确认，不支持无感自动执行");
        }
        if (gate == ProximityJumpGateOutcome.BLOCKED_SHIZUKU_UNREADY) {
            String reason = formatProximityShizukuBlockedReason(
                    lockDir, confirmations.foregroundLaunchEnabled(), jump.enabled(), snap, externalCarApp());
            if (lockDir == ControlDirection.LOCK) {
                notifyProximityLockBlockedByShizuku(reason);
            }
            return new DispatchResult("blocked", reason);
        }
        if (gate == ProximityJumpGateOutcome.WAITING_JUMP_BUSY) {
            return new DispatchResult("waiting", "临时屏幕正在执行其他控车，稍后重试");
        }
        GenericKeyAutomation.Run activeRun = app.genericKey.run();
        PendingProximityJump attempt = new PendingProximityJump(
                activeRun,
                authorized,
                dispatch,
                app.brand.packageName,
                externalCarApp(),
                function,
                exclusive,
                unnecessaryForegroundLaunch);
        pendingProximityJump = attempt;
        publishRelayBusy();
        if (!jump.startProximitySilent(attempt)) {
            pendingProximityJump = null;
            publishRelayBusy();
            String reason = formatProximityShizukuBlockedReason(
                    lockDir, confirmations.foregroundLaunchEnabled(), jump.enabled(), jump.prereqSnapshot(), externalCarApp());
            if (lockDir == ControlDirection.LOCK) {
                notifyProximityLockBlockedByShizuku(reason);
            }
            return new DispatchResult("blocked", reason);
        }
        String actionWord = lockDir == ControlDirection.LOCK ? "上锁" : "解锁";
        return new DispatchResult("dispatched", "正在通过 Shizuku 临时屏无感" + actionWord + "（" + externalCarApp() + "）");
    }

    private void cancelPendingProximityJump(String reason) {
        PendingProximityJump active = pendingProximityJump;
        if (active == null) return;
        pendingProximityJump = null;
        active.cancelled = true;
        jump.cancelPreparation();
        publishRelayBusy();
        if (reason != null && !reason.isEmpty()) {
            jump.record(reason);
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void notifyProximityLockBlockedByShizuku(String reason) {
        long nowElapsed = SystemClock.elapsedRealtime();
        if (lastProximityLockAlertElapsedMs > 0L
                && nowElapsed >= lastProximityLockAlertElapsedMs
                && nowElapsed - lastProximityLockAlertElapsedMs < PROXIMITY_LOCK_ALERT_COOLDOWN_MS) {
            return;
        }
        lastProximityLockAlertElapsedMs = nowElapsed;
        String brandName = (app.brand == null || app.brand.name == null || app.brand.name.trim().isEmpty())
                ? "当前车辆" : app.brand.name.trim();
        String title = brandName + "离开未自动上锁";
        String detail = reason + "，请手动确认锁车或重新启动 Shizuku";
        app.setFailureResult(title, detail);
        try {
            android.os.Vibrator vib = app.getSystemService(android.os.Vibrator.class);
            if (vib != null && vib.hasVibrator()) {
                long[] wave = new long[]{0L, 120L, 90L, 160L};
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    vib.vibrate(android.os.VibrationEffect.createWaveform(wave, -1));
                } else {
                    vib.vibrate(wave, -1);
                }
            }
        } catch (RuntimeException ignored) {
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            nm.createNotificationChannel(new NotificationChannel(
                    PROXIMITY_SHIZUKU_LOCK_ALERT_CHANNEL,
                    "无感钥匙未上锁提醒",
                    NotificationManager.IMPORTANCE_HIGH));
            Intent open = app.getPackageManager().getLaunchIntentForPackage(ShizukuJump.MANAGER);
            if (open == null) open = new Intent(app, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(
                    app,
                    PROXIMITY_SHIZUKU_LOCK_ALERT_NOTICE,
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            nm.notify(PROXIMITY_SHIZUKU_LOCK_ALERT_NOTICE, new Notification.Builder(app, PROXIMITY_SHIZUKU_LOCK_ALERT_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("未自动上锁 · " + brandName)
                    .setContentText(detail)
                    .setStyle(new Notification.BigTextStyle().bigText(detail))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build());
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * One-shot offscreen virtual-display execution for {@link LegacyEntry#GENERIC_PROXIMITY}.
     * Never enqueues into {@link LockedActionQueue} so phone unlock minutes later can never replay
     * a stale proximity lock/unlock command.
     */
    private final class PendingProximityJump implements ShizukuJump.Listener {
        final GenericKeyAutomation.Run capturedRun;
        final AuthorizedTarget authorized;
        final Dispatch originalDispatch;
        final String expectedPkg;
        final String appName;
        final String function;
        final boolean exclusive;
        final boolean unnecessaryForegroundLaunch;
        volatile boolean cancelled;

        PendingProximityJump(GenericKeyAutomation.Run capturedRun,
                             AuthorizedTarget authorized,
                             Dispatch originalDispatch,
                             String expectedPkg,
                             String appName,
                             String function,
                             boolean exclusive,
                             boolean unnecessaryForegroundLaunch) {
            this.capturedRun = capturedRun;
            this.authorized = authorized;
            this.originalDispatch = originalDispatch;
            this.expectedPkg = expectedPkg;
            this.appName = appName;
            this.function = function;
            this.exclusive = exclusive;
            this.unnecessaryForegroundLaunch = unnecessaryForegroundLaunch;
        }

        private void rollbackWithoutClick(String reason, boolean alertOnLock) {
            ControlDirection dir = originalDispatch.phoneLockDirection();
            if (dir == ControlDirection.LOCK || dir == ControlDirection.UNLOCK) {
                ledger.onOfficialLockControlFailure(
                        originalDispatch.cardId(), originalDispatch.widgetRevision(), dir);
            }
            lastGenericSeparateDirection = null;
            nextGenericKeyActionAt = Math.max(nextGenericKeyActionAt, SystemClock.elapsedRealtime() + 5_000L);
            if (capturedRun != null) {
                app.genericKey.notifyOfficialControlFailure(capturedRun, dir, reason);
            }
            jump.record("无感钥匙临时屏未执行 · " + reason);
            if (alertOnLock && dir == ControlDirection.LOCK) {
                notifyProximityLockBlockedByShizuku("临时屏未完成（" + reason + "）");
            }
        }

        @Override public void unavailable(String reason) {
            if (cancelled || pendingProximityJump != this) return;
            pendingProximityJump = null;
            publishRelayBusy();
            rollbackWithoutClick(reason == null || reason.isEmpty() ? "临时屏幕不可用" : reason, true);
        }

        @Override public void visible(JumpRelayActivity relay) {
            if (cancelled || pendingProximityJump != this) {
                jump.close(relay);
                return;
            }
            pendingProximityJump = null;
            publishRelayBusy();

            ControlDirection lockDir = originalDispatch.phoneLockDirection();
            boolean relayOk = jump.owns(relay) && relay.canLaunch()
                    && jump.enabled()
                    && jump.readiness() == null;
            boolean stillAuth = app.brand != null
                    && expectedPkg.equals(app.brand.packageName)
                    && app.isArmed()
                    && Objects.equals(originalDispatch.vehicleId(), app.activeVehicleId())
                    && app.genericKey.current(capturedRun)
                    && (lockDir == null || capturedRun.enabled(lockDir));
            boolean antiCrossoverOk = app.evaluateActiveAntiCrossover().allowRemoteControl();
            boolean carAudioInCabin = app.genericKey.isCarAudioConnectedNow();
            boolean driving = ProximityMonitorRuntime.isVehicleDriving(
                    app.widgets, System.currentTimeMillis(), false);

            BrandAdapter.Control freshControl = (app.brand != null && app.widgets != null)
                    ? control(authorized.action()) : null;
            boolean stateCheck = confirmations.switchStateCheckEnabled();
            boolean usable = isControlUsableWithStatePolicy(freshControl, stateCheck)
                    || (authorized.allowStaleLock() && freshControl != null && "loading".equals(freshControl.slotState()));
            BrandAdapter.Target freshTarget = freshControl == null ? null : freshControl.target();
            if (freshTarget == null && authorized.allowStaleLock()) {
                freshTarget = authorized.target();
            }
            String expectedSlot = authorized.target() == null ? "" : authorized.target().slot();
            String currentSlot = freshTarget == null ? "" : freshTarget.slot();
            ControlDirection expectedTargetDir = authorized.target() == null ? null : authorized.target().direction();
            ControlDirection currentTargetDir = freshTarget == null ? null : freshTarget.direction();

            OfficialWidgetWakePolicy.PostWakeControlCheck postWakeSafety =
                    OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                            stillAuth, antiCrossoverOk, usable,
                            expectedSlot, currentSlot, expectedTargetDir, currentTargetDir);

            ProximityJumpClickDecision decision = evaluateProximityJumpClickSafety(
                    relayOk, stillAuth, antiCrossoverOk,
                    lockDir, carAudioInCabin, driving, postWakeSafety);

            if (decision == ProximityJumpClickDecision.SKIP_ALREADY_AT_TARGET) {
                jump.close(relay);
                String note = app.brand.name + "自动车锁 · 顶部卡片已处于目标车锁状态，无需重复点按";
                jump.record(note);
                app.setResult(note);
                return;
            }
            if (decision == ProximityJumpClickDecision.ABORT_IN_CABIN_OR_DRIVING) {
                jump.close(relay);
                rollbackWithoutClick("检测到车辆行驶中或已回到车内，已中止自动控锁", false);
                return;
            }
            if (decision != ProximityJumpClickDecision.PROCEED_CLICK || freshTarget == null) {
                jump.close(relay);
                rollbackWithoutClick("车辆、按钮或授权状态已变化", lockDir == ControlDirection.LOCK);
                return;
            }

            final long started = SystemClock.elapsedRealtime();
            try {
                AuthorizedTarget refreshedAuth = new AuthorizedTarget(
                        authorized.entry(),
                        authorized.session(),
                        authorized.action(),
                        freshTarget,
                        null,
                        null,
                        authorized.proximityDirection(),
                        authorized.confirmationSource(),
                        authorized.allowStaleLock(),
                        authorized.allowDisconnectLock());
                VehicleStatus before = app.widgets.read();
                Dispatch actual = new Dispatch(
                        freshTarget.cardId(),
                        freshTarget.revision(),
                        System.currentTimeMillis(),
                        authorized.action(),
                        freshTarget.slot(),
                        freshTarget.key(),
                        null,
                        null,
                        lockDir,
                        freshTarget.direction(),
                        authorized.entry(),
                        true,
                        false,
                        before.motion(),
                        originalDispatch.vehicleId(),
                        before.updatedAt());
                DispatchResult sent = clickAuthorized(
                        refreshedAuth, actual, function, exclusive,
                        true, false, unnecessaryForegroundLaunch, relay);
                if (!"dispatched".equals(sent.state())) {
                    jump.close(relay);
                    rollbackWithoutClick(sent.note(), lockDir == ControlDirection.LOCK);
                    return;
                }
                if (app.brand.requiresSecondTap(authorized.action(), freshTarget.direction())) {
                    jump.record("无感钥匙已点按组件，等待官方组件二次确认");
                    scheduleSecondTapPending(
                            refreshedAuth,
                            "",
                            started,
                            () -> jump.owns(relay) && relay.canLaunch() && jump.readiness() == null
                                    && app.isArmed() && app.genericKey.current(capturedRun),
                            (st, note) -> {
                                if (!"dispatched".equals(st)) {
                                    rollbackWithoutClick("官方二次确认未完成（" + note + "）", lockDir == ControlDirection.LOCK);
                                } else {
                                    jump.record("无感钥匙已完成临时屏二次点按，等待车况回读");
                                }
                            },
                            relay);
                } else {
                    jump.record("无感钥匙已通过临时屏点按「" + appName + "」组件，等待车况回读");
                }
            } catch (RuntimeException unknown) {
                jump.close(relay);
                rollbackWithoutClick("临时屏点按异常", lockDir == ControlDirection.LOCK);
            }
        }
    }

    // This is a lease on the existing pending-click slot, never a second command queue.
    private final class PendingJump implements ShizukuJump.Listener {
        final LockedActionQueue.QueuedContinuation slot;
        final AuthorizedTarget authorized;
        final ControlAuthorizationPrompt.Target binding;
        final Dispatch dispatch;
        final QueuedObserveMeta meta;
        final Intent launch;
        BandMessage wearRequest;
        boolean quiet;

        PendingJump(LockedActionQueue.QueuedContinuation slot, AuthorizedTarget authorized,
                    Dispatch dispatch, Intent launch) {
            this.slot = slot;
            this.authorized = authorized;
            this.binding = app.authorizationTarget();
            this.dispatch = dispatch;
            this.meta = queuedObserveMeta;
            this.launch = launch;
        }

        private boolean stillAuthorized() {
            return jump.enabled() && binding.equals(app.authorizationTarget()) && app.isArmed()
                    && sourceReady(authorized) && app.widgets != null
                    && app.widgets.boundForJump(authorized.target().cardId())
                    && (authorized.confirmationSource() == null || authorized.confirmationSource().getAsBoolean())
                    && (confirmations.highRiskLockscreenMode() == slot.highRiskMode()
                            || (slot.highRiskMode() == LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK
                                    && confirmations.highRiskLockscreenMode() != LockedActionQueue.HighRiskMode.UNLOCKED_ONLY))
                    && app.evaluateActiveAntiCrossover().allowRemoteControl()
                    && slot.packageName().equals(app.brand.packageName)
                    && slot.vehicleId().equals(app.activeVehicleId())
                    && slot.brandId().equals(app.brand.id);
        }

        private boolean sameButton() {
            BrandAdapter.Control current = control(slot.action());
            return sameJumpButton(authorized.target(), current, slot.expectedDirection())
                    && controlPause(meta.function(), meta.exclusive()) == ControlPause.NONE;
        }

        void reply(String state, String note) {
            BandMessage request = wearRequest;
            if (request != null) {
                wearRequest = null;
                receipt(authorized.session(), request, state, note);
            } else {
                app.setResult(note);
            }
        }

        void discard(String note) {
            if (preparingJump != this) return;
            preparingJump = null;
            jump.cancelPreparation();
            lockedQueue.cancelIfMatches(slot.id());
            clearQueuedObserveMeta(slot.id());
            if (lockedQueue.peek(SystemClock.elapsedRealtime()) == null) {
                unregisterLockedQueueReceiverAndDismissNotice();
            }
            if (activeWearLockedQueueSlotId == slot.id()) activeWearLockedQueueToken = "";
            jump.record(note);
            reply("blocked", note);
        }

        void fallback(String reason, boolean unlocking) {
            if (preparingJump != this) return;
            if (quiet) {
                discard("无打扰执行已中止，未点按 · " + reason);
                return;
            }
            if (!confirmations.foregroundLaunchEnabled()) {
                discard("临时屏未完成且已关闭主屏跳转兜底，未发送 · " + reason);
                return;
            }
            if (lockedQueue.peek(SystemClock.elapsedRealtime()) != slot || !stillAuthorized()) {
                discard("授权或排队状态已变化，未发送");
                return;
            }
            preparingJump = null;
            String matchingFailure = jump.lastFailure();
            String compactWear = jump.lastWearFallbackReceipt();
            jump.cancelPreparation();
            jump.record(reason + "，已转回解锁续跑");
            String note = resolveJumpFallbackReplyNote(
                    reason, matchingFailure, compactWear, wearRequest != null);
            if (wearRequest == null || wearRequest.supportsWaitingUnlock()) {
                reply(BandMessage.WAITING_UNLOCK_FEATURE, note);
            } else {
                reply("unknown", note + "，请勿重复发送");
            }
            if (unlocking) return;
            if (!app.widgets.isKeyguardLocked()) {
                onUserUnlockedForQueuedAction(null, slot.id(), false);
                return;
            }
            notifyRearObservationIfTracked(
                    slot.action(),
                    slot.vehicleId(),
                    XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                    reason,
                    true);
            showLockedFallback(slot, launch, isPrimaryDisplayOffWithRearInteractive());
        }

        @Override public void unavailable(String reason) {
            fallback(reason, false);
        }

        @Override public void visible(JumpRelayActivity relay) {
            if (preparingJump != this) { jump.close(relay); return; }
            if (!jump.controlScreenMatches()) {
                jump.close(relay);
                fallback("屏幕状态已变化", false);
                return;
            }
            if (!stillAuthorized() || !sameButton() || !relay.canLaunch()
                    || !lockedQueue.claimForJump(slot, SystemClock.elapsedRealtime())) {
                jump.close(relay);
                discard("车辆、按钮或授权状态已变化，未发送");
                return;
            }

            // From this point even an exception is ambiguous. No unlock continuation remains.
            preparingJump = null;
            clearQueuedObserveMeta(slot.id());
            unregisterLockedQueueReceiverAndDismissNotice();
            if (activeWearLockedQueueSlotId == slot.id()) activeWearLockedQueueToken = "";
            final long started = SystemClock.elapsedRealtime();
            try {
                VehicleStatus before = app.widgets.read();
                Dispatch actual = new Dispatch(dispatch.cardId(), dispatch.widgetRevision(),
                        System.currentTimeMillis(), dispatch.action(), dispatch.slot(), dispatch.targetKey(),
                        dispatch.lynkAttempt(), dispatch.voice(), dispatch.phoneLockDirection(),
                        dispatch.targetDirection(), dispatch.entry(), true, false, before.motion(),
                        dispatch.vehicleId(), before.updatedAt());
                ForegroundLaunchPolicy.ExecutionDecision policy = ForegroundLaunchPolicy.resolveExecution(
                        app.brand, slot.action(), slot.expectedDirection(),
                        confirmations.foregroundLaunchEnabled(), app.learnedForegroundSnapshot());
                DispatchResult sent = clickAuthorized(authorized, actual, meta.function(), meta.exclusive(),
                        policy.effectiveForegroundLaunch(), policy.officialAppConfirm(),
                        slot.canDisableInAuthSettings(), relay);
                if ("dispatched".equals(sent.state())
                        && app.brand.requiresSecondTap(slot.action(), slot.expectedDirection())) {
                    jump.record("已点按组件，等待官方组件确认");
                    scheduleSecondTapPending(authorized, wearRequest == null ? "" : wearRequest.token(), started,
                            () -> jump.owns(relay) && relay.canLaunch() && jump.controlScreenMatches()
                                    && jump.readiness() == null && stillAuthorized(),
                            (state, note) -> complete(state), relay);
                    main.postDelayed(() -> {
                        if (wearRequest != null) reply("unknown", "已点按组件，等待官方确认，请勿重发");
                    }, 2300);
                } else {
                    complete(sent.state());
                }
            } catch (RuntimeException unknown) {
                complete("unknown");
            }
        }

        private void complete(String state) {
            boolean sent = "dispatched".equals(state);
            boolean official = ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                    slot.brandId(), slot.action(), slot.expectedDirection());
            String result = sent ? (official ? "已点按组件，请解锁后前往官方 App 确认" : "已点按官方组件，等待车况回读")
                    : "请解锁后在官方 App 核对，勿重复操作";
            jump.record(result);
            if (sent && official) {
                postLockedReceiptStageNotice(LockedActionQueue.ReceiptStage.HANDED_OFF_PENDING_VERIFY,
                        slot.appName(), slot.actionLabel(), "", launch, CONTROL_WAIT_MS + 3000L);
            }
            recordAuthorizedDispatch(authorized, new DispatchResult(sent ? state : "unknown", result));
            notifyRearObservationIfTracked(
                    slot.action(),
                    slot.vehicleId(),
                    (sent && !official)
                            ? XiaomiRearEnhancementPolicy.ExecutionStage.HANDED_OFF
                            : XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                    result,
                    !sent || official);
            if (meta.voice() != null) app.reportMiHomeControl(meta.voice().title(),
                    "dispatched".equals(state) ? ControlStage.DISPATCHED : ControlStage.UNKNOWN, result);
            reply("dispatched".equals(state) ? state : "unknown", result);
        }
    }

    private boolean beginJump(LockedActionQueue.QueuedContinuation slot, AuthorizedTarget target,
                              Dispatch dispatch, Intent launch, boolean quiet) {
        if (!jump.enabled()
                || !LockedActionQueue.jumpEligible(slot) || !(quiet ? jump.quietReady() : jump.lockedOff())) return false;
        // Automatic proximity policies and their existing timing stay untouched.
        if (target.entry() == LegacyEntry.PROXIMITY || target.entry() == LegacyEntry.LYNK_PROXIMITY
                || target.entry() == LegacyEntry.GENERIC_PROXIMITY) return false;
        PendingJump attempt = new PendingJump(slot, target, dispatch, launch);
        attempt.quiet = quiet;
        if (!jump.start(false, attempt, quiet)) {
            String error = jump.readiness();
            if (error != null) jump.record(error + (quiet ? "，未点按" : "，已转回解锁续跑"));
            return false;
        }
        preparingJump = attempt;
        return true;
    }

    private void showLockedFallback(LockedActionQueue.QueuedContinuation slot, Intent launchIntent) {
        showLockedFallback(slot, launchIntent, false);
    }

    private void showLockedFallback(
            LockedActionQueue.QueuedContinuation slot,
            Intent launchIntent,
            boolean rearOrigin) {
        if (slot == null) return;
        postLockedContinuationNotice(slot, launchIntent);
        app.note("已挂入 " + slot.remainingSeconds(SystemClock.elapsedRealtime()) + " 秒解锁续发队列",
                LockedActionQueue.queuedDispatchNoteForLabel(slot.appName(), slot.actionLabel(),
                        slot.riskTier(), slot.highRiskMode(), slot.canDisableInAuthSettings()), false);
        android.hardware.display.DisplayManager dm =
                app.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display def = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        boolean primaryOff = def != null && def.getState() == android.view.Display.STATE_OFF;
        XiaomiRearCardController rear = app.xiaomiRearCard();
        boolean rearInteractive = rear != null
                && rear.isRearScreenSupported()
                && rear.displayHelper().hasHardwareRearDisplay()
                && rear.displayHelper().isRearDisplayInteractive();
        if (XiaomiRearEnhancementPolicy.shouldSuppressFrontScreenWakeOnLockedFallback(
                rearOrigin, primaryOff, rearInteractive)) {
            return;
        }
        PowerManager.WakeLock relayWakeLock = acquireForegroundWakeLock();
        try {
            tryLaunchLockscreenRelay(slot.id());
        } finally {
            if (relayWakeLock != null) scheduleReleaseWakeLock(relayWakeLock);
        }
        if (!app.phoneVisible() && !ForegroundLaunchPolicy.canDrawOverlays(app)) {
            app.appendEvent("建议开启悬浮窗以自动唤醒锁屏解锁",
                    "开启悬浮窗与「后台弹出界面」（配合手表/手环蓝牙解锁）可锁屏自动接力；当前解锁手机或点锁屏通知即可续发" + slot.appName(),
                    false);
        }
    }

    private void supplement(JumpRelayActivity relay, String packageName, String appName, CarAction action) {
        if (relay == null) {
            scheduleOfficialAppForegroundLaunch(packageName, appName, action);
            return;
        }
        ControlAuthorizationPrompt.Target original = app.authorizationTarget();
        main.postDelayed(() -> {
            if (!jump.owns(relay) || !jump.controlScreenMatches() || !relay.canLaunch()
                    || !original.equals(app.authorizationTarget()) || !app.isArmed()
                    || original.card() == null || app.widgets == null || !app.widgets.boundForJump(original.card().id)
                    || !app.evaluateActiveAntiCrossover().allowRemoteControl()
                    || !packageName.equals(app.brand.packageName)
                    || jump.readiness() != null || !jump.enabled()) return;
            try {
                Intent launch = app.getPackageManager().getLaunchIntentForPackage(packageName);
                if (launch == null || launch.getComponent() == null
                        || !packageName.equals(launch.getComponent().getPackageName())) return;
                relay.startActivity(launch, android.app.ActivityOptions.makeBasic()
                        .setLaunchDisplayId(relay.displayId()).toBundle());
            } catch (RuntimeException ignored) {
                jump.record("已点按组件，官方页面未能打开，请解锁核对");
            }
        }, ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS);
    }

    private long queuedObserveSlotId = -1L;
    private QueuedObserveMeta queuedObserveMeta;

    static boolean requiresPerActionOfficialAppConfirmation(BrandConfig brand,
                                                            CarAction action,
                                                            BrandAdapter.Target target) {
        return brand != null
                && ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                        brand.id, action, target == null ? null : target.direction());
    }

    static String perActionOfficialConfirmationNote(String appName,
                                                    CarAction action,
                                                    BrandAdapter.Target target) {
        String resolvedApp = (appName == null || appName.isEmpty()) ? "官方" : appName;
        if (action == CarAction.LOCK && target != null && target.direction() == ControlDirection.UNLOCK) {
            return "已发起解锁，请在" + resolvedApp + " App 二次确认";
        }
        return "已发起操作，请在" + resolvedApp + " App 二次确认";
    }

    private Intent officialLaunchIntentForCurrentBrand() {
        if (app.brand == null || app.brand.packageName == null || app.brand.packageName.isEmpty()) {
            return null;
        }
        return ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                app.getPackageManager().getLaunchIntentForPackage(app.brand.packageName));
    }

    private void scheduleOfficialAppForegroundLaunch(String packageName, String appName, CarAction action) {
        if (packageName == null || packageName.isEmpty()) return;
        main.postDelayed(() -> launchOfficialAppForeground(packageName, appName, action),
                ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS);
    }

    private void launchOfficialAppForeground(String packageName, String appName, CarAction action) {
        Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                app.getPackageManager().getLaunchIntentForPackage(packageName));
        if (launchIntent == null) return;
        boolean keyguardLocked = app.widgets != null && app.widgets.isKeyguardLocked();
        if (keyguardLocked) {
            // Official widget button was ALREADY clicked once before the screen re-locked within 180ms:
            // queue a launch-only continuation that NEVER clicks the widget button a second time.
            enqueueLockedLaunchOnlyContinuation(
                    app.brand.id,
                    app.activeVehicleId(),
                    packageName,
                    appName,
                    action,
                    app.brand.isTwoWheel(),
                    isUnnecessaryForegroundLaunch(action, null),
                    launchIntent);
            return;
        }
        boolean canLaunchFromBackground = app.phoneVisible() || ForegroundLaunchPolicy.canDrawOverlays(app);
        Bundle balOptions = ForegroundLaunchPolicy.backgroundActivityLaunchOptions();
        boolean launched = false;
        try {
            app.startActivity(launchIntent, balOptions);
            launched = canLaunchFromBackground;
        } catch (RuntimeException blockedBySystem) {
            Log.w(TAG, "foreground official app launch rejected: " + blockedBySystem.getMessage());
        }
        if (!launched) {
            String safeName = (appName == null || appName.isEmpty()) ? "官方 App" : appName;
            app.appendEvent("需开启悬浮窗以自动拉起" + safeName,
                    "请在「授权确认」开启悬浮窗及后台弹出界面权限；本次可点通知横幅打开" + safeName, true);
            postForegroundLaunchFallbackNotice(launchIntent, safeName, action);
        }
    }

    private LockedActionQueue.QueuedContinuation enqueueLockedContinuation(
            String brandId,
            String vehicleId,
            String packageName,
            String appName,
            CarAction action,
            ControlDirection expectedDirection,
            boolean twoWheel,
            LockedActionQueue.RiskTier riskTier,
            String displayActionLabel,
            LockedActionQueue.HighRiskMode highRiskMode,
            boolean canDisableInAuthSettings,
            QueuedObserveMeta observeMeta) {
        long nowElapsed = SystemClock.elapsedRealtime();
        if (preparingJump != null) preparingJump.discard("已有新请求，旧请求未发送");
        LockedActionQueue.QueuedContinuation slot =
                lockedQueue.enqueue(brandId, vehicleId, packageName, appName, action,
                        expectedDirection, twoWheel, highRiskMode, canDisableInAuthSettings,
                        riskTier, displayActionLabel, nowElapsed);
        if (slot == null) return null;
        queuedObserveSlotId = slot.id();
        queuedObserveMeta = observeMeta;
        ensureLockedQueueReceiverRegistered();
        scheduleSlotExpirationCheck(slot.id(), slot.riskTier().ttlMs + 150L);

        return slot;
    }

    private LockedActionQueue.QueuedContinuation enqueueLockedLaunchOnlyContinuation(
            String brandId,
            String vehicleId,
            String packageName,
            String appName,
            CarAction action,
            boolean twoWheel,
            boolean canDisableInAuthSettings,
            Intent launchIntent) {
        long nowElapsed = SystemClock.elapsedRealtime();
        if (preparingJump != null) preparingJump.discard("已有新请求，旧请求未发送");
        LockedActionQueue.QueuedContinuation slot =
                lockedQueue.enqueueLaunchOnly(brandId, vehicleId, packageName, appName, action,
                        twoWheel, canDisableInAuthSettings, nowElapsed);
        if (slot == null) return null;
        ensureLockedQueueReceiverRegistered();
        scheduleSlotExpirationCheck(slot.id(), LockedActionQueue.L2_TTL_MS + 150L);
        postLockedContinuationNotice(slot, launchIntent);
        app.note("已点按小组件 · 待解锁打开" + slot.appName(),
                "解锁后将仅打开" + slot.appName() + "界面，不会重复点击车控按钮",
                false);
        return slot;
    }

    private void scheduleSlotExpirationCheck(long slotId, long delayMs) {
        main.postDelayed(() -> {
            LockedActionQueue.QueuedContinuation expired =
                    lockedQueue.expireIfMatches(slotId, SystemClock.elapsedRealtime());
            if (expired != null) {
                clearQueuedObserveMeta(slotId);
                unregisterLockedQueueReceiverAndDismissNotice();
                String phase = expired.awaitingPostUnlockConfirm() ? "解锁后未点击确认" : "有效期内未检测到手机解锁";
                app.note("锁屏车控续发已超时作废",
                        phase + "，已自动取消「" + expired.actionLabel() + "」（" + expired.appName() + "）", false);
            }
        }, delayMs);
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void ensureLockedQueueReceiverRegistered() {
        if (lockedQueueReceiver != null) return;
        android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                String act = intent.getAction();
                long slotId = intent.getLongExtra(LockedActionQueue.EXTRA_SLOT_ID, 0L);
                if (LockedActionQueue.ACTION_CANCEL_QUEUED.equals(act)) {
                    cancelLockedContinuationSlot(slotId, true);
                } else if (LockedActionQueue.ACTION_CONFIRM_QUEUED.equals(act)) {
                    onUserConfirmedQueuedAction(null, slotId);
                } else if (Intent.ACTION_USER_PRESENT.equals(act)) {
                    onUserUnlockedForQueuedAction(null, 0L, false);
                }
            }
        };
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(LockedActionQueue.ACTION_CANCEL_QUEUED);
        filter.addAction(LockedActionQueue.ACTION_CONFIRM_QUEUED);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }
        lockedQueueReceiver = receiver;
    }

    private boolean onUserUnlockedForQueuedAction(Activity relayCaller, long expectedSlotId, boolean explicitNoticeTap) {
        long nowElapsed = SystemClock.elapsedRealtime();
        if (preparingJump != null && (expectedSlotId <= 0 || preparingJump.slot.id() == expectedSlotId)) {
            if (app.widgets != null && app.widgets.isKeyguardLocked()) return false;
            if (preparingJump.quiet) return false;
            preparingJump.fallback("手机已解锁", true);
        }
        LockedActionQueue.PollOutcome outcome = lockedQueue.pollOnUnlock(
                nowElapsed, app.brand.id, app.activeVehicleId(), app.isArmed(), expectedSlotId, explicitNoticeTap);
        if (outcome.status() == LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM
                && outcome.continuation() != null) {
            LockedActionQueue.QueuedContinuation awaiting = outcome.continuation();
            Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                    app.getPackageManager().getLaunchIntentForPackage(awaiting.packageName()));
            long ttlMs = Math.max(1_000L, awaiting.remainingMillis(nowElapsed));
            scheduleSlotExpirationCheck(awaiting.id(), ttlMs + 150L);
            boolean posted = postPostUnlockConfirmNotice(awaiting, launchIntent);
            QueuedObserveMeta meta = (queuedObserveSlotId == awaiting.id()) ? queuedObserveMeta : null;
            if (meta != null && meta.voice() != null) {
                app.reportMiHomeControl(meta.voice().title(), ControlStage.AWAITING_CONFIRM,
                        "请在有效期内点击通知确认执行「" + awaiting.actionLabel() + "」");
            }
            if (posted) {
                app.note("手机已解锁 · 待车主确认车控",
                        "请在 " + awaiting.remainingSeconds(nowElapsed) + " 秒内点击通知「确认执行」以触发「"
                                + awaiting.actionLabel() + "」",
                        false);
            } else {
                app.note("通知权限未开启 · 待确认车控将到期作废",
                        "未能展示「" + awaiting.actionLabel() + "」确认通知，将在到期后自动作废",
                        true);
            }
            return false;
        }
        if (outcome.status() == LockedActionQueue.PollStatus.NONE) {
            if (lockedQueue.peek(nowElapsed) == null) {
                unregisterLockedQueueReceiverAndDismissNotice();
            }
            return false;
        }
        unregisterLockedQueueReceiverAndDismissNotice();
        if (outcome.status() == LockedActionQueue.PollStatus.VEHICLE_MISMATCH && outcome.continuation() != null) {
            clearQueuedObserveMeta(outcome.continuation().id());
            app.note("锁屏车控续发已中止",
                    "激活车辆已切换，已自动放弃执行「" + outcome.continuation().actionLabel() + "」", true);
            return false;
        }
        if (outcome.status() != LockedActionQueue.PollStatus.READY_TO_RESUME || outcome.continuation() == null) {
            if (outcome.continuation() != null) {
                clearQueuedObserveMeta(outcome.continuation().id());
            }
            return false;
        }
        return executeResumedQueuedContinuation(outcome.continuation(), relayCaller);
    }

    boolean onUserConfirmedQueuedAction(Activity relayCaller, long expectedSlotId) {
        KeyguardManager km = app.getSystemService(KeyguardManager.class);
        if (km != null && (km.isKeyguardLocked() || km.isDeviceLocked())) {
            tryLaunchLockscreenRelay(expectedSlotId);
            return false;
        }
        LockedActionQueue.PollOutcome outcome = lockedQueue.confirmPostUnlock(
                expectedSlotId, SystemClock.elapsedRealtime(), app.brand.id, app.activeVehicleId(), app.isArmed());
        if (outcome.status() == LockedActionQueue.PollStatus.NONE) {
            if (lockedQueue.peek(SystemClock.elapsedRealtime()) == null) {
                unregisterLockedQueueReceiverAndDismissNotice();
            }
            return false;
        }
        unregisterLockedQueueReceiverAndDismissNotice();
        if (outcome.status() == LockedActionQueue.PollStatus.VEHICLE_MISMATCH && outcome.continuation() != null) {
            clearQueuedObserveMeta(outcome.continuation().id());
            app.note("锁屏车控续发已中止",
                    "激活车辆已切换，已自动放弃执行「" + outcome.continuation().actionLabel() + "」", true);
            return false;
        }
        if (outcome.status() == LockedActionQueue.PollStatus.READY_TO_RESUME && outcome.continuation() != null) {
            return executeResumedQueuedContinuation(outcome.continuation(), relayCaller);
        }
        if (outcome.continuation() != null) {
            clearQueuedObserveMeta(outcome.continuation().id());
        }
        return false;
    }

    private void clearQueuedObserveMeta(long slotId) {
        if (preparingJump != null && preparingJump.slot.id() == slotId) {
            preparingJump.discard("请求已取消，未发送");
        }
        if (queuedObserveSlotId == slotId) {
            queuedObserveSlotId = -1L;
            queuedObserveMeta = null;
        }
    }

    private boolean executeResumedQueuedContinuation(LockedActionQueue.QueuedContinuation slot, Activity relayCaller) {
        QueuedObserveMeta meta = (queuedObserveSlotId == slot.id()) ? queuedObserveMeta : null;
        clearQueuedObserveMeta(slot.id());

        Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                app.getPackageManager().getLaunchIntentForPackage(slot.packageName()));

        // P0-2 safety invariant: if the widget button was ALREADY clicked before a 180ms re-lock,
        // resume ONLY launches the official foreground page and NEVER clicks the widget button again.
        if (!slot.shouldClickWidget()) {
            lockedQueue.markDispatched(slot.id());
            if (activeWearLockedQueueSlotId == slot.id()) {
                activeWearLockedQueueToken = "";
            }
            postLockedReceiptStageNotice(
                    LockedActionQueue.ReceiptStage.HANDED_OFF,
                    slot.appName(), slot.actionLabel(), "", launchIntent, CONTROL_WAIT_MS + 3_000L);
            return launchOfficialAppAfterResume(slot, launchIntent, relayCaller);
        }

        BrandAdapter.Control current = app.widgets == null ? null : control(slot.action());
        if (!isControlUsable(current)) {
            app.note("手机已解锁 · 待确认",
                    "未找到可点击的官方按钮，请在" + slot.appName() + "中核对「" + slot.actionLabel() + "」", true);
            return false;
        }
        BrandAdapter.Target currentTarget = current.target();
        if (LockedActionQueue.isTargetDirectionAlreadySatisfied(
                slot.expectedDirection(), currentTarget.direction(), current.statelessTap())) {
            String skipTitle = LockedActionQueue.receiptTitle(
                    LockedActionQueue.ReceiptStage.SKIPPED_ALREADY_AT_TARGET,
                    slot.appName(), slot.actionLabel(), "");
            postLockedReceiptStageNotice(
                    LockedActionQueue.ReceiptStage.SKIPPED_ALREADY_AT_TARGET,
                    slot.appName(), slot.actionLabel(), "", null, 5_000L);
            if (meta != null && meta.voice() != null) {
                app.reportMiHomeControl(meta.voice().title(), ControlStage.READ_BACK, skipTitle);
            } else {
                app.setResult(skipTitle);
            }
            return false;
        }

        LegacyEntry resumedEntry = meta == null ? LegacyEntry.WEAR : meta.entry();
        LynkConfirmation resumedExpected = inCardConfirmation(slot.action(), currentTarget);
        LegacyLynkConfirmation.Attempt resumedAttempt =
                shouldPrepareInCardConfirmation(app.brand, resumedEntry, resumedExpected)
                        ? legacyLynk.prepare(currentTarget, resumedExpected, app::isArmed)
                        : null;
        VehicleStatus preResumeReading = app.widgets.read();
        Dispatch resumedDispatch = new Dispatch(
                currentTarget.cardId(),
                currentTarget.revision(),
                System.currentTimeMillis(),
                slot.action(),
                currentTarget.slot(),
                currentTarget.key(),
                resumedAttempt,
                meta == null ? null : meta.voice(),
                meta == null ? null : meta.phoneLockDirection(),
                currentTarget.direction(),
                resumedEntry,
                true,
                true,
                preResumeReading.motion(),
                app.activeVehicleId(),
                preResumeReading.updatedAt());

        boolean clicked = false;
        ForegroundLaunchPolicy.ClickTargetKind clickKind = ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT;
        try {
            clicked = app.widgets.clickAuthorizedControl(slot.action(), currentTarget, false, true);
            if (clicked && app.widgets != null) {
                clickKind = app.widgets.lastClickTargetKind();
            }
        } catch (RuntimeException ignored) {
        }

        if (!clicked) {
            app.note("手机已解锁 · 待确认",
                    "未找到可点击的官方按钮，请在" + slot.appName() + "中核对「" + slot.actionLabel() + "」", true);
            return false;
        }

        lockedQueue.markDispatched(slot.id());
        if (activeWearLockedQueueSlotId == slot.id()) {
            activeWearLockedQueueToken = "";
        }
        if (meta != null && meta.voice() != null) {
            app.reportMiHomeControl(meta.voice().title(), ControlStage.DISPATCHED,
                    "已解锁并转交" + slot.appName());
        }

        if (slot.action() == CarAction.LOCK || slot.action() == CarAction.UNLOCK
                || slot.action() == CarAction.LYNK_UNLOCK || currentTarget.isLynkLock()) {
            ControlDirection resolved = resolveLockOrUnlockDirection(
                    slot.action(),
                    resumedDispatch.phoneLockDirection(),
                    currentTarget.direction(),
                    app.genericKey.lockMode());
            if (resolved == ControlDirection.LOCK || resolved == ControlDirection.UNLOCK) {
                ledger.recordEffectiveLockDispatch(
                        resumedDispatch.cardId(),
                        resumedDispatch.widgetRevision(),
                        resumedDispatch.initialDetail(),
                        resumedDispatch.dispatchedWall(),
                        resolved);
                if (resumedDispatch.entry() != LegacyEntry.PROXIMITY
                        && resumedDispatch.entry() != LegacyEntry.LYNK_PROXIMITY
                        && resumedDispatch.entry() != LegacyEntry.GENERIC_PROXIMITY) {
                    ledger.recordManualLockDirection(resolved);
                }
            }
        }

        if (!app.brand.requiresSecondTap(slot.action(), slot.expectedDirection())) {
            String fn = (meta != null && meta.function() != null && !meta.function().isEmpty())
                    ? meta.function() : slot.action().id;
            boolean excl = meta == null || meta.exclusive();
            observeControl(resumedDispatch, fn, excl, true);
        }
        boolean officialConfirm = ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                slot.brandId(), slot.action(), slot.expectedDirection());
        postLockedReceiptStageNotice(
                officialConfirm
                        ? LockedActionQueue.ReceiptStage.HANDED_OFF_PENDING_VERIFY
                        : LockedActionQueue.ReceiptStage.HANDED_OFF,
                slot.appName(), slot.actionLabel(), "", launchIntent, CONTROL_WAIT_MS + 3_000L);

        if (clickKind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY) {
            app.note("手机已解锁 · 已单次转交车控",
                    officialConfirm
                            ? "已通过官方小组件打开" + slot.appName() + "确认弹窗，请在屏幕点击确认以执行「" + slot.actionLabel() + "」"
                            : "已通过官方小组件打开" + slot.appName() + "执行「" + slot.actionLabel() + "」，正在核对车况回传", false);
            return false;
        }
        if (clickKind == ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN) {
            app.note("手机已解锁 · 已触发官方小组件",
                    ForegroundLaunchPolicy.unknownClickTargetNote(slot.appName()), false);
            return false;
        }
        return launchOfficialAppAfterResume(slot, launchIntent, relayCaller);
    }

    private boolean launchOfficialAppAfterResume(
            LockedActionQueue.QueuedContinuation slot, Intent launchIntent, Activity relayCaller) {
        main.postDelayed(() -> {
            try {
                if (launchIntent == null) return;
                boolean liveRelay = relayCaller != null && !relayCaller.isFinishing() && !relayCaller.isDestroyed();
                boolean appVisible = app.phoneVisible();
                boolean overlayGranted = ForegroundLaunchPolicy.canDrawOverlays(app);
                boolean launchThrew = false;
                try {
                    if (liveRelay) {
                        relayCaller.startActivity(launchIntent);
                        relayCaller.overridePendingTransition(0, 0);
                    } else {
                        app.startActivity(launchIntent, ForegroundLaunchPolicy.backgroundActivityLaunchOptions());
                    }
                } catch (RuntimeException blocked) {
                    launchThrew = true;
                    Log.w(TAG, "queued unlock official app launch rejected: " + blocked.getMessage());
                }
                if (ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                        liveRelay, appVisible, overlayGranted, launchThrew)) {
                    String safeName = (slot.appName() == null || slot.appName().isEmpty()) ? "官方 App" : slot.appName();
                    app.appendEvent("需开启悬浮窗以自动拉起" + safeName,
                            "请在「授权确认」开启悬浮窗及后台弹出界面权限；本次可点通知横幅打开" + safeName, true);
                    postForegroundLaunchFallbackNotice(launchIntent, safeName, slot.action());
                } else {
                    app.note("手机已解锁 · 自动续发车控",
                            "已自动拉起" + slot.appName() + "完成「" + slot.actionLabel() + "」，等待小组件回读", false);
                }
            } finally {
                if (relayCaller != null && !relayCaller.isFinishing() && !relayCaller.isDestroyed()) {
                    relayCaller.finish();
                    relayCaller.overridePendingTransition(0, 0);
                }
            }
        }, ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS);
        return relayCaller != null;
    }

    private void cancelLockedContinuationSlot(long expectedSlotId, boolean logUserCancel) {
        LockedActionQueue.QueuedContinuation cleared = expectedSlotId > 0L
                ? lockedQueue.cancelIfMatches(expectedSlotId)
                : lockedQueue.clear();
        if (cleared == null) {
            if (lockedQueue.peek(SystemClock.elapsedRealtime()) == null) {
                unregisterLockedQueueReceiverAndDismissNotice();
            }
            return;
        }
        if (activeWearLockedQueueSlotId == cleared.id()) {
            activeWearLockedQueueToken = "";
        }
        QueuedObserveMeta meta = (queuedObserveSlotId == cleared.id()) ? queuedObserveMeta : null;
        clearQueuedObserveMeta(cleared.id());
        unregisterLockedQueueReceiverAndDismissNotice();
        if (meta != null && meta.voice() != null) {
            app.reportMiHomeControl(meta.voice().title(), ControlStage.CANCELLED, "车主已取消锁屏待续发");
        }
        if (logUserCancel) {
            app.note("已取消锁屏待续发车控", cleared.appName() + " · " + cleared.actionLabel(), false);
        }
    }

    private void clearLockedContinuationQueue(boolean logUserCancel) {
        cancelLockedContinuationSlot(0L, logUserCancel);
    }

    private void unregisterLockedQueueReceiverAndDismissNotice() {
        if (lockedQueueReceiver != null) {
            try {
                app.unregisterReceiver(lockedQueueReceiver);
            } catch (RuntimeException ignored) {
            }
            lockedQueueReceiver = null;
        }
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.cancel(LOCKED_QUEUE_NOTICE);
        }
    }

    private static Notification.Action buildLockedQueueNoticeAction(
            String title, PendingIntent pendingIntent, boolean requireAuthentication) {
        Notification.Action.Builder builder = new Notification.Action.Builder(null, title, pendingIntent);
        if (requireAuthentication && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            builder.setAuthenticationRequired(true);
        }
        return builder.build();
    }

    private PendingIntent buildRelayActivityPendingIntent(
            long slotId, String mode, boolean explicitTap, int requestCodeOffset) {
        Intent relay = new Intent(app, LockscreenRelayActivity.class)
                .setData(android.net.Uri.parse("pcc://locked-relay/" + mode + "/" + slotId))
                .putExtra(LockscreenRelayActivity.EXTRA_RELAY_MODE, mode)
                .putExtra(LockscreenRelayActivity.EXTRA_SLOT_ID, slotId)
                .putExtra(LockscreenRelayActivity.EXTRA_EXPLICIT_NOTICE_TAP, explicitTap)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        Bundle creatorBalOptions = ForegroundLaunchPolicy.pendingIntentCreatorBackgroundActivityLaunchOptions();
        return PendingIntent.getActivity(
                app,
                LOCKED_QUEUE_NOTICE + requestCodeOffset,
                relay,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                creatorBalOptions);
    }

    private PendingIntent buildCancelSlotBroadcastPendingIntent(long slotId) {
        Intent cancelIntent = new Intent(LockedActionQueue.ACTION_CANCEL_QUEUED)
                .setData(android.net.Uri.parse("pcc://locked-cancel/" + slotId))
                .setPackage(app.getPackageName())
                .putExtra(LockedActionQueue.EXTRA_SLOT_ID, slotId);
        return PendingIntent.getBroadcast(
                app,
                LOCKED_QUEUE_NOTICE + 100,
                cancelIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void postLockedContinuationNotice(LockedActionQueue.QueuedContinuation slot, Intent launchIntent) {
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new NotificationChannel(
                    FOREGROUND_LAUNCH_CHANNEL, "车控前台跳转", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent unlockAndContinue = buildRelayActivityPendingIntent(
                    slot.id(), LockscreenRelayActivity.MODE_RELAY_UNLOCK, true, 102);
            PendingIntent cancelPending = buildCancelSlotBroadcastPendingIntent(slot.id());
            String bodyText = LockedActionQueue.notificationBody(
                    slot.appName(), slot.riskTier(), slot.highRiskMode(), slot.canDisableInAuthSettings());
            Notification.Builder builder = new Notification.Builder(app, FOREGROUND_LAUNCH_CHANNEL)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(LockedActionQueue.notificationTitle(slot))
                    .setContentText(bodyText)
                    .setStyle(new Notification.BigTextStyle().bigText(bodyText))
                    .setContentIntent(unlockAndContinue)
                    .addAction(buildLockedQueueNoticeAction("解锁并继续", unlockAndContinue, true))
                    .addAction(buildLockedQueueNoticeAction("取消续发", cancelPending, false))
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setTimeoutAfter(slot.riskTier().ttlMs);
            manager.notify(LOCKED_QUEUE_NOTICE, builder.build());
        } catch (RuntimeException failed) {
            Log.w(TAG, "locked continuation notice failed: " + failed.getMessage());
        }
    }

    private boolean postPostUnlockConfirmNotice(LockedActionQueue.QueuedContinuation slot, Intent launchIntent) {
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return false;
            manager.createNotificationChannel(new NotificationChannel(
                    FOREGROUND_LAUNCH_CHANNEL, "车控前台跳转", NotificationManager.IMPORTANCE_HIGH));
            // Direct PendingIntent.getActivity into LockscreenRelayActivity avoids Android 12+
            // Notification Trampoline BAL blocks and consumes slot.id() strictly once.
            PendingIntent confirmPending = buildRelayActivityPendingIntent(
                    slot.id(), LockscreenRelayActivity.MODE_CONFIRM_POST_UNLOCK, true, 101);
            PendingIntent cancelPending = buildCancelSlotBroadcastPendingIntent(slot.id());
            String confirmBodyText = LockedActionQueue.postUnlockConfirmBody(slot);
            String title = LockedActionQueue.postUnlockConfirmTitle(slot, app.vehicleName());
            long timeoutMs = Math.max(3_000L, slot.remainingMillis(SystemClock.elapsedRealtime()));
            Notification.Builder builder = new Notification.Builder(app, FOREGROUND_LAUNCH_CHANNEL)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(title)
                    .setContentText(confirmBodyText)
                    .setStyle(new Notification.BigTextStyle().bigText(confirmBodyText))
                    .setContentIntent(confirmPending)
                    .addAction(buildLockedQueueNoticeAction("确认执行", confirmPending, true))
                    .addAction(buildLockedQueueNoticeAction("取消", cancelPending, false))
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setTimeoutAfter(timeoutMs);
            manager.notify(LOCKED_QUEUE_NOTICE, builder.build());
            return true;
        } catch (RuntimeException failed) {
            Log.w(TAG, "post-unlock confirm notice failed: " + failed.getMessage());
            return false;
        }
    }

    private void postLockedReceiptStageNotice(LockedActionQueue.ReceiptStage stage,
                                              String appName,
                                              String actionLabel,
                                              String detail,
                                              Intent launchIntent,
                                              long timeoutMs) {
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new NotificationChannel(
                    FOREGROUND_LAUNCH_CHANNEL, "车控前台跳转", NotificationManager.IMPORTANCE_DEFAULT));
            Notification.Builder builder = new Notification.Builder(app, FOREGROUND_LAUNCH_CHANNEL)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(LockedActionQueue.receiptTitle(stage, appName, actionLabel, detail))
                    .setContentText(LockedActionQueue.receiptBody(stage, appName, detail))
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setTimeoutAfter(Math.max(3_000L, timeoutMs));
            if (launchIntent != null) {
                Bundle creatorBalOptions = ForegroundLaunchPolicy.pendingIntentCreatorBackgroundActivityLaunchOptions();
                PendingIntent openOfficial = PendingIntent.getActivity(
                        app,
                        FOREGROUND_LAUNCH_NOTICE,
                        launchIntent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                        creatorBalOptions);
                builder.setContentIntent(openOfficial);
            }
            manager.notify(FOREGROUND_LAUNCH_NOTICE, builder.build());
        } catch (RuntimeException failed) {
            Log.w(TAG, "locked receipt stage notice failed: " + failed.getMessage());
        }
    }

    private void postForegroundLaunchFallbackNotice(Intent launchIntent, String appName, CarAction action) {
        if (launchIntent == null) return;
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new NotificationChannel(
                    FOREGROUND_LAUNCH_CHANNEL, "车控前台跳转", NotificationManager.IMPORTANCE_HIGH));
            Bundle creatorBalOptions = ForegroundLaunchPolicy.pendingIntentCreatorBackgroundActivityLaunchOptions();
            PendingIntent openOfficial = PendingIntent.getActivity(
                    app,
                    FOREGROUND_LAUNCH_NOTICE,
                    launchIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                    creatorBalOptions);
            String actionLabel = resolvedLockscreenActionLabel(action, null);
            manager.notify(FOREGROUND_LAUNCH_NOTICE, new Notification.Builder(app, FOREGROUND_LAUNCH_CHANNEL)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle("点此打开" + appName + "完成「" + actionLabel + "」")
                    .setContentText("指令已送达小组件；授予悬浮窗与后台弹出界面权限后可全自动拉起")
                    .setContentIntent(openOfficial)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setTimeoutAfter(25_000L)
                    .build());
        } catch (RuntimeException failed) {
            Log.w(TAG, "foreground fallback notice failed: " + failed.getMessage());
        }
    }

    void onLockscreenRelayUnlocked() {
        onUserUnlockedForQueuedAction(null, 0L, false);
    }

    boolean onLockscreenRelayUnlocked(Activity relayCaller) {
        return onUserUnlockedForQueuedAction(relayCaller, 0L, false);
    }

    boolean onLockscreenRelayUnlocked(Activity relayCaller, long slotId, boolean explicitNoticeTap) {
        return onUserUnlockedForQueuedAction(relayCaller, slotId, explicitNoticeTap);
    }

    void onLockscreenRelayUserCancelled(long slotId, String reason) {
        LockedActionQueue.QueuedContinuation cancelled = lockedQueue.onRelayInterrupted(
                LockedActionQueue.RelayInterruption.USER_CANCELLED, slotId, SystemClock.elapsedRealtime());
        if (cancelled != null) {
            if (activeWearLockedQueueSlotId == cancelled.id()) {
                activeWearLockedQueueToken = "";
            }
            QueuedObserveMeta meta = (queuedObserveSlotId == cancelled.id()) ? queuedObserveMeta : null;
            clearQueuedObserveMeta(cancelled.id());
            unregisterLockedQueueReceiverAndDismissNotice();
            if (meta != null && meta.voice() != null) {
                app.reportMiHomeControl(meta.voice().title(), ControlStage.CANCELLED, "车主已取消锁屏解锁");
            }
            app.note("已取消锁屏车控续发",
                    (reason == null ? "车主已取消锁屏解锁" : reason)
                            + "，已作废「" + cancelled.actionLabel() + "」",
                    false);
        }
    }

    void onLockscreenRelaySystemBlocked(long slotId, String reason) {
        LockedActionQueue.QueuedContinuation remaining = lockedQueue.onRelayInterrupted(
                LockedActionQueue.RelayInterruption.SYSTEM_BLOCKED, slotId, SystemClock.elapsedRealtime());
        String note = remaining != null && remaining.explicitContinueRequired()
                ? "系统拦截自动拉起解锁，有效期内请点锁屏通知「解锁并继续」确认执行"
                : (reason == null ? "系统暂不允许自动拉起解锁界面，可点锁屏通知续发" : reason);
        app.note("自动解锁中继受系统限制", note, false);
    }

    void onLockscreenRelayCancelled(String reason) {
        onLockscreenRelayUserCancelled(0L, reason);
    }

    void onLockscreenRelayTimeout() {
        onLockscreenRelayTimeout(0L);
    }

    void onLockscreenRelayTimeout(long slotId) {
        LockedActionQueue.QueuedContinuation remaining = lockedQueue.onRelayInterrupted(
                LockedActionQueue.RelayInterruption.RELAY_TIMEOUT, slotId, SystemClock.elapsedRealtime());
        String detail = remaining != null && remaining.explicitContinueRequired()
                ? "12 秒内未完成解锁；敏感操作需点击通知「解锁并继续」或解锁后确认，普通解锁不会自动执行"
                : "12 秒内未完成解锁，有效期内手动解锁或点通知仍可续发";
        app.note("自动解锁中继超时", detail, false);
    }

    private void tryLaunchLockscreenRelay(long slotId) {
        try {
            Intent relay = new Intent(app, LockscreenRelayActivity.class)
                    .putExtra(LockscreenRelayActivity.EXTRA_RELAY_MODE, LockscreenRelayActivity.MODE_RELAY_UNLOCK)
                    .putExtra(LockscreenRelayActivity.EXTRA_SLOT_ID, slotId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            app.startActivity(relay, ForegroundLaunchPolicy.backgroundActivityLaunchOptions());
        } catch (RuntimeException blocked) {
            Log.w(TAG, "lockscreen relay launch blocked: " + blocked.getMessage());
            lockedQueue.onRelayInterrupted(
                    LockedActionQueue.RelayInterruption.SYSTEM_BLOCKED, slotId, SystemClock.elapsedRealtime());
        }
    }

    private PowerManager.WakeLock acquireForegroundWakeLock() {
        PowerManager power = app.getSystemService(PowerManager.class);
        if (power == null) return null;
        try {
            PowerManager.WakeLock lock = power.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PocketCar:ForegroundLaunchCpu");
            lock.setReferenceCounted(false);
            lock.acquire(ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS);
            return lock;
        } catch (RuntimeException denied) {
            Log.w(TAG, "foreground launch wake lock denied: " + denied.getMessage());
            return null;
        }
    }

    private PowerManager.WakeLock acquireBackgroundControlCpuWakeLock() {
        PowerManager power = app.getSystemService(PowerManager.class);
        if (power == null) return null;
        try {
            PowerManager.WakeLock lock = power.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PocketCar:BackgroundControlCpu");
            lock.setReferenceCounted(false);
            lock.acquire(CONTROL_WAIT_MS);
            return lock;
        } catch (RuntimeException denied) {
            Log.w(TAG, "background control cpu wake lock denied: " + denied.getMessage());
            return null;
        }
    }

    private void scheduleReleaseWakeLock(PowerManager.WakeLock lock) {
        main.postDelayed(() -> releaseWakeLockQuietly(lock), ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS);
    }

    private static void releaseWakeLockQuietly(PowerManager.WakeLock lock) {
        try {
            if (lock.isHeld()) lock.release();
        } catch (RuntimeException ignored) {
            // Already released or timed out by system.
        }
    }

    private boolean canDispatchLynkWidget(AuthorizedTarget authorized) {
        if (authorized == null
                || !hasValidAuthorizedTargetParts(authorized.entry(), authorized.action(), authorized.target())
                || authorized.proximityDirection() == null) {
            return false;
        }
        var run = app.lynkKey.run();
        if (run == null || !app.lynkKey.current(run) || !run.enabled(authorized.proximityDirection())
                || !(app.widgets instanceof LynkWidgets widgets)) {
            return false;
        }
        boolean connected = app.lynkKey.connectedForControl(run)
                || (authorized.allowDisconnectLock() && authorized.proximityDirection() == ControlDirection.LOCK
                        && app.lynkKey.readyForDisconnectLock(run));
        if (!connected) return false;
        ControlDirection staleDirection = authorized.allowStaleLock() ? authorized.proximityDirection() : null;
        var check = widgets.checkAutomaticLock(System.currentTimeMillis(), staleDirection,
                authorized.allowStaleLock() && authorized.proximityDirection() == ControlDirection.UNLOCK);
        if (check == null) return false;
        return matchesDispatchedProximityWidgetTarget(
                authorized.action(),
                authorized.target(),
                authorized.proximityDirection(),
                authorized.allowStaleLock(),
                false,
                check.action(),
                check.target(),
                check.direction());
    }

    private boolean canDispatchGenericWidget(AuthorizedTarget authorized) {
        if (authorized == null
                || !hasValidAuthorizedTargetParts(authorized.entry(), authorized.action(), authorized.target())
                || authorized.proximityDirection() == null) {
            return false;
        }
        var run = app.genericKey.run();
        if (run == null || !app.genericKey.current(run) || !run.enabled(authorized.proximityDirection())
                || app.genericKey.blockedByForegroundLaunch()
                || app.widgets == null) {
            return false;
        }
        ControlDirection staleDirection = authorized.allowStaleLock() ? authorized.proximityDirection() : null;
        var check = app.widgets.checkGenericAutomaticLock(System.currentTimeMillis(),
                authorized.proximityDirection(), staleDirection,
                authorized.allowStaleLock() && authorized.proximityDirection() == ControlDirection.UNLOCK);
        if (check == null) return false;
        return matchesDispatchedProximityWidgetTarget(
                authorized.action(),
                authorized.target(),
                authorized.proximityDirection(),
                authorized.allowStaleLock(),
                check.separateButtons(),
                check.action(),
                check.target(),
                check.direction());
    }

    private long beginControlMicroTrace(Dispatch dispatch, boolean clicked) {
        if (app == null || app.diagnosticProbes == null || dispatch == null) return 0L;
        boolean interactive = app.widgets != null && app.widgets.isScreenInteractive();
        boolean locked = app.widgets != null && app.widgets.isKeyguardLocked();
        long preUpdatedAt = app.widgets == null ? 0L : app.widgets.read().updatedAt();
        String preSlotState = currentSlotStateFor(dispatch.action());
        if (!clicked) {
            app.diagnosticProbes.controlTraces().recordImmediateBlocked(
                    dispatch.dispatchedWall(),
                    dispatch.entry() == null ? "" : dispatch.entry().name(),
                    dispatch.action() == null ? "" : dispatch.action().id,
                    dispatch.slot(),
                    dispatch.foregroundLaunch(),
                    interactive,
                    locked,
                    "PendingIntent 派发异常");
            return 0L;
        }
        return app.diagnosticProbes.controlTraces().beginTrace(
                dispatch.dispatchedWall(),
                dispatch.entry() == null ? "" : dispatch.entry().name(),
                dispatch.action() == null ? "" : dispatch.action().id,
                dispatch.slot(),
                dispatch.foregroundLaunch(),
                interactive,
                locked,
                dispatch.widgetRevision(),
                preUpdatedAt,
                dispatch.initialDetail(),
                preSlotState);
    }

    private void recordImmediateBlockedMicroTrace(LegacyEntry entry,
                                                  CarAction action,
                                                  String slot,
                                                  boolean foregroundLaunch,
                                                  String reason) {
        if (app == null || app.diagnosticProbes == null) return;
        boolean interactive = app.widgets != null && app.widgets.isScreenInteractive();
        boolean locked = app.widgets != null && app.widgets.isKeyguardLocked();
        app.diagnosticProbes.controlTraces().recordImmediateBlocked(
                System.currentTimeMillis(),
                entry == null ? "" : entry.name(),
                action == null ? "" : action.id,
                slot,
                foregroundLaunch,
                interactive,
                locked,
                reason);
    }

    static FeedbackDiagnosticProbes.ControlTraceOutcome resolveControlMicroTraceOutcome(
            String observedOfficialFailure,
            boolean confirming,
            boolean widgetUpdated,
            boolean timedOut,
            ReadBackVerdict readBackVerdict,
            long preOfficialUpdatedAtMs,
            long postOfficialUpdatedAtMs) {
        if (observedOfficialFailure != null && !observedOfficialFailure.isEmpty()) {
            return FeedbackDiagnosticProbes.ControlTraceOutcome.OFFICIAL_FAILURE;
        }
        if (confirming) {
            return FeedbackDiagnosticProbes.ControlTraceOutcome.CONFIRM_OVERLAY;
        }
        boolean officialTimestampAdvanced = preOfficialUpdatedAtMs > 0L
                && postOfficialUpdatedAtMs > preOfficialUpdatedAtMs;
        if ((widgetUpdated && !timedOut)
                || readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE
                || readBackVerdict == ReadBackVerdict.REFRESHED_PENDING_VERIFY
                || officialTimestampAdvanced) {
            return FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED;
        }
        if (timedOut) {
            return FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME;
        }
        return FeedbackDiagnosticProbes.ControlTraceOutcome.CANCELLED;
    }

    static String resolveControlMicroTraceNote(
            FeedbackDiagnosticProbes.ControlTraceOutcome outcome,
            boolean timedOut,
            ReadBackVerdict readBackVerdict,
            long preRev,
            long postRev,
            long preOfficialUpdatedAtMs,
            long postOfficialUpdatedAtMs) {
        boolean officialTimestampAdvanced = preOfficialUpdatedAtMs > 0L
                && postOfficialUpdatedAtMs > preOfficialUpdatedAtMs;
        if (outcome == FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED
                && timedOut
                && readBackVerdict != ReadBackVerdict.VERIFIED_TARGET_STATE) {
            return "官方卡片无锁态文本翻转，已回刷待核状态";
        }
        if (outcome == FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME
                && postRev > preRev
                && !officialTimestampAdvanced) {
            return "官方卡片已重绘回帧，异步车况时间戳尚未推进";
        }
        return "";
    }

    private void completeControlMicroTrace(PendingControl pending,
                                           boolean confirming,
                                           boolean widgetUpdated,
                                           boolean timedOut) {
        if (app == null || app.diagnosticProbes == null || pending == null || pending.diagTraceId <= 0L) return;
        long preRev = pending.dispatch.widgetRevision();
        long postRev = app.widgets == null ? preRev : app.widgets.primaryRevision();
        VehicleStatus postReading = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
        long postUpdatedAt = postReading.updatedAt();
        FeedbackDiagnosticProbes.ControlTraceOutcome outcome = resolveControlMicroTraceOutcome(
                pending.observedOfficialFailure,
                confirming,
                widgetUpdated,
                timedOut,
                pending.readBackVerdict,
                pending.preOfficialUpdatedAtMs,
                postUpdatedAt);
        String traceNote = resolveControlMicroTraceNote(
                outcome,
                timedOut,
                pending.readBackVerdict,
                preRev,
                postRev,
                pending.preOfficialUpdatedAtMs,
                postUpdatedAt);
        if (outcome == FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME
                && postRev <= preRev
                && app.widgets != null) {
            OfficialWidgetWakePolicy.PackageRuntimeState pkgState = app.widgets.inspectOfficialPackageState();
            String dormantTag = OfficialWidgetWakePolicy.formatControlNoFrameDiagNote(pkgState);
            traceNote = traceNote.isEmpty() ? dormantTag : (traceNote + " · " + dormantTag);
        }
        LegacyEntry traceEntry = pending.dispatch.entry();
        if (traceEntry == LegacyEntry.GENERIC_PROXIMITY
                || traceEntry == LegacyEntry.PROXIMITY
                || traceEntry == LegacyEntry.LYNK_PROXIMITY) {
            String diagEngine;
            long diagSession;
            if (traceEntry == LegacyEntry.GENERIC_PROXIMITY) {
                diagEngine = "GENERIC_KEY";
                diagSession = pending.genericRun != null
                        ? pending.genericRun.id()
                        : (app.genericKey != null && app.genericKey.run() != null ? app.genericKey.run().id() : 0L);
            } else if (traceEntry == LegacyEntry.LYNK_PROXIMITY) {
                diagEngine = "LYNK_KEY";
                diagSession = pending.lynkRun != null
                        ? pending.lynkRun.id()
                        : (app.lynkKey != null && app.lynkKey.run() != null ? app.lynkKey.run().id() : 0L);
            } else {
                diagEngine = "GALAXY_KEY";
                diagSession = pending.galaxySession > 0L
                        ? pending.galaxySession
                        : (app.loadedCarKey() != null ? app.loadedCarKey().sessionId() : 0L);
            }
            String wakeTag = app.diagnosticProbes.bleLifecycleRing()
                    .describeRecentWakeCorrelation(diagEngine, diagSession, pending.dispatch.dispatchedWall());
            if (!wakeTag.isEmpty()) {
                traceNote = traceNote.isEmpty() ? wakeTag : (traceNote + " · " + wakeTag);
            }
        }
        String postSlotState = currentSlotStateFor(pending.dispatch.action());
        app.diagnosticProbes.controlTraces().finishTrace(
                pending.diagTraceId,
                System.currentTimeMillis(),
                outcome,
                postRev,
                postUpdatedAt,
                postReading.motion(),
                postSlotState,
                pending.observedOfficialFailure,
                traceNote);
    }

    static String classifySlotState(BrandAdapter.Control ctrl) {
        if (ctrl == null) return "unmapped";
        if (ctrl.slotState() != null && !ctrl.slotState().isEmpty()) return ctrl.slotState();
        return ctrl.blockedReason().isEmpty() ? "ready" : "blocked";
    }

    private String currentSlotStateFor(CarAction action) {
        if (app == null || app.widgets == null || action == null) return "";
        try {
            return classifySlotState(app.widgets.resolve().get(action));
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private void observeControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked) {
        observeControl(dispatch, function, exclusive, clicked, null);
    }

    private void observeControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked,
                                JumpRelayActivity relay) {
        if (dispatch.entry() == LegacyEntry.LYNK_PROXIMITY) lastLynkAutoDispatch = dispatch;
        if (dispatch.entry() == LegacyEntry.GENERIC_PROXIMITY) lastGenericAutoDispatch = dispatch;
        if (clicked && (dispatch.entry() == LegacyEntry.PROXIMITY || dispatch.entry() == LegacyEntry.LYNK_PROXIMITY
                || dispatch.entry() == LegacyEntry.GENERIC_PROXIMITY)) {
            app.keyJourneys.sent(dispatch.vehicleId(), dispatch.phoneLockDirection(), dispatch.dispatchedWall());
        }
        PendingControl pending = new PendingControl(dispatch, function, exclusive, clicked);
        if (relay != null) pending.jumpGeneration = jump.generation();
        inFlight.add(function, pending, exclusive);
        publishRelayBusy();
        main.postDelayed(pending.timeout, controlWaitMs(dispatch));
    }

    private static long controlWaitMs(Dispatch dispatch) {
        return dispatch.entry() == LegacyEntry.LYNK_PROXIMITY
                || dispatch.entry() == LegacyEntry.GENERIC_PROXIMITY
                ? LYNK_PROXIMITY_WAIT_MS : CONTROL_WAIT_MS;
    }

    static boolean supportsAutoInCardConfirmation(BrandConfig brand) {
        return brand == BrandConfig.LYNKCO
                || brand == BrandConfig.GALAXY
                || brand == BrandConfig.GEELY;
    }

    static boolean shouldPrepareInCardConfirmation(
            BrandConfig brand,
            LegacyEntry entry,
            LynkConfirmation expected) {
        if (!supportsAutoInCardConfirmation(brand)) return false;
        if (entry == LegacyEntry.PROXIMITY
                || entry == LegacyEntry.PHONE_KEY
                || entry == LegacyEntry.GENERIC_PROXIMITY) {
            return false;
        }
        return brand == BrandConfig.LYNKCO || expected != null;
    }

    static boolean shouldKeepObservationAfterAutoConfirm(LegacyEntry entry) {
        return entry == LegacyEntry.LYNK_PROXIMITY
                || entry == LegacyEntry.QUICK_ISLAND
                || entry == LegacyEntry.PHONE_WIDGET;
    }

    static long postAutoConfirmWaitMs(LegacyEntry entry) {
        return entry == LegacyEntry.LYNK_PROXIMITY || entry == LegacyEntry.QUICK_ISLAND
                ? LYNK_PROXIMITY_WAIT_MS
                : CONTROL_WAIT_MS;
    }

    private LynkConfirmation lynkConfirmation(BrandAdapter.Target target) {
        if (app.brand != BrandConfig.LYNKCO || !app.widgets.hasValidReading(target.cardId())) return null;
        return lynkConfirmationForTarget(target);
    }

    private LynkConfirmation inCardConfirmation(CarAction action, BrandAdapter.Target target) {
        boolean validReading = target != null && app.widgets != null && app.widgets.hasValidReading(target.cardId());
        return inCardConfirmationForBrand(app.brand, validReading, action, target);
    }

    static LynkConfirmation inCardConfirmationForBrand(
            BrandConfig brand,
            boolean hasValidReading,
            CarAction action,
            BrandAdapter.Target target) {
        if (brand == null || target == null) return null;
        if (brand == BrandConfig.LYNKCO) {
            return hasValidReading ? lynkConfirmationForTarget(target) : null;
        }
        if (brand == BrandConfig.GALAXY || brand == BrandConfig.GEELY) {
            return LynkConfirmation.forCarAction(action, target.direction());
        }
        return null;
    }

    private LynkConfirmation inCardVoiceConfirmation(
            CarAction action,
            BrandAdapter.Target target,
            LynkConfirmation requestedToggle) {
        boolean validReading = target != null && app.widgets != null && app.widgets.hasValidReading(target.cardId());
        return inCardVoiceConfirmationForBrand(app.brand, validReading, action, target, requestedToggle);
    }

    static LynkConfirmation inCardVoiceConfirmationForBrand(
            BrandConfig brand,
            boolean hasValidReading,
            CarAction action,
            BrandAdapter.Target target,
            LynkConfirmation requestedToggle) {
        if (brand == null || target == null) return null;
        if (brand == BrandConfig.LYNKCO) {
            return hasValidReading ? expectedLynkVoiceConfirmation(target, requestedToggle) : null;
        }
        if (brand == BrandConfig.GALAXY || brand == BrandConfig.GEELY) {
            if (requestedToggle != null && requestedToggle.requiredDirection() != null) {
                return requestedToggle;
            }
            return LynkConfirmation.forCarAction(action, target.direction());
        }
        return null;
    }

    static LynkConfirmation expectedLynkVoiceConfirmation(BrandAdapter.Target target, LynkConfirmation requestedToggle) {
        if (target == null) return null;
        if (requestedToggle != null && requestedToggle.requiredDirection() != null) {
            return requestedToggle;
        }
        return lynkConfirmationForTarget(target);
    }

    static LynkConfirmation lynkConfirmationForTarget(BrandAdapter.Target target) {
        if (target == null) return null;
        LynkConfirmation marked = LynkConfirmation.forMark(target.lockState(), target.direction());
        if (marked != null) return marked;
        if (target.isLynkLock()) {
            LynkConfirmation directional = LynkConfirmation.forLockDirection(target.direction());
            return directional != null ? directional : LynkConfirmation.LOCK_TOGGLE;
        }
        if (target.isLynkWindow()) {
            if (target.direction() == ControlDirection.CLOSE) return LynkConfirmation.CLOSE;
            if (target.direction() == ControlDirection.OPEN) {
                return "车窗微开".equals(target.lynkCategory()) ? LynkConfirmation.VENT : LynkConfirmation.OPEN;
            }
            return LynkConfirmation.WINDOW_TOGGLE;
        }
        if (target.isLynkTrunk()) return LynkConfirmation.forTrunkDirection(target.direction());
        if (target.isLynkClimate()) return LynkConfirmation.forClimateDirection(target.direction());
        if (target.isLynkEngine()) return LynkConfirmation.forEngineDirection(target.direction());
        if (target.isLynkSunroof()) return LynkConfirmation.forSunroofDirection(target.direction());
        if (target.isLynkSunshade()) return LynkConfirmation.SUNSHADE;
        if (target.isLynkHeat()) return LynkConfirmation.forHeatDirection(target.direction());
        if (target.isLynkCool()) return LynkConfirmation.forCoolDirection(target.direction());
        if (target.isLynkPurify()) return LynkConfirmation.forPurifyDirection(target.direction());
        if (target.isLynkDefrost()) return LynkConfirmation.forDefrostDirection(target.direction());
        if (target.isLynkSentry()) return LynkConfirmation.forSentryDirection(target.direction());
        if (target.isLynkChargePort()) return LynkConfirmation.CHARGE_PORT;
        return null;
    }

    private boolean replyIfControlPending(WearTransport.Session session, BandMessage request, BrandAdapter.Control control) {
        ControlPause pause = manualControlPause(request.action(), control);
        if (pause == ControlPause.NONE) return false;
        String note = pause.messageForBrand(app.brand);
        if ("execute".equals(request.type())) dispatchReply(session, request, pause.status, note);
        else app.reply(session, request, pause.status, note);
        return true;
    }

    void finishControlObservation() {
        cancelPendingDormantControlWake();
        cancelPendingProximityJump(null);
        for (PendingControl pending : inFlight.snapshot()) finishControlObservation(pending, false);
    }

    private void finishControlObservation(PendingControl pending, boolean widgetUpdated) {
        finishControlObservation(pending, widgetUpdated, false);
    }

    private void finishControlObservation(PendingControl pending, boolean widgetUpdated, boolean timedOut) {
        Dispatch finished = pending.dispatch;
        boolean confirming = app.widgets.hasOfficialConfirmation(finished.cardId());
        if (confirming && pending.confirmationSubmitted && !timedOut) return;
        if (confirming) confirmationCandidates(finished.cardId());
        if (!inFlight.remove(pending.function, pending)) return;
        publishRelayBusy();
        main.removeCallbacks(pending.timeout);
        String autoConfirmFallback = null;
        if (confirming
                && !pending.confirmationSubmitted
                && !pending.sharedConfirmation
                && pending.clicked
                && supportsAutoInCardConfirmation(app.brand)
                && finished.lynkAttempt() != null) {
            autoConfirmFallback = legacyLynk.submit(finished.cardId(), handledConfirmation, finished.lynkAttempt());
            if (autoConfirmFallback.isEmpty()) {
                VoiceObservation autoVoice = finished.voice();
                pending.receipt.finish(ControlReceipts.Stage.SUBMITTED);
                handledConfirmation = finished.cardId();
                publishRelayBusy();
                if (shouldKeepObservationAfterAutoConfirm(finished.entry())) {
                    pending.confirmationSubmitted = true;
                    inFlight.add(pending.function, pending, pending.exclusive);
                    publishRelayBusy();
                    main.postDelayed(pending.timeout, postAutoConfirmWaitMs(finished.entry()));
                }
                updateConfirmationNotice();
                String note = "已提交" + app.brand.name + "官方确认，等待车况回传";
                if (autoVoice == null) app.setResult(note);
                else app.reportMiHomeControl(autoVoice.title(), ControlStage.DISPATCHED, note);
                return;
            }
        }
        boolean postTargetOrCardStillLoading = false;
        if (!confirming && app != null && app.widgets != null) {
            Map<CarAction, BrandAdapter.Control> latestControls;
            try {
                latestControls = app.activeBrand().resolve();
            } catch (RuntimeException unavailable) {
                latestControls = Map.of();
            }
            BrandAdapter.Control latestTargetCtrl = latestControls.get(finished.action());
            postTargetOrCardStillLoading = app.widgets.isLoadingPrimaryCard()
                    || (latestTargetCtrl != null && "loading".equals(latestTargetCtrl.slotState()));
            if (pending.observedOfficialFailure.isEmpty()
                    && pending.unifiedVerdict != WidgetReadBackJudge.Verdict.TARGET_MATCHED) {
                VehicleStatus latestReading = app.widgets.read();
                WidgetReadBackJudge.Verdict finalVerdict = evaluateLiveFlightReadBack(
                        pending, latestControls, latestReading, app.activeVehicleId());
                if (finalVerdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE) {
                    String failText = WidgetReadBackJudge.extractNewOfficialFailure(
                            finished.initialDetail(), latestReading.motion());
                    pending.observedOfficialFailure = failText.isEmpty()
                            ? OFFICIAL_SLOT_BADGE_FAILURE_TEXT : failText;
                } else if (finalVerdict != WidgetReadBackJudge.Verdict.VEHICLE_MISMATCH) {
                    pending.applyUnifiedVerdict(finalVerdict);
                }
            }
        }
        boolean effectiveWidgetUpdated = widgetUpdated
                || pending.unifiedVerdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED
                || pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED
                || pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM;
        boolean effectiveTimedOut = timedOut
                && pending.unifiedVerdict != WidgetReadBackJudge.Verdict.TARGET_MATCHED
                && pending.unifiedVerdict != WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED;
        completeControlMicroTrace(pending, confirming, effectiveWidgetUpdated, effectiveTimedOut);
        if (pending.clicked && !confirming) {
            app.trip.result(finished.vehicleId(), finished.dispatchedWall(),
                    !effectiveTimedOut && pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE,
                    !pending.observedOfficialFailure.isEmpty(),
                    finished.phoneLockDirection() != null ? finished.phoneLockDirection() : finished.targetDirection());
        }
        if (!confirming || pending.confirmationSubmitted || pending.sharedConfirmation) {
            pending.receipt.finish(ControlReceipts.outcomeForVerdict(
                    confirming,
                    pending.confirmationSubmitted,
                    !pending.observedOfficialFailure.isEmpty(),
                    pending.unifiedVerdict,
                    effectiveWidgetUpdated,
                    effectiveTimedOut));
        }
        if (finished.entry() == LegacyEntry.PHONE_WIDGET && pending.clicked) {
            if (!pending.observedOfficialFailure.isEmpty()) {
                notifyRearObservationIfTracked(
                        finished.action(),
                        finished.vehicleId(),
                        XiaomiRearEnhancementPolicy.ExecutionStage.FAILED,
                        pending.observedOfficialFailure,
                        true);
            } else if (confirming && !pending.confirmationSubmitted) {
                notifyRearObservationIfTracked(
                        finished.action(),
                        finished.vehicleId(),
                        XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                        "请翻转手机确认",
                        true);
            } else if (!effectiveTimedOut
                    && (pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE
                            || pending.unifiedVerdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED
                            || pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED
                            || effectiveWidgetUpdated)) {
                notifyRearObservationIfTracked(
                        finished.action(),
                        finished.vehicleId(),
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                        "",
                        true);
            } else if (effectiveTimedOut) {
                notifyRearObservationIfTracked(
                        finished.action(),
                        finished.vehicleId(),
                        XiaomiRearEnhancementPolicy.ExecutionStage.TIMEOUT_UNVERIFIED,
                        "",
                        true);
            }
        }
        if (finished.entry() == LegacyEntry.PROXIMITY && pending.clicked && !confirming && widgetUpdated
                && pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE
                && pending.observedOfficialFailure.isEmpty() && !timedOut) {
            app.keyJourneys.confirmed(finished.vehicleId(), finished.phoneLockDirection(), finished.dispatchedWall());
        }
        if (pending.clicked && !finished.foregroundLaunch() && !confirming && app.widgets != null) {
            long observedPostRev = app.widgets.primaryRevision();
            if (observedPostRev > finished.widgetRevision()) {
                app.recordHealthyBackgroundControlOutcome(finished.action(), false);
            }
        }
        VoiceObservation voice = pending.clicked ? finished.voice() : null;
        if (confirming) {
            if (pending.confirmationSubmitted) {
                String prefix = finished.entry() == LegacyEntry.LYNK_PROXIMITY
                        ? "领克自动车锁"
                        : app.brand.name;
                app.setResult(prefix + " · 官方确认已提交，状态待核对");
                return;
            }
            if (pending.sharedConfirmation) {
                updateConfirmationNotice();
                app.changed();
                return;
            }
            if (autoConfirmFallback != null) {
                app.appendEvent(app.brand.name + "仍需手机确认", autoConfirmFallback, true);
            }
            String note = ControlPause.PHONE_CONFIRM.messageForBrand(app.brand);
            pending.receipt.finish(ControlReceipts.Stage.CONFIRM);
            if (voice == null) app.setResult(note);
            else app.reportMiHomeControl(voice.title(), ControlStage.CONFIRM, note);
        } else if (!pending.observedOfficialFailure.isEmpty()) {
            GenericKeyEligibility.LockMode lockMode = app.genericKey.lockMode();
            ControlDirection failedDir = resolveLockOrUnlockDirection(
                    finished.action(), finished.phoneLockDirection(), finished.targetDirection(), lockMode);
            if (failedDir == ControlDirection.LOCK || failedDir == ControlDirection.UNLOCK) {
                ledger.onOfficialLockControlFailure(finished.cardId(), finished.widgetRevision(), failedDir);
            }
            if (finished.entry() == LegacyEntry.GENERIC_PROXIMITY && genericObservationCurrent(pending)) {
                lastGenericSeparateDirection = null;
                nextGenericKeyActionAt = Math.max(nextGenericKeyActionAt, SystemClock.elapsedRealtime() + 5_000L);
                app.genericKey.notifyOfficialControlFailure(
                        pending.genericRun, failedDir, pending.observedOfficialFailure);
            } else if (finished.entry() != LegacyEntry.GENERIC_PROXIMITY
                    && failedDir != null
                    && ledger.nonProximityDispatchSeq() == pending.manualSequence + 1
                    && app.genericKey.run() != null) {
                app.genericKey.notifyOfficialControlFailure(
                        app.genericKey.run(), failedDir, pending.observedOfficialFailure);
            }
            String appName = externalCarApp();
            boolean restricted = VendorKeepAlive.isInstalledPackageBatteryRestricted(app, app.brand.packageName);
            boolean screenLockedOrOff = app.widgets != null
                    && (!app.widgets.isScreenInteractive() || app.widgets.isKeyguardLocked());
            boolean lockAttempt = failedDir == ControlDirection.LOCK;
            String hint = officialControlFailureHint(appName, restricted, screenLockedOrOff, lockAttempt);
            String title = app.brand.name + "小组件返回「" + pending.observedOfficialFailure + "」";
            String note = title + " · " + hint;
            if (finished.foregroundLaunch()) {
                jump.observed(pending.jumpGeneration, "官方组件反馈执行失败");
                postLockedReceiptStageNotice(
                        LockedActionQueue.ReceiptStage.OFFICIAL_FAILURE,
                        appName,
                        resolvedLockscreenActionLabel(finished.action(), null),
                        pending.observedOfficialFailure,
                        officialLaunchIntentForCurrentBrand(),
                        20_000L);
            }
            if (voice == null) app.setFailureResult(title, hint);
            else {
                app.appendEvent(title, hint, true);
                app.reportMiHomeControl(voice.title(), ControlStage.BLOCKED, note);
            }
        } else if (finished.foregroundLaunch()
                && effectiveWidgetUpdated
                && !effectiveTimedOut
                && pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE) {
            String appName = externalCarApp();
            String actionLabel = resolvedLockscreenActionLabel(finished.action(), null);
            String verifiedNote = LockedActionQueue.receiptTitle(
                    LockedActionQueue.ReceiptStage.VERIFIED_BY_WIDGET, appName, actionLabel, "");
            postLockedReceiptStageNotice(
                    LockedActionQueue.ReceiptStage.VERIFIED_BY_WIDGET,
                    appName,
                    actionLabel,
                    "",
                    officialLaunchIntentForCurrentBrand(),
                    5_000L);
            jump.observed(pending.jumpGeneration, "官方组件回读符合目标状态");
            if (voice == null) app.setResult(verifiedNote);
            else app.reportMiHomeControl(voice.title(), ControlStage.READ_BACK, verifiedNote);
        } else if (voice != null
                && pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE
                && app.widgets.hasValidReading(finished.cardId())) {
            app.reportMiHomeControl(voice.title(), ControlStage.READ_BACK, "官方卡片已确认目标状态");
        } else if (finished.foregroundLaunch()
                && (effectiveTimedOut || pending.readBackVerdict == ReadBackVerdict.REFRESHED_PENDING_VERIFY)) {
            String appName = externalCarApp();
            String actionLabel = resolvedLockscreenActionLabel(finished.action(), null);
            LockedActionQueue.ReceiptStage receiptStage =
                    pending.readBackVerdict == ReadBackVerdict.REFRESHED_PENDING_VERIFY
                            ? LockedActionQueue.ReceiptStage.HANDED_OFF_PENDING_VERIFY
                            : LockedActionQueue.ReceiptStage.UNVERIFIED_TIMEOUT;
            String note = LockedActionQueue.receiptTitle(receiptStage, appName, actionLabel, "");
            jump.observed(pending.jumpGeneration, "车辆结果未核实，请解锁后查看官方 App");
            postLockedReceiptStageNotice(
                    receiptStage,
                    appName,
                    actionLabel,
                    "",
                    officialLaunchIntentForCurrentBrand(),
                    15_000L);
            if (voice == null) app.setResult(note);
            else app.reportMiHomeControl(voice.title(), ControlStage.DISPATCHED, note);
        } else if (voice != null
                && (effectiveTimedOut || pending.readBackVerdict == ReadBackVerdict.REFRESHED_PENDING_VERIFY)) {
            String voicePendingNote = pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED
                    ? WidgetReadBackJudge.CONTENT_REFRESHED_NOTE
                    : (pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM
                            ? WidgetReadBackJudge.PENDING_CONFIRM_PROMPT
                            : "已转交，结果待核对");
            app.reportMiHomeControl(voice.title(), ControlStage.DISPATCHED, voicePendingNote);
            if (shouldTriggerPostTimeoutLoadingRefresh(
                    timedOut,
                    pending.clicked,
                    false,
                    finished.foregroundLaunch(),
                    finished.entry(),
                    pending.observedOfficialFailure,
                    pending.unifiedVerdict,
                    postTargetOrCardStillLoading,
                    hasPendingWidgetObservation())) {
                schedulePostTimeoutLoadingRefresh(pending);
            }
        } else if (finished.entry() == LegacyEntry.LYNK_PROXIMITY) {
            if (!lynkObservationCurrent(pending)) return;
            if (lynkLockReadBack(finished)) reportLynkReadBack(finished);
            else if (timedOut) {
                app.setResult("领克自动车锁 · 正在刷新顶部卡片核对结果");
                refresh((state, note) -> {
                    if (!lynkObservationCurrent(pending)) return;
                    if (lynkLockReadBack(finished)) reportLynkReadBack(finished);
                    else {
                        String weakWifi = NetworkSuppressionGate.weakWifiHint(app, app.networkSuppressionMinDbm());
                        app.setResult(weakWifi.isEmpty() ? "领克自动车锁 · 结果待核对" : "领克自动车锁 · " + weakWifi);
                    }
                });
            } else app.setResult("领克自动车锁 · 结果待核对");
        } else if (finished.entry() == LegacyEntry.GENERIC_PROXIMITY) {
            if (!genericObservationCurrent(pending)) return;
            GenericKeyEligibility.LockMode lockMode = app.genericKey.lockMode();
            if (lockMode == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
                if (pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE) {
                    reportGenericReadBack(finished);
                    return;
                }
                ControlDirection attemptedDir = resolveLockOrUnlockDirection(
                        finished.action(), finished.phoneLockDirection(), finished.targetDirection(), lockMode);
                VehicleStatus postReading = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
                boolean validPostReading = app.widgets != null && app.widgets.hasValidReading(finished.cardId());
                boolean cardLoading = app.widgets != null && app.widgets.isLoadingPrimaryCard();
                String postMotion = postReading.motion();
                if (shouldRollBackSeparateLockStillExplicitlyUnlocked(
                        lockMode, attemptedDir, timedOut, pending.clicked,
                        pending.readBackVerdict, validPostReading, cardLoading, postMotion)) {
                    ledger.onOfficialLockControlFailure(finished.cardId(), finished.widgetRevision(), ControlDirection.LOCK);
                    lastGenericSeparateDirection = null;
                    nextGenericKeyActionAt = Math.max(nextGenericKeyActionAt, SystemClock.elapsedRealtime() + 5_000L);
                    app.genericKey.notifyOfficialControlFailure(pending.genericRun, ControlDirection.LOCK, postMotion);
                    String appName = externalCarApp();
                    boolean restricted = VendorKeepAlive.isInstalledPackageBatteryRestricted(app, app.brand.packageName);
                    boolean screenLockedOrOff = app.widgets != null
                            && (!app.widgets.isScreenInteractive() || app.widgets.isKeyguardLocked());
                    String hint = officialControlFailureHint(appName, restricted, screenLockedOrOff, true);
                    app.setFailureResult(app.brand.name + "小组件仍显示「" + postMotion.trim() + "」", hint);
                    return;
                }
                String actionText = attemptedDir == ControlDirection.LOCK ? "上锁" : "解锁";
                app.setResult(app.brand.name + "自动车锁 · 已点按官方小组件" + actionText);
                return;
            }
            if (genericLockReadBack(finished)) reportGenericReadBack(finished);
            else if (timedOut) {
                app.setResult(app.brand.name + "自动车锁 · 正在刷新顶部卡片核对结果");
                refresh((state, note) -> {
                    if (!genericObservationCurrent(pending)) return;
                    if (genericLockReadBack(finished)) reportGenericReadBack(finished);
                    else {
                        String weakWifi = NetworkSuppressionGate.weakWifiHint(app, app.networkSuppressionMinDbm());
                        app.setResult(weakWifi.isEmpty()
                                ? app.brand.name + "自动车锁 · 结果待核对"
                                : app.brand.name + "自动车锁 · " + weakWifi);
                    }
                });
            } else app.setResult(app.brand.name + "自动车锁 · 结果待核对");
        } else if (finished.phoneLockDirection() != null && app.isArmed()) {
            if (app.brand == BrandConfig.LYNKCO) {
                if (lynkLockReadBack(finished)) {
                    app.setResult("无感钥匙 · 顶部卡片回读"
                            + (finished.phoneLockDirection() == ControlDirection.LOCK ? "已锁" : "已解锁"));
                    return;
                }
            } else if (app.brand != BrandConfig.GALAXY) {
                if (app.genericKey.lockMode() == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
                    if (pending.readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE) {
                        app.setResult("无感钥匙 · 顶部卡片回读"
                                + (finished.phoneLockDirection() == ControlDirection.LOCK ? "已锁" : "已解锁"));
                        return;
                    }
                    app.setResult("无感钥匙 · 已点按" + app.brand.name + "小组件"
                            + (finished.phoneLockDirection() == ControlDirection.LOCK ? "上锁" : "解锁"));
                    return;
                }
                if (genericLockReadBack(finished)) {
                    app.setResult("无感钥匙 · 顶部卡片回读"
                            + (finished.phoneLockDirection() == ControlDirection.LOCK ? "已锁" : "已解锁"));
                    return;
                }
            }
            BrandAdapter.Target observed = app.brand == BrandConfig.GALAXY
                    ? app.widgets.checkGalaxyPhoneLock(System.currentTimeMillis()).target() : null;
            if (observed != null && observed.cardId() == finished.cardId() && observed.slot().equals(finished.slot())
                    && observed.direction() != finished.phoneLockDirection()) {
                String source = finished.entry() == LegacyEntry.PROXIMITY ? "银河自动车锁" : "无感钥匙";
                app.setResult(source + " · 官方卡片回读" + (observed.direction() == ControlDirection.UNLOCK ? "已锁" : "已解锁"));
            } else {
                boolean needsFollowUpRefresh = shouldTriggerPostTimeoutLoadingRefresh(
                        timedOut,
                        pending.clicked,
                        false,
                        finished.foregroundLaunch(),
                        finished.entry(),
                        pending.observedOfficialFailure,
                        pending.unifiedVerdict,
                        postTargetOrCardStillLoading,
                        hasPendingWidgetObservation());
                if (timedOut) {
                    String weakWifi = NetworkSuppressionGate.weakWifiHint(app, app.networkSuppressionMinDbm());
                    if (!weakWifi.isEmpty()) {
                        app.setResult(weakWifi);
                        if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
                        return;
                    }
                }
                app.changed();
                if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
            }
        } else {
            boolean needsFollowUpRefresh = shouldTriggerPostTimeoutLoadingRefresh(
                    timedOut,
                    pending.clicked,
                    false,
                    finished.foregroundLaunch(),
                    finished.entry(),
                    pending.observedOfficialFailure,
                    pending.unifiedVerdict,
                    postTargetOrCardStillLoading,
                    hasPendingWidgetObservation());
            if (pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) {
                app.setResult(WidgetReadBackJudge.CONTENT_REFRESHED_NOTE);
                if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
                return;
            }
            if (pending.unifiedVerdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM) {
                app.setResult(WidgetReadBackJudge.PENDING_CONFIRM_PROMPT);
                if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
                return;
            }
            if (effectiveTimedOut && app.widgets != null) {
                long postRev = app.widgets.primaryRevision();
                boolean noFrameDormant = OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                        true,
                        finished.widgetRevision(),
                        postRev,
                        false,
                        false,
                        confirming,
                        !pending.observedOfficialFailure.isEmpty());
                if (noFrameDormant) {
                    app.widgets.markPrimaryNoFrameDormant(finished.widgetRevision());
                    OfficialWidgetWakePolicy.PackageRuntimeState pkgState =
                            app.widgets.inspectOfficialPackageState();
                    if (!finished.foregroundLaunch()
                            && pkgState != null
                            && pkgState.installed()
                            && !pkgState.forceStopped()) {
                        app.recordHealthyBackgroundControlOutcome(finished.action(), true);
                    }
                    boolean autoWoken = maybeWakeAndRefreshOnlyAfterControlNoFrameTimeout(finished);
                    String title = OfficialWidgetWakePolicy.formatControlNoFrameTimeoutTitle(
                            externalCarApp(), pkgState);
                    String hint = OfficialWidgetWakePolicy.formatControlNoFrameTimeoutHint(
                            externalCarApp(), pkgState, autoWoken);
                    if (!finished.foregroundLaunch() && app.learnedForegroundSnapshot().suspectQueuedBroadcast()) {
                        hint = hint + "；" + ForegroundLaunchPolicy.suspectQueuedBroadcastTimeoutHint(externalCarApp());
                    }
                    if (voice == null) {
                        app.setFailureResult(title, hint);
                    } else {
                        app.appendEvent(title, hint, true);
                        app.reportMiHomeControl(voice.title(), ControlStage.DISPATCHED, title + " · " + hint);
                    }
                    return;
                }
            }
            if (effectiveTimedOut) {
                String weakWifi = NetworkSuppressionGate.weakWifiHint(app, app.networkSuppressionMinDbm());
                if (!weakWifi.isEmpty()) {
                    app.setResult(weakWifi);
                    if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
                    return;
                }
            }
            app.changed();
            if (needsFollowUpRefresh) schedulePostTimeoutLoadingRefresh(pending);
        }
    }

    static boolean shouldTriggerPostTimeoutLoadingRefresh(
            boolean timedOut,
            boolean clicked,
            boolean confirming,
            boolean foregroundLaunch,
            LegacyEntry entry,
            String observedOfficialFailure,
            WidgetReadBackJudge.Verdict unifiedVerdict,
            boolean cardOrTargetSlotStillLoading,
            boolean hasOtherPendingObservation) {
        if (!timedOut || !clicked || confirming || foregroundLaunch) return false;
        if (entry == LegacyEntry.LYNK_PROXIMITY || entry == LegacyEntry.GENERIC_PROXIMITY) {
            return false;
        }
        if (observedOfficialFailure != null && !observedOfficialFailure.isEmpty()) return false;
        if (unifiedVerdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED
                || unifiedVerdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE
                || unifiedVerdict == WidgetReadBackJudge.Verdict.VEHICLE_MISMATCH) {
            return false;
        }
        return cardOrTargetSlotStillLoading && !hasOtherPendingObservation;
    }

    private void schedulePostTimeoutLoadingRefresh(PendingControl pending) {
        if (app == null || app.widgets == null || pending == null) return;
        final Dispatch finished = pending.dispatch;
        final long refreshStartedElapsed = SystemClock.elapsedRealtime();
        refresh((state, note) -> {
            if (app.widgets == null
                    || !LockedActionQueue.vehicleMatches(finished.vehicleId(), app.activeVehicleId())
                    || app.widgets.primary() == null
                    || app.widgets.primary().id != finished.cardId()
                    || app.widgets.hasOfficialConfirmation(finished.cardId())
                    || hasPendingWidgetObservation()) {
                return;
            }
            Map<CarAction, BrandAdapter.Control> refreshedControls;
            try {
                refreshedControls = app.activeBrand().resolve();
            } catch (RuntimeException unavailable) {
                refreshedControls = Map.of();
            }
            VehicleStatus refreshedReading = app.widgets.read();
            WidgetReadBackJudge.Verdict postVerdict = evaluateLiveFlightReadBack(
                    pending, refreshedControls, refreshedReading, app.activeVehicleId());
            if (postVerdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED) {
                pending.applyUnifiedVerdict(postVerdict);
                pending.receipt.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.VERIFIED);
                if (finished.entry() == LegacyEntry.PHONE_WIDGET) {
                    notifyRearObservationIfTracked(
                            finished.action(),
                            finished.vehicleId(),
                            XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                            "",
                            true);
                }
                app.setResult(WidgetReadBackJudge.CONTENT_REFRESHED_NOTE);
                return;
            }
            if (postVerdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE) {
                String failText = WidgetReadBackJudge.extractNewOfficialFailure(
                        finished.initialDetail(), refreshedReading.motion());
                if (failText.isEmpty()) {
                    failText = OFFICIAL_SLOT_BADGE_FAILURE_TEXT;
                }
                if (!failText.isEmpty()) {
                    pending.receipt.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.FAILURE);
                    String appName = externalCarApp();
                    boolean restricted = VendorKeepAlive.isInstalledPackageBatteryRestricted(
                            app, app.brand.packageName);
                    boolean screenLockedOrOff = !app.widgets.isScreenInteractive()
                            || app.widgets.isKeyguardLocked();
                    String hint = officialControlFailureHint(appName, restricted, screenLockedOrOff, false);
                    app.setFailureResult(app.brand.name + "小组件返回「" + failText + "」", hint);
                    return;
                }
            }
            if (postVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) {
                pending.applyUnifiedVerdict(postVerdict);
                pending.receipt.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.REFRESHED);
            }
            BrandAdapter.Control refreshedCtrl = refreshedControls.get(finished.action());
            boolean stillSlotLoading = refreshedCtrl != null && "loading".equals(refreshedCtrl.slotState());
            if (!stillSlotLoading) {
                app.changed();
                return;
            }
            long refreshElapsed = SystemClock.elapsedRealtime() - refreshStartedElapsed;
            if ("cached".equals(state) && refreshElapsed < 1_000L) {
                long remainingGraceMs = Math.max(1_000L,
                        GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS - CONTROL_WAIT_MS - refreshElapsed);
                main.postDelayed(() -> {
                    if (app.widgets == null
                            || !LockedActionQueue.vehicleMatches(finished.vehicleId(), app.activeVehicleId())
                            || app.widgets.primary() == null
                            || app.widgets.primary().id != finished.cardId()
                            || hasPendingWidgetObservation()) {
                        return;
                    }
                    if (app.widgets.expireStalledSlotLoadingIfStillLoading(finished.cardId(), finished.slot())) {
                        app.changed();
                    }
                }, remainingGraceMs);
                return;
            }
            if (app.widgets.expireStalledSlotLoadingIfStillLoading(finished.cardId(), finished.slot())) {
                app.changed();
            }
        });
    }

    private boolean lynkObservationCurrent(PendingControl pending) {
        return pending.dispatch == lastLynkAutoDispatch && app.lynkKey.current(pending.lynkRun)
                && ledger.matchesManualSequence(pending.manualSequence)
                && app.lynkKey.matchesWidget();
    }

    private boolean lynkLockReadBack(Dispatch sent) {
        if (!app.lynkKey.matchesWidget() || !(app.widgets instanceof LynkWidgets widgets)) return false;
        return widgets.checkAutomaticLock(System.currentTimeMillis()).confirms(sent.cardId(), sent.slot(),
                sent.widgetRevision(), sent.dispatchedWall(), sent.phoneLockDirection());
    }

    private void reportLynkReadBack(Dispatch sent) {
        app.keyJourneys.confirmed(sent.vehicleId(), sent.phoneLockDirection(), sent.dispatchedWall());
        app.setResult("领克自动车锁 · 顶部卡片回读" + (sent.phoneLockDirection() == ControlDirection.LOCK ? "已锁" : "已解锁"));
    }

    private boolean genericObservationCurrent(PendingControl pending) {
        return pending.dispatch == lastGenericAutoDispatch
                && app.genericKey.current(pending.genericRun)
                && ledger.matchesManualSequence(pending.manualSequence)
                && app.genericKey.matchesWidget();
    }

    private boolean genericLockReadBack(Dispatch sent) {
        if (!app.genericKey.matchesWidget() || app.widgets == null) return false;
        return app.widgets.checkGenericAutomaticLock(System.currentTimeMillis(), null, null, false)
                .confirms(sent.cardId(), sent.slot(), sent.widgetRevision(), sent.dispatchedWall(), sent.phoneLockDirection());
    }

    private boolean separateProximityLockReadBack(Dispatch sent, String activeVehId, VehicleStatus liveReading) {
        if (!app.genericKey.matchesWidget() || app.widgets == null || liveReading == null) return false;
        return evaluateSeparateProximityReadBack(
                sent,
                activeVehId,
                app.widgets.primaryRevision(),
                liveReading.updatedAt(),
                liveReading.motion(),
                app.widgets.hasValidReading(sent.cardId()),
                app.widgets.isLoadingPrimaryCard());
    }

    static boolean evaluateSeparateProximityReadBack(Dispatch dispatched,
                                                     String currentVehicleId,
                                                     long currentRevision,
                                                     long currentReadingUpdatedAt,
                                                     String currentMotionText,
                                                     boolean hasValidReading,
                                                     boolean cardLoading) {
        if (dispatched == null || !hasValidReading || cardLoading) return false;
        return WidgetReadBackJudge.evaluateControl(
                dispatched,
                currentVehicleId,
                null,
                currentRevision,
                currentReadingUpdatedAt,
                "",
                "",
                currentMotionText,
                hasValidReading,
                cardLoading,
                false,
                true,
                false) == WidgetReadBackJudge.Verdict.TARGET_MATCHED;
    }

    static boolean shouldRollBackSeparateLockStillExplicitlyUnlocked(
            GenericKeyEligibility.LockMode lockMode,
            ControlDirection attemptedDirection,
            boolean timedOut,
            boolean clicked,
            ReadBackVerdict readBackVerdict,
            boolean hasValidReading,
            boolean cardLoading,
            String postMotionText) {
        if (lockMode != GenericKeyEligibility.LockMode.SEPARATE_BUTTONS
                || attemptedDirection != ControlDirection.LOCK
                || !timedOut
                || !clicked
                || readBackVerdict == ReadBackVerdict.VERIFIED_TARGET_STATE
                || !hasValidReading
                || cardLoading) {
            return false;
        }
        return Boolean.FALSE.equals(parseExplicitMotionLockState(postMotionText));
    }

    private void reportGenericReadBack(Dispatch sent) {
        app.keyJourneys.confirmed(sent.vehicleId(), sent.phoneLockDirection(), sent.dispatchedWall());
        app.setResult(app.brand.name + "自动车锁 · 顶部卡片回读"
                + (sent.phoneLockDirection() == ControlDirection.LOCK ? "已锁" : "已解锁"));
    }

    private static ActionDispatchLedger.RequestKey receiptKey(WearTransport.Session session, BandMessage request) {
        return ActionDispatchLedger.keyOf(session, request.id());
    }

    private static Boolean parseExplicitMotionLockState(String motion) {
        return WidgetReadBackJudge.parseExplicitMotionLockState(motion);
    }

    private WidgetReadBackJudge.Verdict evaluateLiveFlightReadBack(
            PendingControl flight,
            Map<CarAction, BrandAdapter.Control> currentControls,
            VehicleStatus liveReading,
            String activeVehicleId) {
        Dispatch sent = flight.dispatch;
        VehicleStatus reading = liveReading == null ? VehicleStatus.EMPTY : liveReading;
        BrandAdapter.Control updated = currentControls == null ? null : currentControls.get(sent.action());
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        long currentCardRev = (card != null && card.id == sent.cardId())
                ? app.widgets.revision(card)
                : -1L;
        boolean hasValidReading = app.widgets != null && app.widgets.hasValidReading(sent.cardId());
        boolean cardLoading = app.widgets != null && app.widgets.isLoadingPrimaryCard();
        boolean slotLoading = updated != null && "loading".equals(updated.slotState());
        boolean periodicRedrawNoise = app.brand != null && app.brand.hasPeriodicRedrawNoise();
        String currentCoreSig = WidgetReadBackJudge.buildSettledCoreSignature(reading, sent.initialDetail());

        WidgetTree.SlotStatusBadge slotBadgeOutcome = app.widgets == null
                ? WidgetTree.SlotStatusBadge.NONE
                : app.widgets.postDispatchSlotBadgeOutcome(sent.cardId(), sent.slot(), sent.widgetRevision());
        if (slotBadgeOutcome == WidgetTree.SlotStatusBadge.FAILURE
                && LockedActionQueue.vehicleMatches(sent.vehicleId(), activeVehicleId)) {
            return WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE;
        }
        GenericKeyEligibility.LockMode liveLockMode = app.genericKey == null
                ? GenericKeyEligibility.LockMode.NONE
                : app.genericKey.lockMode();
        boolean separateMode = isSeparateButtonsReadBackMode(app.brand, liveLockMode, currentControls);
        boolean externalConfirmed = slotBadgeOutcome == WidgetTree.SlotStatusBadge.SUCCESS;
        if (sent.entry() == LegacyEntry.LYNK_PROXIMITY) {
            externalConfirmed = lynkLockReadBack(sent);
        } else if (sent.entry() == LegacyEntry.GENERIC_PROXIMITY) {
            if (!separateMode && !externalConfirmed) {
                externalConfirmed = genericLockReadBack(sent);
            }
        } else if (app.brand == BrandConfig.GALAXY && sent.phoneLockDirection() != null && app.isArmed()) {
            BrandAdapter.Target observed = app.widgets.checkGalaxyPhoneLock(System.currentTimeMillis()).target();
            externalConfirmed = observed != null
                    && observed.cardId() == sent.cardId()
                    && observed.slot().equals(sent.slot())
                    && currentCardRev > sent.widgetRevision()
                    && observed.direction() != null
                    && observed.direction() != sent.phoneLockDirection();
        }

        Boolean currentSeparateSlotLocked = (separateMode && app.widgets != null && !cardLoading && !slotLoading)
                ? app.widgets.separateLockSlotsExplicitState(currentControls)
                : null;

        return WidgetReadBackJudge.evaluateControl(
                sent,
                activeVehicleId,
                updated,
                currentCardRev,
                reading.updatedAt(),
                flight.preCoreSignature,
                currentCoreSig,
                reading.motion(),
                hasValidReading,
                cardLoading || slotLoading,
                externalConfirmed,
                separateMode,
                periodicRedrawNoise,
                flight.preSeparateSlotLocked,
                currentSeparateSlotLocked);
    }

    static ReadBackVerdict evaluateReadBack(BrandAdapter.Control updated,
                                            Dispatch dispatched,
                                            String currentVehicleId,
                                            long currentReadingUpdatedAt,
                                            String currentMotionText,
                                            boolean hasValidReading) {
        return evaluateReadBack(updated, dispatched, currentVehicleId,
                currentReadingUpdatedAt, currentMotionText, hasValidReading, false);
    }

    static boolean isSeparateButtonsReadBackMode(
            BrandConfig brand,
            GenericKeyEligibility.LockMode liveLockMode,
            Map<CarAction, BrandAdapter.Control> currentControls) {
        if (liveLockMode == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
            return true;
        }
        if (GenericKeyEligibility.widgetLockMode(brand) == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
            return true;
        }
        return GalaxyWidgets.hasResolvedSeparateLockControls(currentControls);
    }

    static ReadBackVerdict evaluateReadBack(BrandAdapter.Control updated,
                                            Dispatch dispatched,
                                            String currentVehicleId,
                                            long currentReadingUpdatedAt,
                                            String currentMotionText,
                                            boolean hasValidReading,
                                            boolean periodicRedrawNoise) {
        return evaluateReadBack(updated, dispatched, currentVehicleId,
                currentReadingUpdatedAt, currentMotionText, hasValidReading, false, periodicRedrawNoise);
    }

    static ReadBackVerdict evaluateReadBack(BrandAdapter.Control updated,
                                            Dispatch dispatched,
                                            String currentVehicleId,
                                            long currentReadingUpdatedAt,
                                            String currentMotionText,
                                            boolean hasValidReading,
                                            boolean separateButtonsMode,
                                            boolean periodicRedrawNoise) {
        if (dispatched == null) return ReadBackVerdict.NO_UPDATE;
        if (!LockedActionQueue.vehicleMatches(dispatched.vehicleId(), currentVehicleId)) {
            return ReadBackVerdict.VEHICLE_MISMATCH;
        }
        if (updated == null || !updated.ready()) return ReadBackVerdict.NO_UPDATE;
        BrandAdapter.Target target = updated.target();
        if (target == null
                || target.cardId() != dispatched.cardId()
                || !target.slot().equals(dispatched.slot())) {
            return ReadBackVerdict.NO_UPDATE;
        }
        WidgetReadBackJudge.Verdict verdict = WidgetReadBackJudge.evaluateControl(
                dispatched,
                currentVehicleId,
                updated,
                target.revision(),
                currentReadingUpdatedAt,
                "",
                "",
                currentMotionText,
                hasValidReading,
                false,
                false,
                separateButtonsMode,
                periodicRedrawNoise);
        return switch (verdict) {
            case VEHICLE_MISMATCH -> ReadBackVerdict.VEHICLE_MISMATCH;
            case TARGET_MATCHED -> ReadBackVerdict.VERIFIED_TARGET_STATE;
            case REFRESHED_CONTENT_CHANGED, REDRAWN_PENDING_CONFIRM -> ReadBackVerdict.REFRESHED_PENDING_VERIFY;
            case OFFICIAL_FAILURE, NO_UPDATE -> ReadBackVerdict.NO_UPDATE;
        };
    }

    private void receipt(WearTransport.Session session, BandMessage request, String state, String note) {
        if (preparingJump != null && preparingJump.wearRequest == null
                && preparingJump.slot.id() == activeWearLockedQueueSlotId
                && session.equals(preparingJump.authorized.session())
                && (BandMessage.WAITING_UNLOCK_FEATURE.equals(state) || "dispatched".equals(state))) {
            preparingJump.wearRequest = request;
            return;
        }
        ledger.recordReceipt(receiptKey(session, request), request, state, note);
        app.setResult(note);
        dispatchReply(session, request, state, note);
    }

    private void dispatchReply(WearTransport.Session session, BandMessage request, String state, String note) {
        String result = "phone_confirm".equals(state) ? "blocked" : state;
        Log.i(TAG, "event=dispatch_result" + requestFields(request) + " result=" + result);
        app.reply(session, request, state, note);
    }

    static String requestFields(BandMessage request) {
        String action = request.action() == null ? "-" : request.action().id;
        return " id=" + request.id() + " type=" + request.type() + " action=" + action;
    }

    void respondOnPhone(GalaxyWidgets.Card card, WidgetTree.OfficialConfirmation shown, long revision, boolean accept) {
        WidgetTree.OfficialConfirmation current = app.widgets.officialConfirmation(card);
        if (current == null || app.widgets.revision(card) != revision || !current.equals(shown)) {
            app.setResult("官方确认已变化，请重新打开卡片核对");
            return;
        }
        if (handledConfirmation == card.id) {
            app.setResult("这次官方确认已处理");
            return;
        }
        try {
            boolean clicked = (accept ? current.accept() : current.cancel()).performClick();
            if (clicked) handledConfirmation = card.id;
            publishRelayBusy();
            updateConfirmationNotice();
            app.setResult(clicked ? "已点击" + app.brand.name + "的" + (accept ? "确认" : "取消") : "官方确认按钮当前不可点击");
        } catch (RuntimeException unavailable) {
            app.setResult("操作结果未知，请打开" + app.brand.appName + " App 查看");
        }
    }

    private void updateConfirmationNotice() {
        boolean visible = controlPause() == ControlPause.PHONE_CONFIRM;
        if (visible == confirmationVisible) return;
        confirmationVisible = visible;
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (!visible) {
            manager.cancel(CONFIRM_NOTICE);
            return;
        }
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CONFIRM_CHANNEL, "车控官方确认",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(app, MainActivity.class).setAction(MainActivity.SHOW_CONFIRMATION)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openNotification = PendingIntent.getActivity(app, CONFIRM_NOTICE, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(CONFIRM_NOTICE, new Notification.Builder(app, CONFIRM_CHANNEL)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(app.getString(R.string.app_name))
                .setContentText(ControlPause.PHONE_CONFIRM.messageForBrand(app.brand))
                .setContentIntent(openNotification)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(GalaxyLiveIsland.buildLockscreenPublicSummary(
                        app, CONFIRM_CHANNEL, R.drawable.ic_garage,
                        "车控官方确认", "请解锁打开手机确认车控操作", openNotification))
                .setAutoCancel(true)
                .build());
    }

    GalaxyWidgets.Card phoneConfirmationCard() {
        return app.widgets == null ? null : app.widgets.confirmationCard(handledConfirmation);
    }

    ControlPause controlPause() { return controlPause(null, true); }

    ControlPause wearControlPause() { return controlPause(null, false); }

    boolean wearFunctionPending(CarAction action, BrandAdapter.Control control) {
        ControlPause pause = manualControlPause(action, control);
        return pause == ControlPause.FUNCTION || pause == ControlPause.DISPATCH;
    }

    private ControlPause manualControlPause(CarAction action, BrandAdapter.Control control) {
        BrandAdapter.Target target = control == null ? null : control.target();
        boolean exclusive = target != null
                && lynkRequiresExclusive(target, inCardConfirmation(action, target));
        return controlPause(ControlDispatches.function(action, control), exclusive);
    }

    static boolean lynkRequiresExclusive(BrandAdapter.Target target, LynkConfirmation expected) {
        // Preserve a single originating click whenever card-level official confirmation auto-submit is armed.
        if (target == null) return false;
        if (target.brand() == BrandConfig.Brand.LYNKCO) {
            return expected != null || target.lynkCategory().isEmpty();
        }
        return (target.brand() == BrandConfig.Brand.GALAXY || target.brand() == BrandConfig.Brand.GEELY)
                && expected != null;
    }

    private ControlPause controlPause(String function, boolean exclusive) {
        if (liPending != null || pendingDormantControlWake != null || pendingProximityJump != null) {
            return ControlPause.DISPATCH;
        }
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card != null && app.widgets.hasOfficialConfirmation(card.id)) {
            return card.id == handledConfirmation || app.brand.controls != null
                    ? ControlPause.WIDGET_UPDATE : ControlPause.PHONE_CONFIRM;
        }
        return switch (inFlight.block(function, exclusive)) {
            case NONE -> ControlPause.NONE;
            case FUNCTION -> ControlPause.FUNCTION;
            case ALL -> ControlPause.DISPATCH;
        };
    }

    String liveControlNotice(ControlPause pause, boolean requireWearService) {
        String base = ControlPolicy.liveControlNotice(
                pause == ControlPause.NONE ? "" : pause.messageForBrand(app.brand),
                requireWearService,
                app.hasService(),
                app.isArmed());
        if (!base.isEmpty()) return base;
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        if (antiCrossover.allowRemoteControl()) return "";
        return requireWearService
                ? antiCrossover.wearPrompt(app.brand.appName)
                : antiCrossover.userPrompt();
    }

    private BrandAdapter.Control control(CarAction action) {
        return app.activeBrand().resolve().get(action);
    }

    static String resolveWearBlockedReason(BrandAdapter.Control control,
                                           String unmappedMessage,
                                           String liveNotice,
                                           boolean switchStateCheck) {
        if (control == null) return unmappedMessage;
        if (liveNotice != null && !liveNotice.isEmpty()) return liveNotice;
        if (isControlUsableWithStatePolicy(control, switchStateCheck)) return "";
        String decorated = ControlPolicy.decorateWearDirectionBlockReason(
                control.blockedReason(), GarageApp.isDirectionUnknownBlock(control), switchStateCheck);
        return (decorated == null || decorated.isEmpty()) ? unmappedMessage : decorated;
    }

    private String wearBlockedReason(BrandAdapter.Control control) {
        return resolveWearBlockedReason(
                control,
                UNMAPPED.replace("银河", app.brand.name),
                liveControlNotice(ControlPause.NONE, true),
                confirmations.switchStateCheckEnabled());
    }

    static String resolveVoiceBlockedReason(BrandAdapter.Control control,
                                            ControlDirection requiredDirection,
                                            String unmappedMessage,
                                            String liveNotice,
                                            boolean switchStateCheck,
                                            String namespace,
                                            CarAction action,
                                            String commandLabel) {
        if (liveNotice != null && !liveNotice.isEmpty()) return liveNotice;
        if (control == null) return unmappedMessage;
        if (isControlUsableWithStatePolicy(control, switchStateCheck)) return "";
        String blocked = control.blockedReason();
        if (control.target() == null) {
            return (blocked == null || blocked.isEmpty()) ? unmappedMessage : blocked;
        }
        if (switchStateCheck && GarageApp.isDirectionUnknownBlock(control)) {
            if (requiredDirection != null) {
                String safeLabel = (commandLabel == null || commandLabel.isEmpty())
                        ? (action == null ? "车控" : action.label)
                        : commandLabel;
                return MiHomeVoice.formatDirectionBlockMessage(
                        namespace, action, requiredDirection, safeLabel, control.wearDirection());
            }
            return ControlPolicy.decoratePhoneDirectionBlockReason(blocked, true, true);
        }
        return blocked == null ? "" : blocked;
    }

    private String voiceBlockedReason(CarAction action,
                                      BrandAdapter.Control control,
                                      ControlDirection requiredDirection,
                                      String commandLabel,
                                      boolean switchStateCheck) {
        return resolveVoiceBlockedReason(
                control,
                requiredDirection,
                UNMAPPED.replace("银河", app.brand.name),
                liveControlNotice(manualControlPause(action, control), false),
                switchStateCheck,
                app.brand.namespace,
                action,
                commandLabel);
    }

    private PowerManager.WakeLock acquireScreenOffRefreshWakeLock() {
        if (app.widgets == null || app.widgets.isScreenInteractive()) return null;
        PowerManager power = app.getSystemService(PowerManager.class);
        if (power == null) return null;
        try {
            PowerManager.WakeLock lock = power.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PocketCar:WidgetRefreshCpu");
            lock.setReferenceCounted(false);
            lock.acquire(3_000L);
            return lock;
        } catch (RuntimeException denied) {
            return null;
        }
    }

    private final Map<String, Long> lastDormantWakeElapsedByPackage = new LinkedHashMap<>();
    private PendingDormantControlWake pendingDormantControlWake;

    private static final class PendingDormantControlWake {
        final WearTransport.Session session;
        Runnable providerNudgeTask;
        Runnable dispatchTask;
        boolean retriedAfterLoading;
        boolean cancelled;

        PendingDormantControlWake(WearTransport.Session session) {
            this.session = session;
        }
    }

    private void cancelPendingDormantControlWake() {
        PendingDormantControlWake active = pendingDormantControlWake;
        pendingDormantControlWake = null;
        if (active != null) {
            active.cancelled = true;
            if (active.providerNudgeTask != null) main.removeCallbacks(active.providerNudgeTask);
            if (active.dispatchTask != null) main.removeCallbacks(active.dispatchTask);
            publishRelayBusy();
        }
    }

    boolean isOfficialWakeOnCooldown(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        Long last = lastDormantWakeElapsedByPackage.get(packageName);
        return last != null && OfficialWidgetWakePolicy.isWithinWakeCooldown(last, SystemClock.elapsedRealtime());
    }

    private void recordOfficialWakeAttempt(String packageName) {
        if (packageName != null && !packageName.isEmpty()) {
            lastDormantWakeElapsedByPackage.put(packageName, SystemClock.elapsedRealtime());
        }
    }

    boolean tryWakeOfficialAppForRefresh(
            boolean userInitiatedForegroundRefresh,
            boolean proximityRefresh,
            OfficialWidgetWakePolicy.DormancyReason reason,
            boolean preWake,
            Runnable onWoken,
            Runnable onWakeFailed) {
        if (app.brand == null || app.brand.readOnly() || app.widgets == null) {
            return false;
        }
        OfficialWidgetWakePolicy.WakeChannel channel =
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(
                        userInitiatedForegroundRefresh,
                        proximityRefresh,
                        jump.canWakeOffscreen(),
                        app.phoneVisible(),
                        app.widgets.isScreenInteractive(),
                        app.widgets.isKeyguardLocked());
        boolean withinCooldown = isOfficialWakeOnCooldown(app.brand.packageName);
        boolean approved = preWake
                ? OfficialWidgetWakePolicy.evaluateRefreshPreWake(true, reason, channel, withinCooldown)
                        == OfficialWidgetWakePolicy.RefreshPreWakeDecision.WAKE_AND_REFRESH
                : OfficialWidgetWakePolicy.evaluateRefreshTimeoutRecovery(true, true, false, channel, withinCooldown)
                        == OfficialWidgetWakePolicy.RefreshTimeoutDecision.WAKE_AND_RETRY_ONCE;
        if (!approved) {
            return false;
        }
        String appName = externalCarApp();
        String progressNote = OfficialWidgetWakePolicy.formatRefreshWakeProgressNote(appName, reason);
        boolean allowFgFallback = userInitiatedForegroundRefresh
                && app.phoneVisible()
                && app.widgets.isScreenInteractive()
                && !app.widgets.isKeyguardLocked();
        return executeDormantWakeChannel(
                channel, app.brand.packageName, appName, progressNote, allowFgFallback, onWoken, onWakeFailed);
    }

    private boolean executeDormantWakeChannel(
            OfficialWidgetWakePolicy.WakeChannel channel,
            String packageName,
            String appName,
            String progressNote,
            boolean allowForegroundFallback,
            Runnable onWoken,
            Runnable onWakeFailed) {
        if (packageName == null || packageName.isEmpty() || channel == OfficialWidgetWakePolicy.WakeChannel.NONE) {
            return false;
        }
        if (channel == OfficialWidgetWakePolicy.WakeChannel.SHIZUKU_OFFSCREEN) {
            boolean started = jump.wakeOffscreen(
                    packageName,
                    () -> {
                        app.note("已后台唤醒" + appName, progressNote, false);
                        if (onWoken != null) onWoken.run();
                    },
                    err -> {
                        if (allowForegroundFallback
                                && app.phoneVisible()
                                && app.widgets != null
                                && app.widgets.isScreenInteractive()
                                && !app.widgets.isKeyguardLocked()
                                && launchForegroundForDormantWake(packageName, appName, progressNote)) {
                            if (onWoken != null) onWoken.run();
                            return;
                        }
                        if (onWakeFailed != null) onWakeFailed.run();
                    });
            if (started) {
                recordOfficialWakeAttempt(packageName);
                return true;
            }
            if (!allowForegroundFallback) {
                return false;
            }
        }
        if (launchForegroundForDormantWake(packageName, appName, progressNote)) {
            if (onWoken != null) onWoken.run();
            return true;
        }
        return false;
    }

    private boolean launchForegroundForDormantWake(String packageName, String appName, String progressNote) {
        if (app.widgets == null || !app.widgets.isScreenInteractive() || app.widgets.isKeyguardLocked()) {
            return false;
        }
        Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                app.getPackageManager().getLaunchIntentForPackage(packageName));
        if (launchIntent == null) return false;
        try {
            app.startActivity(launchIntent, ForegroundLaunchPolicy.backgroundActivityLaunchOptions());
            recordOfficialWakeAttempt(packageName);
            app.note("正在唤醒" + appName, progressNote, false);
            return true;
        } catch (RuntimeException blocked) {
            Log.w(TAG, "dormant wake launch blocked: " + blocked.getMessage());
            return false;
        }
    }

    private DispatchResult beginDormantControlPreWake(
            AuthorizedTarget authorized,
            Dispatch dispatch,
            String function,
            boolean exclusive,
            boolean foregroundLaunch,
            boolean perActionOfficialConfirm,
            boolean unnecessaryForegroundLaunch,
            OfficialWidgetWakePolicy.WakeChannel wakeChannel,
            OfficialWidgetWakePolicy.DormancyReason dormancy) {
        if (pendingDormantControlWake != null || app.brand == null || app.widgets == null) {
            return null;
        }
        String pkg = app.brand.packageName;
        String appName = externalCarApp();
        String actionLabel = resolvedLockscreenActionLabel(authorized.action(), authorized.target());
        String progressNote = OfficialWidgetWakePolicy.formatControlPreWakeDispatchedNote(
                appName, actionLabel, dormancy);
        PendingDormantControlWake task = new PendingDormantControlWake(authorized.session());
        pendingDormantControlWake = task;
        publishRelayBusy();
        boolean allowFgFallback = authorized.entry() == LegacyEntry.PHONE_WIDGET
                && app.phoneVisible()
                && app.widgets.isScreenInteractive()
                && !app.widgets.isKeyguardLocked();
        boolean started = executeDormantWakeChannel(
                wakeChannel,
                pkg,
                appName,
                progressNote,
                allowFgFallback,
                () -> {
                    if (task.cancelled || pendingDormantControlWake != task) return;
                    task.providerNudgeTask = () -> {
                        if (!task.cancelled && pendingDormantControlWake == task && app.widgets != null) {
                            app.widgets.nudgePrimaryProviderUpdate();
                        }
                    };
                    main.postDelayed(task.providerNudgeTask,
                            OfficialWidgetWakePolicy.PROVIDER_NUDGE_AFTER_WAKE_MS);
                    task.dispatchTask = () -> completeDormantControlPreWake(
                            task, authorized, dispatch, function, exclusive,
                            foregroundLaunch, perActionOfficialConfirm, unnecessaryForegroundLaunch,
                            pkg, appName, actionLabel);
                    main.postDelayed(task.dispatchTask, OfficialWidgetWakePolicy.WAKE_SETTLE_DELAY_MS);
                },
                () -> {
                    if (pendingDormantControlWake == task) {
                        cancelPendingDormantControlWake();
                        app.setFailureResult("唤醒" + appName + "未成功",
                                "请手动打开一次" + appName + "恢复小组件后再试");
                    }
                });
        if (!started) {
            pendingDormantControlWake = null;
            publishRelayBusy();
            return null;
        }
        confirmations.clearWearable();
        confirmations.clearMiHome();
        return new DispatchResult("dispatched", progressNote);
    }

    private void completeDormantControlPreWake(
            PendingDormantControlWake task,
            AuthorizedTarget authorized,
            Dispatch originalDispatch,
            String function,
            boolean exclusive,
            boolean foregroundLaunch,
            boolean perActionOfficialConfirm,
            boolean unnecessaryForegroundLaunch,
            String expectedPkg,
            String appName,
            String actionLabel) {
        if (task.cancelled || pendingDormantControlWake != task) return;
        BrandAdapter.Control freshControl = (app.brand != null && app.widgets != null)
                ? control(authorized.action()) : null;
        boolean cardLoading = app.widgets != null && (app.widgets.isLoadingPrimaryCard()
                || (freshControl != null && "loading".equals(freshControl.slotState())));
        if (cardLoading && !task.retriedAfterLoading) {
            task.retriedAfterLoading = true;
            task.dispatchTask = () -> completeDormantControlPreWake(
                    task, authorized, originalDispatch, function, exclusive,
                    foregroundLaunch, perActionOfficialConfirm, unnecessaryForegroundLaunch,
                    expectedPkg, appName, actionLabel);
            main.postDelayed(task.dispatchTask, OfficialWidgetWakePolicy.POST_WAKE_LOADING_GRACE_MS);
            return;
        }
        pendingDormantControlWake = null;
        publishRelayBusy();

        boolean stillAuthorized = app.brand != null
                && expectedPkg.equals(app.brand.packageName)
                && app.isArmed()
                && Objects.equals(originalDispatch.vehicleId(), app.activeVehicleId())
                && sourceReady(authorized);
        boolean antiCrossoverOk = app.evaluateActiveAntiCrossover().allowRemoteControl();
        boolean stateCheck = confirmations.switchStateCheckEnabled();
        boolean usable = isControlUsableWithStatePolicy(freshControl, stateCheck);
        BrandAdapter.Target freshTarget = freshControl == null ? null : freshControl.target();
        String expectedSlot = authorized.target() == null ? "" : authorized.target().slot();
        String currentSlot = freshTarget == null ? "" : freshTarget.slot();
        ControlDirection expectedDir = authorized.target() == null ? null : authorized.target().direction();
        ControlDirection currentDir = freshTarget == null ? null : freshTarget.direction();

        OfficialWidgetWakePolicy.PostWakeControlCheck safety =
                OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                        stillAuthorized, antiCrossoverOk, usable,
                        expectedSlot, currentSlot, expectedDir, currentDir);
        VoiceObservation voice = originalDispatch.voice();
        if (safety == OfficialWidgetWakePolicy.PostWakeControlCheck.ALREADY_AT_TARGET_DIRECTION) {
            String note = OfficialWidgetWakePolicy.formatPostWakeAlreadySatisfiedNote(appName, actionLabel);
            if (voice != null) app.reportMiHomeControl(voice.title(), ControlStage.READ_BACK, note);
            else app.setResult(note);
            return;
        }
        if (safety != OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK || freshTarget == null) {
            if (app.widgets != null) app.widgets.nudgePrimaryProviderUpdate();
            String note = OfficialWidgetWakePolicy.formatPostWakeControlAbortedNote(appName, actionLabel);
            if (voice != null) app.reportMiHomeControl(voice.title(), ControlStage.BLOCKED, note);
            else app.setFailureResult("已唤醒" + appName, note);
            return;
        }

        LynkConfirmation refreshedExpected = inCardConfirmation(authorized.action(), freshTarget);
        AuthorizedTarget refreshedAuth = new AuthorizedTarget(
                authorized.entry(),
                authorized.session(),
                authorized.action(),
                freshTarget,
                refreshedExpected,
                authorized.voiceTitle(),
                authorized.proximityDirection(),
                authorized.confirmationSource(),
                authorized.allowStaleLock(),
                authorized.allowDisconnectLock());
        LegacyLynkConfirmation.Attempt refreshedAttempt =
                shouldPrepareInCardConfirmation(app.brand, authorized.entry(), refreshedExpected)
                        ? legacyLynk.prepare(freshTarget, refreshedExpected, () -> sourceReady(refreshedAuth))
                        : originalDispatch.lynkAttempt();
        VehicleStatus postWakeReading = app.widgets.read();
        Dispatch refreshedDispatch = new Dispatch(
                freshTarget.cardId(),
                freshTarget.revision(),
                System.currentTimeMillis(),
                authorized.action(),
                freshTarget.slot(),
                freshTarget.key(),
                refreshedAttempt,
                voice,
                originalDispatch.phoneLockDirection(),
                freshTarget.direction(),
                authorized.entry(),
                foregroundLaunch || perActionOfficialConfirm,
                originalDispatch.foregroundWakeAttempt(),
                postWakeReading.motion(),
                app.activeVehicleId(),
                postWakeReading.updatedAt());
        DispatchResult result = clickAuthorized(
                refreshedAuth, refreshedDispatch, function, exclusive,
                foregroundLaunch, perActionOfficialConfirm, unnecessaryForegroundLaunch, null);
        if (!"dispatched".equals(result.state())) {
            if (voice != null) app.reportMiHomeControl(voice.title(), ControlStage.BLOCKED, result.note());
            else app.setResult(result.note());
        }
    }

    private boolean maybeWakeAndRefreshOnlyAfterControlNoFrameTimeout(Dispatch finished) {
        if (finished == null || app.brand == null || app.widgets == null) return false;
        boolean proximityEntry = finished.entry() == LegacyEntry.PROXIMITY
                || finished.entry() == LegacyEntry.LYNK_PROXIMITY
                || finished.entry() == LegacyEntry.GENERIC_PROXIMITY;
        OfficialWidgetWakePolicy.WakeChannel channel =
                OfficialWidgetWakePolicy.resolveControlWakeChannel(
                        proximityEntry,
                        finished.entry() == LegacyEntry.PHONE_WIDGET,
                        jump.canWakeOffscreen(),
                        app.phoneVisible(),
                        app.widgets.isScreenInteractive(),
                        app.widgets.isKeyguardLocked(),
                        false);
        boolean shouldWake = OfficialWidgetWakePolicy.shouldWakeAndRefreshOnlyAfterControlNoFrameTimeout(
                app.brand.readOnly(),
                proximityEntry,
                finished.foregroundLaunch(),
                true,
                channel,
                isOfficialWakeOnCooldown(app.brand.packageName));
        if (!shouldWake) return false;
        String appName = externalCarApp();
        String pkg = app.brand.packageName;
        String progress = OfficialWidgetWakePolicy.formatRefreshWakeProgressNote(
                appName, OfficialWidgetWakePolicy.DormancyReason.NO_FRAME_TIMEOUT);
        boolean allowFgFallback = finished.entry() == LegacyEntry.PHONE_WIDGET
                && app.phoneVisible()
                && app.widgets.isScreenInteractive()
                && !app.widgets.isKeyguardLocked();
        return executeDormantWakeChannel(
                channel,
                pkg,
                appName,
                progress,
                allowFgFallback,
                () -> main.postDelayed(() -> {
                    if (app.widgets != null && app.brand != null && pkg.equals(app.brand.packageName)) {
                        app.widgets.nudgePrimaryProviderUpdate();
                        refreshInternal(false, true, (s, n, ev) -> app.changed());
                    }
                }, OfficialWidgetWakePolicy.WAKE_SETTLE_DELAY_MS),
                null);
    }

    private boolean proximityActiveForRefresh() {
        return (app.loadedCarKey() != null && app.loadedCarKey().running())
                || (app.lynkKey != null && app.lynkKey.run() != null)
                || (app.genericKey != null && app.genericKey.run() != null);
    }

    void refresh(GalaxyWidgets.RefreshResult result) {
        refreshInternal(false, proximityActiveForRefresh(), (state, note, evidence) -> result.accept(state, note));
    }

    void refreshWithEvidence(GalaxyWidgets.DetailedRefreshResult result) {
        refreshInternal(true, false, result);
    }

    private void refreshInternal(boolean userInitiatedForeground,
                                 boolean proximityRefresh,
                                 GalaxyWidgets.DetailedRefreshResult result) {
        if (app.widgets == null) {
            result.accept("blocked", "请先选择车辆品牌");
            return;
        }
        if (pendingDormantControlWake != null
                || inFlight.block(null, true) != ControlDispatches.Block.NONE) {
            result.accept("cached", ControlPause.DISPATCH.messageForBrand(app.brand));
            return;
        }
        app.trip.refresh(result,
                wrapped -> dispatchTripRefresh(userInitiatedForeground, proximityRefresh, wrapped));
    }

    private void dispatchTripRefresh(boolean userInitiatedForeground, boolean proximityRefresh,
                                     GalaxyWidgets.DetailedRefreshResult result) {
        PowerManager.WakeLock refreshWakeLock = acquireScreenOffRefreshWakeLock();
        if (refreshWakeLock == null) {
            app.widgets.refreshWithEvidence(result, userInitiatedForeground, proximityRefresh);
            return;
        }
        app.widgets.refreshWithEvidence((state, note, evidence) -> {
            releaseWakeLockQuietly(refreshWakeLock);
            result.accept(state, note, evidence);
        }, userInitiatedForeground, proximityRefresh);
    }
}
