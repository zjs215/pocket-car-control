package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcel;
import android.provider.Settings;

import java.util.function.Consumer;

/**
 * Policy and user-facing copy for brands whose official widget control button requires bringing
 * the official app into the foreground (either directly via {@code PendingIntent.getActivity} or
 * after queueing a widget {@code BroadcastReceiver} command into a Flutter/Activity engine).
 *
 * <p>Foreground launch is always opt-in via user settings so pure background-broadcast brands are
 * completely unaffected. When enabled, widget clicks inject Android 14+ BAL opt-in options and
 * follow up with an active launcher handoff so queued commands (e.g. Chery / Exeed)
 * execute immediately without requiring the user to manually tap the official app icon.
 */
final class ForegroundLaunchPolicy {
    static final long WAKE_LOCK_TIMEOUT_MS = 2_500L;
    static final long RELAY_TIMEOUT_MS = 12_000L;
    static final long POST_CLICK_LAUNCH_DELAY_MS = 180L;
    static final int LAUNCH_INTENT_FLAGS =
            Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED;

    static final String FEATURE_TAG = "需跳官方App（解锁/语音）";
    static final String CONFIRM_CONDITION_COPY =
            "需跳转官方 App 执行（请在授权确认中开启「允许跳转官方 App 执行」，手机解锁状态下配合语音或快捷磁贴即可控车）";
    static final String PERMISSION_HINT =
            "前台跳转执行：建议亮屏解锁时使用（快捷磁贴/语音最稳；息屏锁屏下手环/手表可能受系统限制）。"
                    + "需授予后台弹出界面/悬浮窗权限；开启手环/手表蓝牙解锁更易免密直达。";
    static final String UNNECESSARY_FOREGROUND_DISABLE_HINT =
            "可在手机「车控授权 → 授权确认」关闭「允许跳转官方 App 执行」恢复锁屏静默直控";

    enum Readiness {
        READY,
        DISABLED,
        SCREEN_OFF,
        LOCKED
    }

    /** Classifies what target component an official widget button click actually invoked. */
    enum ClickTargetKind {
        DIRECT_ACTIVITY,
        BACKGROUND_COMPONENT,
        UNKNOWN
    }

    /**
     * Unified execution requirement for a {@code (brand, action, direction)} tuple shared across
     * authorization settings, wearables, voice, Quick Settings tiles, and Generic Bluetooth Key.
     *
     * <p>Separates "must launch foreground" ({@code declaredForeground}) from "user allowed
     * foreground jump" ({@code userSwitchEnabled}). When a brand declares fine-grained action or
     * direction rules ({@code hasActionLevelForegroundRules() && !brandGlobalForeground}), enabling
     * the permission switch unlocks the foreground-required actions while keeping verified
     * background actions silent on the lockscreen.
     */
    record ExecutionDecision(
            boolean declaredForeground,
            boolean officialAppConfirm,
            boolean effectiveForegroundLaunch,
            boolean unnecessaryUserForegroundOverride) {

        boolean requiresForegroundGate() {
            return declaredForeground || effectiveForegroundLaunch;
        }

        boolean deferUntilUnlocked() {
            return effectiveForegroundLaunch || officialAppConfirm;
        }
    }

    static boolean requiresXiaomiOfficialConfirm(String brandId, CarAction action, ControlDirection direction) {
        return "XIAOMI".equals(brandId)
                && (action == CarAction.UNLOCK
                        || (action == CarAction.LOCK && direction == ControlDirection.UNLOCK));
    }

    static ExecutionDecision resolveExecution(BrandConfig brand,
                                              CarAction action,
                                              ControlDirection direction,
                                              boolean userForegroundSwitchEnabled) {
        if (brand == null) {
            return new ExecutionDecision(false, false, false, false);
        }
        boolean officialConfirm = requiresXiaomiOfficialConfirm(brand.id, action, direction);
        if (brand.controls == null) {
            return new ExecutionDecision(false, officialConfirm, false, false);
        }
        boolean brandGlobal = brand.controls.foregroundLaunch();
        boolean hasFineRules = brand.controls.hasActionLevelForegroundRules();
        boolean declared = brand.controls.requiresForegroundForAction(action, direction);
        boolean manualGlobalOverride = !brandGlobal && !hasFineRules && userForegroundSwitchEnabled;
        boolean effectiveFg = (declared && userForegroundSwitchEnabled) || manualGlobalOverride;
        return new ExecutionDecision(declared, officialConfirm, effectiveFg, manualGlobalOverride);
    }

