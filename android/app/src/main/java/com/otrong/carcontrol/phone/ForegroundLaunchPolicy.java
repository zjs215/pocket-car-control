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
     * Declarative foreground/background execution policy in {@code .brandpack} controls:
     * <ul>
     *   <li>{@link #AUTO}: Default when {@code executionMode} is omitted (and {@code foregroundLaunch}
     *       is {@code false}) or explicitly {@code "auto"}. Enables zero-click {@code PendingIntent}
     *       probing and first-click {@code WidgetClickContext} runtime learning.</li>
     *   <li>{@link #BACKGROUND}: Explicit {@code "executionMode": "background"} opt-out locking pure
     *       background broadcast semantics without runtime Activity promotion.</li>
     *   <li>{@link #FOREGROUND}: Explicit {@code "foregroundLaunch": true} or
     *       {@code "executionMode": "foreground"} static foreground requirement.</li>
     * </ul>
     */
    enum ExecutionMode {
        AUTO("auto"),
        BACKGROUND("background"),
        FOREGROUND("foreground");

        final String id;

        ExecutionMode(String id) {
            this.id = id;
        }

        static ExecutionMode fromIdOrNull(String raw) {
            if (raw == null) return null;
            for (ExecutionMode mode : values()) {
                if (mode.id.equals(raw)) {
                    return mode;
                }
            }
            return null;
        }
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

    static boolean requiresTailgOfficialConfirm(String brandId, CarAction action) {
        return "TAILG".equals(brandId) && action != null;
    }

    static boolean requiresOfficialAppManualConfirm(String brandId, CarAction action, ControlDirection direction) {
        return requiresXiaomiOfficialConfirm(brandId, action, direction)
                || requiresTailgOfficialConfirm(brandId, action);
    }

    static boolean requiresOfficialAppManualConfirm(BrandConfig brand, CarAction action, ControlDirection direction) {
        if (brand == null) return false;
        if (requiresOfficialAppManualConfirm(brand.id, action, direction)) {
            return true;
        }
        return brand.controls != null && brand.controls.requiresOfficialAppManualConfirm(action, direction);
    }

    static ExecutionDecision resolveExecution(BrandConfig brand,
                                              CarAction action,
                                              ControlDirection direction,
                                              boolean userForegroundSwitchEnabled) {
        return resolveExecution(brand, action, direction, userForegroundSwitchEnabled, null);
    }

    static ExecutionDecision resolveExecution(BrandConfig brand,
                                              CarAction action,
                                              ControlDirection direction,
                                              boolean userForegroundSwitchEnabled,
                                              LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null) {
            return new ExecutionDecision(false, false, false, false);
        }
        boolean officialConfirm = requiresOfficialAppManualConfirm(brand, action, direction);
        if (brand.controls == null) {
            return new ExecutionDecision(false, officialConfirm, false, false);
        }
        boolean learnedGlobal = learned != null && learned.requiresGlobalForeground();
        boolean learnedFine = learned != null && learned.hasActionSpecificLearnedRules();
        boolean learnedForAction = learned != null && learned.requiresForegroundFor(action);
        boolean suspectQueued = learned != null && learned.suspectQueuedBroadcast();

        boolean brandGlobal = brand.controls.foregroundLaunch() || learnedGlobal;
        boolean hasFineRules = brand.controls.hasActionLevelForegroundRules() || learnedFine;
        boolean declared = brand.controls.requiresForegroundForAction(action, direction) || learnedForAction;
        boolean manualGlobalOverride = !brandGlobal && !hasFineRules && !suspectQueued && userForegroundSwitchEnabled;
        boolean effectiveFg = (declared && userForegroundSwitchEnabled)
                || (suspectQueued && userForegroundSwitchEnabled)
                || manualGlobalOverride;
        return new ExecutionDecision(declared, officialConfirm, effectiveFg, manualGlobalOverride);
    }

    static boolean brandRequiresForegroundJump(BrandConfig brand) {
        return brandRequiresForegroundJump(brand, null);
    }

    static boolean brandRequiresForegroundJump(BrandConfig brand,
                                               LearnedExecutionStore.BrandSnapshot learned) {
        return brand != null
                && brand.controls != null
                && (brand.controls.foregroundLaunch()
                        || brand.controls.hasActionLevelForegroundRules()
                        || (learned != null && learned.requiresAnyForegroundJump()));
    }

    static boolean shouldWarnMissingForegroundLaunchOnSave(BrandConfig brand,
                                                           boolean jumpSwitchEnabled,
                                                           boolean foregroundLaunchEnabled) {
        return shouldWarnMissingForegroundLaunchOnSave(brand, jumpSwitchEnabled, foregroundLaunchEnabled, null);
    }

    static boolean shouldWarnMissingForegroundLaunchOnSave(BrandConfig brand,
                                                           boolean jumpSwitchEnabled,
                                                           boolean foregroundLaunchEnabled,
                                                           LearnedExecutionStore.BrandSnapshot learned) {
        return jumpSwitchEnabled
                && !foregroundLaunchEnabled
                && brandRequiresForegroundJump(brand, learned);
    }

    static boolean brandRequiresForegroundForLockOrUnlock(BrandConfig brand) {
        return brandRequiresForegroundForLockOrUnlock(brand, null);
    }

    static boolean brandRequiresForegroundForLockOrUnlock(BrandConfig brand,
                                                          LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand.controls == null) return false;
        if (brand.controls.foregroundLaunch()) return true;
        if (learned != null && learned.requiresForegroundForLockOrUnlock()) return true;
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

    /**
     * Explicit, non-silent UI linkage check when the user turns on "Shizuku 增强模式" while
     * "允许跳转官方 App 执行" is currently unchecked. Pure background-broadcast brands (such as
     * BYD, Arcfox, Changan UNI, Deepal, and Geely Galaxy) must never be induced to link-enable
     * foreground launch; instead they receive an explicit background silent direct-control notice.
     */
    static boolean isShizukuVirtualRelayActive(ShizukuJump.PrereqSnapshot shizuku) {
        return shizuku != null && shizuku.jumpSwitchEnabled() && shizuku.isReady();
    }

    static boolean shouldWarnMissingForegroundLaunchOnSave(BrandConfig brand,
                                                           boolean jumpSwitchEnabled,
                                                           boolean foregroundLaunchEnabled,
                                                           boolean shizukuReady) {
        if (shizukuReady && brand != null && !"TAILG".equals(brand.id)) {
            return false;
        }
        return shouldWarnMissingForegroundLaunchOnSave(brand, jumpSwitchEnabled, foregroundLaunchEnabled);
    }

    static boolean shouldPromptForegroundLinkageOnJumpEnable(BrandConfig brand,
                                                             boolean jumpSwitchChecked,
                                                             boolean foregroundSwitchChecked) {
        return shouldPromptForegroundLinkageOnJumpEnable(
                brandRequiresForegroundJump(brand), jumpSwitchChecked, foregroundSwitchChecked);
    }

    static boolean shouldPromptForegroundLinkageOnJumpEnable(BrandConfig brand,
                                                             boolean jumpSwitchChecked,
                                                             boolean foregroundSwitchChecked,
                                                             ShizukuJump.PrereqSnapshot shizuku) {
        if (shizuku != null && shizuku.isReady() && brand != null && !"TAILG".equals(brand.id)) {
            return false;
        }
        return shouldPromptForegroundLinkageOnJumpEnable(brand, jumpSwitchChecked, foregroundSwitchChecked);
    }

    static boolean shouldPromptForegroundLinkageOnJumpEnable(boolean brandRequiresForeground,
                                                             boolean jumpSwitchChecked,
                                                             boolean foregroundSwitchChecked) {
        return brandRequiresForeground && jumpSwitchChecked && !foregroundSwitchChecked;
    }

    static boolean shouldShowSilentBrandDirectControlNoticeOnJumpEnable(BrandConfig brand,
                                                                        boolean jumpSwitchChecked) {
        return shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                brandRequiresForegroundJump(brand), jumpSwitchChecked);
    }

    static boolean shouldShowSilentBrandDirectControlNoticeOnJumpEnable(boolean brandRequiresForeground,
                                                                        boolean jumpSwitchChecked) {
        return !brandRequiresForeground && jumpSwitchChecked;
    }

    static String silentBrandDirectControlNoticeTitle() {
        return "当前车型原生支持后台静默直控";
    }

    static String silentBrandDirectControlNoticeMessage(String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "当前车型" : appName.trim();
        return "「" + name + "」当前车型原生支持后台静默直控，无需开启跳转或临时屏接力（保持关闭即可在锁屏、穿戴与语音场景静默直控）。\n\n"
                + "下方弱网加速、控后自动冻结与熄屏音量键盲操仍可独立开启使用。";
    }

    static String jumpForegroundLinkagePromptTitle() {
        return "需同时开启「允许跳转官方 App 执行」";
    }

    static String jumpForegroundLinkagePromptMessage(boolean brandRequiresForeground,
                                                     String appName,
                                                     ShizukuJump.PrereqSnapshot shizuku) {
        if (!brandRequiresForeground) {
            return silentBrandDirectControlNoticeMessage(appName);
        }
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        String shizukuSummary = shizuku == null
                ? "待检查"
                : (shizuku.state().shortLabel() + "（" + shizuku.state().actionHint() + "）");
        return "Shizuku 增强模式仅在允许跳转「" + name + "」的前提下生效，用于锁屏息屏时通过临时屏幕转交指令（保留原有确认，不保存任何密码）。\n\n"
                + "当前 Shizuku 状态：" + shizukuSummary + "\n\n"
                + "完整前置步骤：\n"
                + "1. 开启「允许跳转官方 App 执行」；\n"
                + "2. 安装并启动 Shizuku 服务（无线调试 / ADB 模式）；\n"
                + "3. 在 Shizuku 中授权「口袋车控」，开启「Shizuku 增强模式」并点击保存；\n"
                + "4. 为「口袋车控」与「" + name + "」同时开启系统「锁屏显示」和「后台弹出界面」（及悬浮窗、后台无限制/允许自启动；"
                + "ColorOS 路径：设置 → 应用 → 应用管理 → 对应应用 → 权限管理 → 锁屏显示 / 后台弹出界面）。\n\n"
                + "是否现在同步勾选「允许跳转官方 App 执行」？（点击授权确认页「保存」后正式生效）";
    }

    static String lockedFallbackNoteWithShizukuHint(String baseQueuedNote,
                                                    boolean jumpSwitchEnabled,
                                                    boolean jumpEligible,
                                                    ShizukuJump.PrereqSnapshot shizuku) {
        String base = baseQueuedNote == null ? "" : baseQueuedNote;
        if (!jumpSwitchEnabled || !jumpEligible || shizuku == null || shizuku.isReady()) {
            return base;
        }
        return base + "（" + shizuku.state().watchBadge() + "，已转回解锁续跑）";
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

    static String compactOverlayStatusSummary(boolean overlayGranted, String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (overlayGranted) {
            return "悬浮窗已就绪 · 请确认双端已开「后台弹出界面」";
        }
        return "缺少悬浮窗与后台弹出权限，可能无法拉起" + name;
    }

    static String compactOverlayActionLabel(boolean overlayGranted) {
        return overlayGranted ? "去检查 ›" : "去开启 ›";
    }

    static String compactSettingsSubtitle(boolean brandDeclaresForeground,
                                          boolean switchEnabled,
                                          String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (brandDeclaresForeground) {
            return switchEnabled
                    ? "建议亮屏解锁使用，搭配穿戴蓝牙解锁可免密直达"
                    : ("该品牌需拉起" + name + "前台执行，关闭后无法控车");
        }
        return switchEnabled
                ? "纯后台车型建议关闭此项，以恢复锁屏静默直控"
                : "纯后台控车车型无需开启，保持关闭可锁屏静默直控";
    }

    static String compactMatrixRelayBanner(boolean brandRequiresAllRelay,
                                           boolean hasFineActionRules,
                                           boolean switchEnabled,
                                           String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (brandRequiresAllRelay) {
            return switchEnabled
                    ? "当前为前台跳转模式，锁屏触发将在解锁后自动接力执行"
                    : ("当前车型需拉起" + name + "控车，请开启下方「允许跳转官方 App 执行」");
        }
        if (!hasFineActionRules && switchEnabled) {
            return "已开启前台跳转（锁屏需解锁接力），纯后台车型关闭后可恢复静默直控";
        }
        return "";
    }

    static void applyShizukuRelaySheetState(boolean brandRequiresJump,
                                            boolean foregroundSwitchChecked,
                                            boolean harmonyNextContainer,
                                            String appName,
                                            ShizukuJump.PrereqSnapshot shizuku,
                                            PhoneUiKit.CompactSwitchRow launchSwitchRow,
                                            PhoneUiKit.HealthStatusBanner matrixRelayBanner) {
        if (harmonyNextContainer || !brandRequiresJump || "台铃智能".equals(appName)) {
            return;
        }
        if (!isShizukuVirtualRelayActive(shizuku)) {
            return;
        }
        if (launchSwitchRow != null) {
            launchSwitchRow.setSubtitle(foregroundSwitchChecked
                    ? "Shizuku 在线优先走后台虚拟屏，掉线时允许退回主屏解锁接力"
                    : "已由 Shizuku 后台虚拟屏无感接管（主屏跳转兜底已关闭）");
        }
        if (matrixRelayBanner != null) {
            String bannerCopy = foregroundSwitchChecked
                    ? "已启用 Shizuku 临时屏息屏直控（掉线时自动退回解锁接力兜底）"
                    : "已启用 Shizuku 临时屏无感直控（仅后台虚拟屏执行，不跳主屏）";
            matrixRelayBanner.update(PhoneUiKit.StatusTone.READY, bannerCopy, "", null);
            matrixRelayBanner.root.setVisibility(android.view.View.VISIBLE);
        }
    }

    static String overlayPermissionPromptMessage(String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return "要在米家语音或手环/手表控车时自动拉起「" + name + "」完成发包（免去手动点开官方 App），请授予口袋车控「显示在其他应用上层（悬浮窗）」权限。\n\n"
                + "若使用小米澎湃/MIUI、vivo OriginOS 或 OPPO ColorOS，请同时在系统应用权限中允许口袋车控与" + name + "「后台弹出界面」。";
    }

    static String blockedHint(Readiness readiness, String appName) {
        return blockedHint(readiness, appName, null);
    }

    static String blockedHint(Readiness readiness, String appName, ShizukuJump.PrereqSnapshot shizuku) {
        if (readiness != Readiness.DISABLED) return "";
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (!"台铃智能".equals(name) && isShizukuVirtualRelayActive(shizuku)) {
            return "";
        }
        if (shizuku == null) {
            return "该操作会跳转" + name + "前台执行，请在「授权确认」开启「允许跳转官方 App 执行」"
                    + "（如需锁屏息屏跳转，请同时安装并启动 Shizuku 服务、完成 ADB 授权并开启「Shizuku 增强模式」）";
        }
        String jumpToggleLabel = shizuku.jumpSwitchEnabled() ? "已开启" : "未开启";
        ShizukuJump.State state = shizuku.state();
        if (state == ShizukuJump.State.READY) {
            return "该操作需跳转" + name + "前台执行（当前允许跳转：未开启；Shizuku：已就绪，增强模式：" + jumpToggleLabel + "）。"
                    + "请在「授权确认」开启「允许跳转官方 App 执行」"
                    + (shizuku.jumpSwitchEnabled()
                            ? "并保存（锁屏跳转请同时确认口袋车控与" + name + "已开启「锁屏显示」和「后台弹出界面」）"
                            : "（如需锁屏息屏跳转，请同时开启「Shizuku 增强模式」并确认口袋车控与" + name + "已开启「锁屏显示」和「后台弹出界面」）");
        }
        return "该操作需跳转" + name + "前台执行（当前允许跳转：未开启；Shizuku：" + state.shortLabel()
                + "，增强模式：" + jumpToggleLabel + "）。前置步骤：1.在「授权确认」开启「允许跳转官方 App 执行」；"
                + "2.如需锁屏息屏跳转，请" + state.actionHint() + "并开启「Shizuku 增强模式」；"
                + "3.为口袋车控与" + name + "开启「锁屏显示」「后台弹出界面」及后台无限制";
    }

    static String wearBlockedHint(Readiness readiness, String appName) {
        return wearBlockedHint(readiness, appName, null);
    }

    static String wearBlockedHint(Readiness readiness, String appName, ShizukuJump.PrereqSnapshot shizuku) {
        if (readiness != Readiness.DISABLED) return "";
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (!"台铃智能".equals(name) && isShizukuVirtualRelayActive(shizuku)) {
            return "";
        }
        if (shizuku == null) {
            return "未发送：需跳" + name + "执行，请在手机开启「允许跳转官方 App 执行」"
                    + "（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）";
        }
        ShizukuJump.State state = shizuku.state();
        switch (state) {
            case NOT_INSTALLED:
                return "未发送：需跳" + name + "执行（Shizuku未安装）。请在手机开启「允许跳转官方 App 执行」；"
                        + "锁屏跳转需安装并启动 Shizuku、授权后开启增强模式";
            case NOT_RUNNING:
                return "未发送：需跳" + name + "执行（Shizuku未运行）。请在手机开启「允许跳转官方 App 执行」；"
                        + "锁屏跳转需启动 Shizuku 服务、授权后开启增强模式";
            case UNAUTHORIZED:
                return "未发送：需跳" + name + "执行（Shizuku未授权）。请在手机开启「允许跳转官方 App 执行」；"
                        + "锁屏跳转需在 Shizuku 授权口袋车控并开启增强模式";
            case READY:
                return shizuku.jumpSwitchEnabled()
                        ? "未发送：需跳" + name + "执行（Shizuku已就绪）。请在手机开启「允许跳转官方 App 执行」"
                        : "未发送：需跳" + name + "执行（Shizuku已就绪/增强未开）。请在手机开启「允许跳转官方 App 执行」及「Shizuku 增强模式」";
            default:
                return "未发送：需跳" + name + "执行（" + state.watchBadge() + "）。请在手机开启「允许跳转官方 App 执行」"
                        + "（" + state.actionHint() + "）";
        }
    }

    static final String WEAR_FOREGROUND_BLOCKED_TILE_HINT = "需开允许跳转";

    static String wearStatusForegroundBlockNotice(
            BrandConfig brand,
            boolean userForegroundSwitchEnabled,
            String appName,
            ShizukuJump.PrereqSnapshot shizuku,
            LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand.controls == null) return "";
        boolean globalDeclared = brand.controls.foregroundLaunch()
                || (learned != null && learned.requiresGlobalForeground());
        if (!globalDeclared || userForegroundSwitchEnabled) return "";
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (!"台铃智能".equals(name) && isShizukuVirtualRelayActive(shizuku)) {
            return "";
        }
        return "需跳" + name + "执行，请在手机「车控授权」开启「允许跳转官方 App 执行」";
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean userForegroundSwitchEnabled,
                                     String appName) {
        return prepareBlockedHint(brand, action, direction, true, userForegroundSwitchEnabled, appName, false, null);
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean directionResolved,
                                     boolean userForegroundSwitchEnabled,
                                     String appName,
                                     boolean forWearable) {
        return prepareBlockedHint(
                brand, action, direction, directionResolved, userForegroundSwitchEnabled, appName, forWearable, null);
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean directionResolved,
                                     boolean userForegroundSwitchEnabled,
                                     String appName,
                                     boolean forWearable,
                                     ShizukuJump.PrereqSnapshot shizuku) {
        return prepareBlockedHint(
                brand, action, direction, directionResolved, userForegroundSwitchEnabled,
                appName, forWearable, shizuku, null);
    }

    static String prepareBlockedHint(BrandConfig brand,
                                     CarAction action,
                                     ControlDirection direction,
                                     boolean directionResolved,
                                     boolean userForegroundSwitchEnabled,
                                     String appName,
                                     boolean forWearable,
                                     ShizukuJump.PrereqSnapshot shizuku,
                                     LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand.controls == null) return "";
        boolean learnedRequires = learned != null && learned.requiresForegroundFor(action);
        boolean definitivelyDeclared = learnedRequires || (directionResolved || direction != null
                ? brand.controls.requiresForegroundForAction(action, direction)
                : brand.controls.requiresForegroundForAction(action));
        if (!definitivelyDeclared) return "";
        ExecutionDecision decision = resolveExecution(brand, action, direction, userForegroundSwitchEnabled, learned);
        if (!decision.requiresForegroundGate()) return "";
        Readiness readiness = checkReadiness(decision.effectiveForegroundLaunch(), true, false);
        if (!shouldBlock(readiness)) return "";
        return forWearable ? wearBlockedHint(readiness, appName, shizuku) : blockedHint(readiness, appName, shizuku);
    }

    static String autoLearnedForegroundBlockedNote(String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        return "已自动识别该操作需跳转" + name + "前台执行，请在「车控授权 → 授权确认」开启「允许跳转官方 App 执行」";
    }

    static String suspectQueuedBroadcastTimeoutHint(String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        return "若" + name + "小组件需唤醒主界面才处理指令，可在「车控授权 → 授权确认」开启「允许跳转官方 App 执行」自动接力";
    }

    static String compactSettingsSubtitle(boolean brandDeclaresForeground,
                                          boolean autoLearnedForeground,
                                          boolean suspectQueuedBroadcast,
                                          boolean switchEnabled,
                                          String appName) {
        String name = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        if (autoLearnedForeground && !brandDeclaresForeground) {
            return switchEnabled
                    ? ("已自动识别需拉起" + name + "执行 · 配合穿戴解锁或 Shizuku 可免密接力")
                    : ("已自动识别该组件需拉起" + name + "前台执行，请开启以支持控车接力");
        }
        if (suspectQueuedBroadcast && !brandDeclaresForeground) {
            return switchEnabled
                    ? ("已启用" + name + "前台唤醒接力 · 解决后台广播挂起无响应")
                    : ("检测到后台广播连续无响应，可开启此项尝试拉起" + name + "接力执行");
        }
        return compactSettingsSubtitle(brandDeclaresForeground, switchEnabled, appName);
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