    static boolean brandRequiresForegroundForLockOrUnlock(BrandConfig brand) {
        if (brand == null || brand.controls == null) return false;
        if (brand.controls.foregroundLaunch()) return true;
        return brand.controls.requiresForegroundForAction(CarAction.LOCK, ControlDirection.LOCK)
                || brand.controls.requiresForegroundForAction(CarAction.LOCK, ControlDirection.UNLOCK)
                || brand.controls.requiresForegroundForAction(CarAction.UNLOCK, ControlDirection.UNLOCK);
    }

    private ForegroundLaunchPolicy() {}

    static boolean defaultEnabled() {
        return false;
    }

    static boolean shouldResetOnSeamlessDirectControl(boolean brandDeclaresForeground) {
        return !brandDeclaresForeground;
    }

    static boolean isForegroundFeatureTag(String label) {
        return label != null && label.startsWith("需跳官方App");
    }

    static boolean requiresForegroundGate(boolean brandDeclaresForeground, boolean foregroundLaunchEnabled) {
        return brandDeclaresForeground || foregroundLaunchEnabled;
    }

    static Readiness checkReadiness(boolean enabled, boolean screenInteractive, boolean keyguardLocked) {
        if (!enabled) return Readiness.DISABLED;
        if (!screenInteractive) return Readiness.SCREEN_OFF;
        if (keyguardLocked) return Readiness.LOCKED;
        return Readiness.READY;
    }

    static boolean shouldBlock(Readiness readiness) {
        return readiness == Readiness.DISABLED;
    }

    static boolean needsWakeAttempt(Readiness readiness) {
        return readiness == Readiness.SCREEN_OFF || readiness == Readiness.LOCKED;
    }

    static boolean shouldBlockDispatch(boolean brandDeclaresForeground,
                                       boolean foregroundLaunchEnabled,
                                       boolean screenInteractive,
                                       boolean keyguardLocked) {
        return requiresForegroundGate(brandDeclaresForeground, foregroundLaunchEnabled)
                && shouldBlock(checkReadiness(foregroundLaunchEnabled, screenInteractive, keyguardLocked));
    }

    static boolean needsDispatchWakeAttempt(boolean brandDeclaresForeground,
                                            boolean foregroundLaunchEnabled,
                                            boolean screenInteractive,
                                            boolean keyguardLocked) {
        return requiresForegroundGate(brandDeclaresForeground, foregroundLaunchEnabled)
                && needsWakeAttempt(checkReadiness(foregroundLaunchEnabled, screenInteractive, keyguardLocked));
    }

    static boolean shouldActivelyLaunchOfficialApp(boolean foregroundLaunchEnabled,
                                                   boolean widgetClicked,
                                                   boolean delegatedToQuickTile) {
        return foregroundLaunchEnabled && widgetClicked && !delegatedToQuickTile;
    }

    static boolean shouldDeferClickUntilUnlocked(boolean foregroundLaunchEnabled,
                                                 boolean delegatedToQuickTile,
                                                 boolean keyguardLocked) {
        return foregroundLaunchEnabled && !delegatedToQuickTile && keyguardLocked;
    }

    static boolean shouldSupplementLauncherIntent(boolean foregroundLaunchEnabled,
                                                  boolean widgetClicked,
                                                  boolean delegatedToQuickTile,
                                                  boolean sawActivityIntentSender) {
        return shouldSupplementLauncherIntent(
                foregroundLaunchEnabled,
                widgetClicked,
                delegatedToQuickTile,
                sawActivityIntentSender ? ClickTargetKind.DIRECT_ACTIVITY : ClickTargetKind.BACKGROUND_COMPONENT);
    }

    static boolean shouldSupplementLauncherIntent(boolean foregroundLaunchEnabled,
                                                  boolean widgetClicked,
                                                  boolean delegatedToQuickTile,
                                                  ClickTargetKind clickKind) {
        return shouldActivelyLaunchOfficialApp(foregroundLaunchEnabled, widgetClicked, delegatedToQuickTile)
                && clickKind == ClickTargetKind.BACKGROUND_COMPONENT;
    }

    static boolean shouldCollapseAndLaunchFromQuickTile(boolean foregroundLaunchEnabled, String dispatchState) {
        return shouldCollapseAndLaunchFromQuickTile(
                foregroundLaunchEnabled, dispatchState, ClickTargetKind.BACKGROUND_COMPONENT);
    }

    static boolean shouldCollapseAndLaunchFromQuickTile(boolean foregroundLaunchEnabled,
                                                        String dispatchState,
                                                        ClickTargetKind clickKind) {
        return foregroundLaunchEnabled
                && "dispatched".equals(dispatchState)
                && clickKind == ClickTargetKind.BACKGROUND_COMPONENT;
    }

    static String unknownClickTargetNote(String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "已触发官方小组件，请在" + name + "界面核对结果";
    }

    static boolean shouldPromptOverlayPermissionOnSave(boolean launchSettingChanged,
                                                       boolean foregroundLaunchEnabled,
                                                       boolean overlayPermissionGranted) {
        return launchSettingChanged && foregroundLaunchEnabled && !overlayPermissionGranted;
    }

    static boolean shouldPostFallbackNoticeAfterLaunchAttempt(boolean launchedViaForegroundRelay,
                                                              boolean appVisible,
                                                              boolean overlayGranted,
                                                              boolean launchThrewException) {
        if (launchThrewException) return true;
        return !launchedViaForegroundRelay && !appVisible && !overlayGranted;
    }

    static int requiredLaunchFlags() {
        return LAUNCH_INTENT_FLAGS;
    }

    static Intent prepareOfficialLaunchIntent(Intent baseLauncherIntent) {
        if (baseLauncherIntent == null) return null;
        Intent prepared = new Intent(baseLauncherIntent);
        if (Intent.ACTION_MAIN.equals(prepared.getAction())) {
            prepared.addCategory(Intent.CATEGORY_LAUNCHER);
        }
        prepared.addFlags(LAUNCH_INTENT_FLAGS);
        return prepared;
    }

    @SuppressWarnings("deprecation")
    static int backgroundActivityStartModeForSdk(int sdkInt) {
        if (sdkInt >= 36) {
            return ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS;
        }
        if (sdkInt >= 34) {
            return ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
        }
        return ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_SYSTEM_DEFINED;
    }

    /**
     * Sender-side BAL opt-in bundle for sending an existing {@link PendingIntent} /
     * {@link IntentSender} (e.g. {@code Context.startIntentSender} or widget configure launch).
     *
     * <p>Must NEVER be passed into {@code PendingIntent.getActivity(..., options)}, where Android
     * {@code targetSdk >= 35} enforces {@code PENDING_INTENT_OPTIONS_CHECK} and throws
     * {@code IllegalArgumentException}. Use
     * {@link #pendingIntentCreatorBackgroundActivityLaunchOptions()} when creating a
     * {@link PendingIntent}.
     */
    static Bundle backgroundActivityLaunchOptions() {
        if (Build.VERSION.SDK_INT < 34) {
            return null;
        }
        return ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                        backgroundActivityStartModeForSdk(Build.VERSION.SDK_INT))
                .toBundle();
    }

    /**
     * Creator-side BAL opt-in bundle for creating an Activity {@link PendingIntent} via
     * {@code PendingIntent.getActivity(context, requestCode, intent, flags, options)}.
     */
    static Bundle pendingIntentCreatorBackgroundActivityLaunchOptions() {
        if (Build.VERSION.SDK_INT < 34) {
            return null;
        }
        return ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                        backgroundActivityStartModeForSdk(Build.VERSION.SDK_INT))
                .toBundle();
    }

    static Bundle mergeBackgroundActivityLaunchOptions(Bundle existingOptions) {
        Bundle bal = backgroundActivityLaunchOptions();
        if (bal == null) return existingOptions;
        if (existingOptions == null) return bal;
        Bundle merged = new Bundle(existingOptions);
        merged.putAll(bal);
        return merged;
    }

    static boolean isActivityPendingIntent(Boolean pendingIntentIsActivity) {
        return Boolean.TRUE.equals(pendingIntentIsActivity);
    }

    static ClickTargetKind classifyPendingIntentTarget(Boolean pendingIntentIsActivity, int sdkInt) {
        if (sdkInt < Build.VERSION_CODES.S || pendingIntentIsActivity == null) {
            return ClickTargetKind.UNKNOWN;
        }
        return pendingIntentIsActivity ? ClickTargetKind.DIRECT_ACTIVITY : ClickTargetKind.BACKGROUND_COMPONENT;
    }

    static ClickTargetKind classifyIntentSender(IntentSender sender) {
        if (sender == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return ClickTargetKind.UNKNOWN;
        }
        Parcel parcel = Parcel.obtain();
        try {
            IntentSender.writeIntentSenderOrNullToParcel(sender, parcel);
            parcel.setDataPosition(0);
            PendingIntent pendingIntent = PendingIntent.readPendingIntentOrNullFromParcel(parcel);
            if (pendingIntent == null) {
                return ClickTargetKind.UNKNOWN;
            }
            return classifyPendingIntentTarget(pendingIntent.isActivity(), Build.VERSION.SDK_INT);
        } catch (RuntimeException ignored) {
            return ClickTargetKind.UNKNOWN;
        } finally {
            parcel.recycle();
        }
    }

    /**
     * Checks whether a widget {@link IntentSender} intercepted in {@code Context.startIntentSender}
     * actually launches an {@link Activity} (vs. {@code PendingIntent.getBroadcast} /
     * {@code getService}, which Android {@code RemoteViews} also dispatches via
     * {@code Context.startIntentSender}).
     */
    static boolean isActivityIntentSender(IntentSender sender) {
        return classifyIntentSender(sender) == ClickTargetKind.DIRECT_ACTIVITY;
    }

    static boolean canDrawOverlays(Context context) {
        return context != null && Settings.canDrawOverlays(context);
    }

    static void openOverlayPermissionSettings(Activity activity, Consumer<String> toast) {
        if (activity == null) return;
        Intent overlay = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivity(overlay);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            VendorKeepAlive.openApplicationDetails(activity, toast);
        }
    }

    static String overlayPermissionStatusCopy(boolean overlayGranted, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (overlayGranted) {
            return "后台自动拉起权限：悬浮窗已开启（小米/vivo/OPPO 等系统请同时允许口袋车控与" + name + "「后台弹出界面」）";
        }
        return "后台自动拉起权限：未开启悬浮窗（语音或手表在后台触发后无法自动拉起" + name + "，请点击下方按钮开启）";
    }

    static String overlayPermissionPromptMessage(String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "要在米家语音或手环/手表控车时自动拉起「" + name + "」完成发包（免去手动点开官方 App），请授予口袋车控「显示在其他应用上层（悬浮窗）」权限。\n\n"
                + "若使用小米澎湃/MIUI、vivo OriginOS 或 OPPO ColorOS，请同时在系统应用权限中允许口袋车控与" + name + "「后台弹出界面」。";
    }

    static String blockedHint(Readiness readiness, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return switch (readiness) {
            case DISABLED -> "该操作会跳转" + name + "前台执行，请在授权确认中开启「允许跳转官方 App 执行」";
            case SCREEN_OFF, LOCKED, READY -> "";
        };
    }

    static String wearBlockedHint(Readiness readiness, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return switch (readiness) {
            case DISABLED -> "未发送：需跳" + name + "执行，请在手机开启「允许跳转官方 App 执行」";
            case SCREEN_OFF, LOCKED, READY -> "";
        };
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean userForegroundSwitchEnabled,
                                     String appName) {
        return prepareBlockedHint(brand, action, direction, true, userForegroundSwitchEnabled, appName, false);
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean directionResolved,
                                     boolean userForegroundSwitchEnabled,
                                     String appName,
                                     boolean forWearable) {
        if (brand == null || brand.controls == null) return "";
        boolean definitivelyDeclared = directionResolved || direction != null
                ? brand.controls.requiresForegroundForAction(action, direction)
                : brand.controls.requiresForegroundForAction(action);
        if (!definitivelyDeclared) return "";
        ExecutionDecision decision = resolveExecution(brand, action, direction, userForegroundSwitchEnabled);
        if (!decision.requiresForegroundGate()) return "";
        Readiness readiness = checkReadiness(decision.effectiveForegroundLaunch(), true, false);
        if (!shouldBlock(readiness)) return "";
        return forWearable ? wearBlockedHint(readiness, appName) : blockedHint(readiness, appName);
    }

    static String settingsHint(boolean brandDeclares, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (brandDeclares) {
            return "该品牌官方小组件需跳转" + name + "前台执行（默认关闭）。"
                    + PERMISSION_HINT + " 若无状态回传，请以官方 App 为准。";
        }
        return "默认关闭（纯后台广播车型无需开启；开启后锁屏控车将需解锁手机确认，可在「车控授权 → 授权确认」关闭恢复锁屏静默直控）。"
                + PERMISSION_HINT;
    }

    static String dispatchedNote(String appName) {
        return dispatchedNote(appName, false);
    }

    static String dispatchedNote(String appName, boolean wakeAttempt) {
        if (wakeAttempt) {
            return "已在锁屏下尝试转交执行，若未生效请解锁手机核对";
        }
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "已尝试跳转" + name + "前台执行，请在官方界面核对结果";
    }

    static String dispatchedNote(String appName, boolean wakeAttempt, boolean canDisableInAuthSettings) {
        String base = dispatchedNote(appName, wakeAttempt);
        if (!canDisableInAuthSettings) return base;
        return base + "（" + UNNECESSARY_FOREGROUND_DISABLE_HINT + "）";
    }

    static String timeoutNote(String appName) {
        return timeoutNote(appName, false);
    }

    static String timeoutNote(String appName, boolean wakeAttempt) {
        if (wakeAttempt) {
            return "已在锁屏下尝试转交执行，若未生效请解锁手机核对";
        }
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "已跳转" + name + "前台执行，暂未收到小组件状态回传，请以官方 App 为准";
    }
}
