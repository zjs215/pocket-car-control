package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Hardware rear-display tracker, HyperOS / {@code com.xiaomi.subscreencenter} readiness inspector,
 * direct settings jumper, and interactive Xiaomi 17 Pro / 18 Pro system app-card &amp; rear-camera
 * face-recognition guide.
 */
final class XiaomiRearDisplayHelper implements DisplayManager.DisplayListener {

    private static final int MIUI_OP_AUTO_START = 10008;
    private static final String DISPLAY_CATEGORY_ALL_INCLUDING_DISABLED =
            "android.hardware.display.category.ALL_INCLUDING_DISABLED";
    private static final Uri FOCUS_PROVIDER_URI = Uri.parse("content://miui.statusbar.notification.public");
    private static final ComponentName MIUI_AUTOSTART_COMPONENT = new ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity");

    private static final String[] MARKET_NAME_SYSTEM_PROPS = {
            "ro.product.marketname",
            "ro.product.odm.marketname",
            "ro.product.vendor.marketname"
    };

    private static final String[] SUBSCREEN_SETTINGS_ACTIONS = {
            "miui.intent.action.SUBSCREEN_SETTINGS",
            "com.xiaomi.subscreencenter.action.SUBSCREEN_SETTINGS",
            "com.xiaomi.subscreencenter.action.SETTINGS"
    };

    private static final ComponentName[] KNOWN_SUBSCREEN_SETTINGS_COMPONENTS = {
            new ComponentName("com.xiaomi.subscreencenter", "com.xiaomi.subscreencenter.settings.SubScreenSettingsActivity"),
            new ComponentName("com.xiaomi.subscreencenter", "com.xiaomi.subscreencenter.SubScreenSettingsActivity"),
            new ComponentName("com.android.settings", "com.android.settings.SubScreenSettings")
    };

    enum IssueActionKind {
        NONE,
        INSTALL_SYSTEM_APP_CARD,
        REPOST_CARD,
        OPEN_APP_NOTIFICATIONS,
        OPEN_CHANNEL_SETTINGS,
        OPEN_SUBSCREEN_SETTINGS,
        OPEN_TROUBLESHOOTING_GUIDE
    }

    record EnvironmentHealth(
            boolean isXiaomiDevice,
            boolean isXiaomi17Series,
            boolean hasHardwareRearDisplay,
            int rearDisplayId,
            boolean rearDisplayActive,
            boolean notificationsAllowed,
            boolean channelAllowed,
            boolean channelImportanceAdequate,
            boolean channelLockscreenAllowed,
            Boolean focusAllowed,
            Boolean subScreenNotificationEnabled,
            Boolean autostartAllowed,
            boolean batteryUnrestricted,
            XiaomiRearScreenModel.SubScreenCenterStatus subScreenCenterStatus,
            long subScreenCenterVersionCode,
            String subScreenCenterVersionShort) {

        boolean channelReady() {
            return notificationsAllowed
                    && channelAllowed
                    && channelImportanceAdequate
                    && channelLockscreenAllowed;
        }

        boolean allCriticalReady() {
            return channelReady()
                    && !Boolean.FALSE.equals(focusAllowed)
                    && !Boolean.FALSE.equals(subScreenNotificationEnabled)
                    && subScreenCenterStatus != XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED
                    && !Boolean.FALSE.equals(autostartAllowed)
                    && batteryUnrestricted;
        }

        boolean hasDetectedRearBlocker() {
            return !notificationsAllowed
                    || !channelReady()
                    || Boolean.FALSE.equals(subScreenNotificationEnabled)
                    || subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED
                    || Boolean.FALSE.equals(focusAllowed);
        }

        String summaryLine() {
            StringBuilder sb = new StringBuilder();
            sb.append("通知 ").append(notificationsAllowed ? "✓" : "待开启");
            if (!notificationsAllowed || !channelReady() || hasHardwareRearDisplay) {
                sb.append(" · 锁屏渠道 ").append(channelReady() ? "✓" : "待开启");
            }
            if (focusAllowed != null) {
                sb.append(" · 主屏焦点 ").append(focusAllowed ? "✓" : "待开启");
            }
            if (subScreenNotificationEnabled != null) {
                sb.append(" · 背屏通知 ").append(subScreenNotificationEnabled ? "✓" : "待开启");
            }
            if (subScreenCenterStatus != XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED) {
                if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                    sb.append(" · 背屏组件 ").append(subScreenCenterVersionShort).append("(偏旧)");
                } else {
                    sb.append(" · 背屏组件 ✓");
                }
            }
            if (autostartAllowed != null) {
                sb.append(" · 自启动 ").append(autostartAllowed ? "✓" : "待开启");
            }
            sb.append(" · 省电 ").append(batteryUnrestricted ? "无限制✓" : "待设无限制");
            return sb.toString();
        }

        String systemCardSummaryLine(
                boolean systemCardRegistered,
                XiaomiRearEnhancementPolicy.RearLockAuthMode lockAuthMode) {
            XiaomiRearEnhancementPolicy.RearFaceAuthScene inferredScene =
                    lockAuthMode == XiaomiRearEnhancementPolicy.RearLockAuthMode.DIRECT_NO_FACE
                            ? XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF
                            : XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY;
            return systemCardSummaryLine(systemCardRegistered, inferredScene, lockAuthMode);
        }

        String systemCardSummaryLine(
                boolean systemCardRegistered,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene faceAuthScene,
                XiaomiRearEnhancementPolicy.RearLockAuthMode lockAuthMode) {
            StringBuilder sb = new StringBuilder();
            sb.append("系统应用卡 ").append(systemCardRegistered ? "已注册✓" : "待添加");
            if (faceAuthScene != null || lockAuthMode != null) {
                sb.append(" · ").append(XiaomiRearEnhancementPolicy.formatFaceAuthSummaryChip(
                        faceAuthScene, lockAuthMode));
            }
            if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                sb.append(" · 背屏组件 ").append(subScreenCenterVersionShort).append("(偏旧)");
            } else if (subScreenCenterStatus != XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED) {
                sb.append(" · 背屏组件 ✓");
            }
            if (autostartAllowed != null) {
                sb.append(" · 自启动 ").append(autostartAllowed ? "✓" : "待开启");
            }
            sb.append(" · 省电 ").append(batteryUnrestricted ? "无限制✓" : "待设无限制");
            return sb.toString();
        }

        IssueActionKind primarySystemCardIssueAction(boolean cardEnabled, boolean systemCardRegistered) {
            return primarySystemCardIssueAction(cardEnabled, systemCardRegistered, false);
        }

        IssueActionKind primarySystemCardIssueAction(
                boolean cardEnabled,
                boolean systemCardRegistered,
                boolean needsTemplateRefresh) {
            if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                return IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE;
            }
            if (cardEnabled && systemCardRegistered && needsTemplateRefresh
                    && (isXiaomiDevice || hasHardwareRearDisplay)) {
                return IssueActionKind.INSTALL_SYSTEM_APP_CARD;
            }
            if (cardEnabled && !systemCardRegistered && (isXiaomiDevice || hasHardwareRearDisplay)) {
                return IssueActionKind.INSTALL_SYSTEM_APP_CARD;
            }
            return IssueActionKind.NONE;
        }

        String primarySystemCardIssueBanner(boolean cardEnabled, boolean systemCardRegistered) {
            return primarySystemCardIssueBanner(cardEnabled, systemCardRegistered, false);
        }

        String primarySystemCardIssueBanner(
                boolean cardEnabled,
                boolean systemCardRegistered,
                boolean needsTemplateRefresh) {
            if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                return "检测到本机背屏组件版本较旧（" + subScreenCenterVersionShort
                        + "），建议升级系统与背屏组件后添加系统应用卡 · 查看引导 ›";
            }
            if (cardEnabled && systemCardRegistered && needsTemplateRefresh
                    && (isXiaomiDevice || hasHardwareRearDisplay)) {
                return "检测到背屏应用卡模板已升级（支持多车即时切换） · 点此一键覆盖更新 ›";
            }
            if (cardEnabled && !systemCardRegistered && (isXiaomiDevice || hasHardwareRearDisplay)) {
                return "尚未添加至系统背屏 · 点此一键拉起详情页加入背屏「我的应用」 ›";
            }
            return "";
        }

        IssueActionKind primaryIssueAction(boolean cardEnabled, boolean shadeDismissed) {
            if (cardEnabled && shadeDismissed) {
                return IssueActionKind.REPOST_CARD;
            }
            if (!notificationsAllowed) {
                return IssueActionKind.OPEN_APP_NOTIFICATIONS;
            }
            if (!channelReady()) {
                return IssueActionKind.OPEN_CHANNEL_SETTINGS;
            }
            if (Boolean.FALSE.equals(subScreenNotificationEnabled)) {
                return IssueActionKind.OPEN_SUBSCREEN_SETTINGS;
            }
            if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                return IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE;
            }
            if (Boolean.FALSE.equals(focusAllowed)) {
                return IssueActionKind.OPEN_APP_NOTIFICATIONS;
            }
            if (cardEnabled && (isXiaomi17Series
                    || subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.TRANSITIONAL)) {
                return IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE;
            }
            return IssueActionKind.NONE;
        }

        String primaryIssueBanner(boolean cardEnabled, boolean shadeDismissed) {
            if (cardEnabled && shadeDismissed) {
                return "主屏常驻车控通知已被划掉，背屏卡片已暂停 · 点此立即重新推送 ›";
            }
            if (!notificationsAllowed) {
                return "应用通知权限未开启，无法投递原生背屏车控卡 · 点此开启 ›";
            }
            if (!channelAllowed) {
                return "「小米背屏常驻车控卡」通知渠道已被关闭 · 点此开启 ›";
            }
            if (!channelLockscreenAllowed || !channelImportanceAdequate) {
                return "「小米背屏常驻车控卡」渠道需开启澎湃「锁屏通知」权限 · 点此去开启 ›";
            }
            if (Boolean.FALSE.equals(subScreenNotificationEnabled)) {
                return "检测到系统「背屏通知」开关未开启，原生卡片模式将只显示时钟 · 点此去开启 ›";
            }
            if (subScreenCenterStatus == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
                return "检测到本机背屏组件版本较旧（" + subScreenCenterVersionShort
                        + "），小米 17 Pro 需升级系统与背屏组件后方可显示第三方卡片 · 查看引导 ›";
            }
            if (Boolean.FALSE.equals(focusAllowed)) {
                return "「主屏焦点通知」未开启，部分澎湃版本会联动拦截原生动态卡片 · 点此开启 ›";
            }
            if (cardEnabled && isXiaomi17Series) {
                return "小米 17 Pro 提示：原生卡片模式请核对「背屏通知渠道 → 锁屏通知」与「妙享背屏 → 背屏通知」（亦推荐切至零通知「系统应用卡」） · 排查引导 ›";
            }
            return "";
        }
    }

    private final Context appContext;
    private final DisplayManager displayManager;
    private final Handler mainHandler;
    private final Runnable onRearDisplayStateChanged;
    private final ExecutorService probeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xiaomi-rear-env");
        t.setDaemon(true);
        return t;
    });

    private volatile int matchedRearDisplayId = -1;
    private volatile int lastDisplayState = Display.STATE_UNKNOWN;
    private volatile int matchedRearWidthPx = XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX;
    private volatile int matchedRearHeightPx = XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX;
    private volatile int matchedRearDensityDpi = XiaomiRearScreenModel.STOCK_REAR_DENSITY_DPI;
    private volatile List<int[]> cachedRearCutoutRects = Collections.emptyList();
    private volatile Boolean cachedFocusAllowed;
    private volatile Boolean cachedMiuiKeyguardAllowed;
    private volatile long lastFocusProbeWallMs;
    private volatile SubScreenPackageProbe cachedSubScreenProbe;
    private volatile long lastSubScreenProbeWallMs;
    private volatile String cachedMarketName;
    private boolean registered;

    XiaomiRearDisplayHelper(Context context, Handler mainHandler, Runnable onRearDisplayStateChanged) {
        this.appContext = context.getApplicationContext();
        this.displayManager = this.appContext.getSystemService(DisplayManager.class);
        this.mainHandler = mainHandler == null ? new Handler(Looper.getMainLooper()) : mainHandler;
        this.onRearDisplayStateChanged = onRearDisplayStateChanged == null ? () -> {} : onRearDisplayStateChanged;
        applyHardwareProfileFallbackDimensions();
        refreshMatchedDisplay();
    }

    private void applyHardwareProfileFallbackDimensions() {
        XiaomiRearScreenModel.RearDeviceLensProfile hwProfile =
                XiaomiRearScreenModel.detectRearDeviceLensProfile(
                        Build.MODEL, resolveMarketName(), Build.DEVICE, 0, 0);
        matchedRearWidthPx = hwProfile.nativeWidthPx;
        matchedRearHeightPx = hwProfile.nativeHeightPx;
    }

    XiaomiRearScreenModel.RearDeviceLensProfile detectedHardwareLensProfile() {
        int dispW = matchedRearDisplayId > Display.DEFAULT_DISPLAY ? matchedRearWidthPx : 0;
        int dispH = matchedRearDisplayId > Display.DEFAULT_DISPLAY ? matchedRearHeightPx : 0;
        return XiaomiRearScreenModel.detectRearDeviceLensProfile(
                Build.MODEL, resolveMarketName(), Build.DEVICE, dispW, dispH);
    }

    void startListening() {
        if (registered || displayManager == null) return;
        registered = true;
        displayManager.registerDisplayListener(this, mainHandler);
        refreshMatchedDisplay();
        refreshFocusPermissionAsync(false, null);
    }

    void stopListening() {
        if (!registered || displayManager == null) return;
        registered = false;
        displayManager.unregisterDisplayListener(this);
    }

    boolean hasHardwareRearDisplay() {
        refreshMatchedDisplay();
        return matchedRearDisplayId > Display.DEFAULT_DISPLAY;
    }

    int rearDisplayId() {
        return matchedRearDisplayId;
    }

    int rearDisplayWidthPx() {
        return matchedRearWidthPx;
    }

    int rearDisplayHeightPx() {
        return matchedRearHeightPx;
    }

    int rearDisplayDensityDpi() {
        return matchedRearDensityDpi;
    }

    String displayMetricsSignature() {
        return matchedRearWidthPx + "x" + matchedRearHeightPx + "@" + matchedRearDensityDpi;
    }

    XiaomiRearScreenModel.RearPhysicalLayoutSpec resolveRearPhysicalLayout() {
        return XiaomiRearScreenModel.resolveRearPhysicalLayout(matchedRearWidthPx, matchedRearHeightPx);
    }

    boolean isRearDisplayInteractive() {
        int id = matchedRearDisplayId;
        if (id <= Display.DEFAULT_DISPLAY || displayManager == null) return true;
        Display d = displayManager.getDisplay(id);
        if (d == null) return false;
        lastDisplayState = d.getState();
        return XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
    }

    boolean isRearScreenSupportedDevice() {
        boolean xiaomi = XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND);
        if (!xiaomi) {
            return false;
        }
        SubScreenPackageProbe subProbe = probeSubScreenCenterPackageCached(false);
        return XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true,
                hasHardwareRearDisplay(),
                subProbe.status(),
                Build.MODEL,
                resolveMarketName(),
                Build.DEVICE);
    }

    private SubScreenPackageProbe probeSubScreenCenterPackageCached(boolean force) {
        long now = System.currentTimeMillis();
        SubScreenPackageProbe cached = cachedSubScreenProbe;
        if (!force && cached != null && now - lastSubScreenProbeWallMs < 10_000L) {
            return cached;
        }
        SubScreenPackageProbe fresh = probeSubScreenCenterPackage(appContext);
        cachedSubScreenProbe = fresh;
        lastSubScreenProbeWallMs = now;
        return fresh;
    }

    private void refreshMatchedDisplay() {
        if (displayManager == null
                || !XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND)) {
            matchedRearDisplayId = -1;
            lastDisplayState = Display.STATE_UNKNOWN;
            return;
        }
        Display def = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        String defName = def == null ? null : def.getName();
        Display.Mode defMode = def == null ? null : def.getMode();
        int defW = defMode == null ? 0 : defMode.getPhysicalWidth();
        int defH = defMode == null ? 0 : defMode.getPhysicalHeight();

        Display matched = findMatchingRearDisplay(displayManager.getDisplays(), defName, defW, defH);
        if (matched == null) {
            try {
                Display[] includingDisabled = displayManager.getDisplays(DISPLAY_CATEGORY_ALL_INCLUDING_DISABLED);
                matched = findMatchingRearDisplay(includingDisabled, defName, defW, defH);
            } catch (RuntimeException ignored) {
            }
        }
        matchedRearDisplayId = matched == null ? -1 : matched.getDisplayId();
        lastDisplayState = matched == null ? Display.STATE_UNKNOWN : matched.getState();
        if (matched != null) {
            updateHardwareCutoutCache(matched);
        } else {
            applyHardwareProfileFallbackDimensions();
        }
    }

    @SuppressWarnings("deprecation")
    private void updateHardwareCutoutCache(Display rearDisplay) {
        try {
            Display.Mode mode = rearDisplay.getMode();
            int modeW = mode == null ? 0 : mode.getPhysicalWidth();
            int modeH = mode == null ? 0 : mode.getPhysicalHeight();
            int displayCtxDpi = 0;
            try {
                Context rearCtx = appContext.createDisplayContext(rearDisplay);
                if (rearCtx != null && rearCtx.getResources() != null) {
                    displayCtxDpi = rearCtx.getResources().getDisplayMetrics().densityDpi;
                }
            } catch (RuntimeException ignoredDisplayCtx) {
            }
            DisplayMetrics realMetrics = new DisplayMetrics();
            rearDisplay.getRealMetrics(realMetrics);
            if (displayCtxDpi > 0) {
                matchedRearDensityDpi = displayCtxDpi;
            } else if (realMetrics.densityDpi > 0) {
                matchedRearDensityDpi = realMetrics.densityDpi;
            }
            XiaomiRearScreenModel.RearDeviceLensProfile fallbackProfile =
                    XiaomiRearScreenModel.detectRearDeviceLensProfile(
                            Build.MODEL, resolveMarketName(), Build.DEVICE, 0, 0);
            int[] resolvedDims = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(
                    modeW, modeH, realMetrics.widthPixels, realMetrics.heightPixels, fallbackProfile);
            matchedRearWidthPx = resolvedDims[0];
            matchedRearHeightPx = resolvedDims[1];
            int rawW = modeW > 0 ? modeW : matchedRearWidthPx;
            int rawH = modeH > 0 ? modeH : matchedRearHeightPx;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                DisplayCutout cutout = rearDisplay.getCutout();
                if (cutout != null) {
                    List<Rect> rects = cutout.getBoundingRects();
                    if (rects != null && !rects.isEmpty()) {
                        boolean portrait = rawH > rawW && rawW > 0;
                        List<int[]> converted = new ArrayList<>(rects.size());
                        for (Rect r : rects) {
                            if (r == null || r.isEmpty()) continue;
                            if (portrait) {
                                if (r.top >= rawH * 0.55f) {
                                    converted.add(new int[]{rawH - r.bottom, r.left, rawH - r.top, r.right});
                                } else {
                                    converted.add(new int[]{r.top, rawW - r.right, r.bottom, rawW - r.left});
                                }
                            } else {
                                converted.add(new int[]{r.left, r.top, r.right, r.bottom});
                            }
                        }
                        if (!converted.isEmpty()) {
                            cachedRearCutoutRects = Collections.unmodifiableList(converted);
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    XiaomiRearScreenModel.LensGeometry resolveHardwareLensGeometry(
            XiaomiRearScreenModel.LensRingScale scale,
            XiaomiRearScreenModel.LensRingOffset offset) {
        return resolveHardwareLensGeometry(
                scale,
                offset,
                XiaomiRearScreenModel.LensProfileOverride.AUTO,
                XiaomiRearScreenModel.LensFineTune.ZERO);
    }

    XiaomiRearScreenModel.LensGeometry resolveHardwareLensGeometry(
            XiaomiRearScreenModel.LensRingScale scale,
            XiaomiRearScreenModel.LensRingOffset offset,
            XiaomiRearScreenModel.LensProfileOverride profileOverride,
            XiaomiRearScreenModel.LensFineTune fineTune) {
        XiaomiRearScreenModel.RearDeviceLensProfile detected = detectedHardwareLensProfile();
        XiaomiRearScreenModel.RearDeviceLensProfile effectiveProfile =
                (profileOverride == null ? XiaomiRearScreenModel.LensProfileOverride.AUTO : profileOverride)
                        .resolveEffective(detected);
        int effectiveW = matchedRearDisplayId > Display.DEFAULT_DISPLAY
                ? matchedRearWidthPx
                : effectiveProfile.nativeWidthPx;
        int effectiveH = matchedRearDisplayId > Display.DEFAULT_DISPLAY
                ? matchedRearHeightPx
                : effectiveProfile.nativeHeightPx;
        return XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                effectiveW,
                effectiveH,
                cachedRearCutoutRects,
                scale,
                offset,
                effectiveProfile,
                fineTune);
    }

    private static Display findMatchingRearDisplay(
            Display[] candidates,
            String defName,
            int defW,
            int defH) {
        if (candidates == null) return null;
        Display best = null;
        int bestScore = -1;
        for (Display d : candidates) {
            if (d == null) continue;
            Display.Mode mode = d.getMode();
            int dw = mode == null ? 0 : mode.getPhysicalWidth();
            int dh = mode == null ? 0 : mode.getPhysicalHeight();
            int score = XiaomiRearScreenModel.scoreRearDisplayCandidate(
                    d.getDisplayId(), d.getName(), d.getFlags(), dw, dh, defName, defW, defH);
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    @Override
    public void onDisplayAdded(int displayId) {
        refreshMatchedDisplay();
        onRearDisplayStateChanged.run();
    }

    @Override
    public void onDisplayRemoved(int displayId) {
        refreshMatchedDisplay();
        onRearDisplayStateChanged.run();
    }

    @Override
    public void onDisplayChanged(int displayId) {
        if (displayId != matchedRearDisplayId && matchedRearDisplayId != -1) return;
        boolean prevActive = XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
        int prevW = matchedRearWidthPx;
        int prevH = matchedRearHeightPx;
        int prevDpi = matchedRearDensityDpi;
        refreshMatchedDisplay();
        boolean nowActive = XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
        boolean metricsChanged = prevW != matchedRearWidthPx
                || prevH != matchedRearHeightPx
                || prevDpi != matchedRearDensityDpi;
        if (prevActive != nowActive || metricsChanged) {
            onRearDisplayStateChanged.run();
        }
    }

    void refreshFocusPermissionAsync(Runnable onCompleteMain) {
        refreshFocusPermissionAsync(false, onCompleteMain);
    }

    void refreshFocusPermissionAsync(boolean force, Runnable onCompleteMain) {
        long now = System.currentTimeMillis();
        if (!force && now - lastFocusProbeWallMs < 3_000L && cachedFocusAllowed != null) {
            if (onCompleteMain != null) mainHandler.post(onCompleteMain);
            return;
        }
        lastFocusProbeWallMs = now;
        probeExecutor.execute(() -> {
            String activeChannel = XiaomiRearCardController.resolveActiveChannelId(appContext);
            cachedFocusAllowed = queryMiuiCanShowFocus(appContext);
            cachedMiuiKeyguardAllowed = queryMiuiCanShowOnKeyguard(appContext, activeChannel);
            if (onCompleteMain != null) {
                mainHandler.post(onCompleteMain);
            }
        });
    }

    EnvironmentHealth inspectEnvironment() {
        boolean xiaomi = XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND);
        String market = resolveMarketName();
        boolean xiaomi17 = xiaomi && XiaomiRearScreenModel.isLikelyXiaomi17Series(Build.MODEL, market);
        boolean hasRear = hasHardwareRearDisplay();
        boolean rearActive = isRearDisplayInteractive();
        boolean notifOk = canPostNotifications(appContext);

        boolean channelAllowed = true;
        boolean channelImportanceOk = true;
        boolean channelLockscreenOk = true;
        if (notifOk) {
            String activeChannelId = XiaomiRearCardController.ensureNotificationChannel(appContext);
            NotificationManager nm = appContext.getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel ch = nm.getNotificationChannel(activeChannelId);
                if (ch != null) {
                    int imp = ch.getImportance();
                    channelAllowed = imp != NotificationManager.IMPORTANCE_NONE;
                    channelImportanceOk = imp >= NotificationManager.IMPORTANCE_LOW;
                    channelLockscreenOk = ch.getLockscreenVisibility() != Notification.VISIBILITY_SECRET
                            && !Boolean.FALSE.equals(cachedMiuiKeyguardAllowed);
                }
            }
        }

        Boolean subScreenNotifEnabled = (xiaomi || hasRear)
                ? querySubScreenNotificationMasterEnabled(appContext)
                : null;
        SubScreenPackageProbe subProbe = (xiaomi || hasRear)
                ? probeSubScreenCenterPackageCached(true)
                : SubScreenPackageProbe.ABSENT;
        Boolean autostart = xiaomi ? queryMiuiAutostartAllowed(appContext) : null;
        boolean batteryFree = isIgnoringBatteryOptimizations(appContext);

        return new EnvironmentHealth(
                xiaomi,
                xiaomi17,
                hasRear,
                matchedRearDisplayId,
                rearActive,
                notifOk,
                channelAllowed,
                channelImportanceOk,
                channelLockscreenOk,
                cachedFocusAllowed,
                subScreenNotifEnabled,
                autostart,
                batteryFree,
                subProbe.status(),
                subProbe.versionCode(),
                subProbe.shortVersion());
    }

    private String resolveMarketName() {
        String cached = cachedMarketName;
        if (cached != null) return cached;
        String resolved = "";
        try {
            @SuppressLint("PrivateApi")
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            for (String prop : MARKET_NAME_SYSTEM_PROPS) {
                Object val = get.invoke(null, prop, "");
                if (val instanceof String s && !s.trim().isEmpty()) {
                    resolved = s.trim();
                    break;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        cachedMarketName = resolved;
        return resolved;
    }

    private record SubScreenPackageProbe(
            XiaomiRearScreenModel.SubScreenCenterStatus status,
            long versionCode,
            String shortVersion) {
        static final SubScreenPackageProbe ABSENT = new SubScreenPackageProbe(
                XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, 0L, "");
    }

    private static SubScreenPackageProbe probeSubScreenCenterPackage(Context context) {
        if (context == null) return SubScreenPackageProbe.ABSENT;
        PackageManager pm = context.getPackageManager();
        PackageInfo pi = null;
        try {
            pi = pm.getPackageInfo(XiaomiRearScreenModel.SUBSCREEN_CENTER_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException | RuntimeException notActive) {
            try {
                pi = pm.getPackageInfo(
                        XiaomiRearScreenModel.SUBSCREEN_CENTER_PACKAGE,
                        PackageManager.MATCH_DISABLED_COMPONENTS);
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            }
        }
        if (pi == null) return SubScreenPackageProbe.ABSENT;
        long code = pi.getLongVersionCode();
        String verName = pi.versionName;
        XiaomiRearScreenModel.SubScreenCenterStatus st =
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, code, verName);
        String shortVer = XiaomiRearScreenModel.formatSubScreenVersionShort(verName, code);
        return new SubScreenPackageProbe(st, code, shortVer);
    }

    private static Boolean querySubScreenNotificationMasterEnabled(Context context) {
        if (context == null) return null;
        try {
            ContentResolver cr = context.getContentResolver();
            String secureVal = Settings.Secure.getString(
                    cr, XiaomiRearScreenModel.SETTING_SUBSCREEN_NOTIFICATION_ENABLE);
            Boolean parsed = XiaomiRearScreenModel.parseNullableToggleSetting(secureVal);
            if (parsed != null) return parsed;
            String sysVal = Settings.System.getString(
                    cr, XiaomiRearScreenModel.SETTING_SUBSCREEN_NOTIFICATION_ENABLE);
            return XiaomiRearScreenModel.parseNullableToggleSetting(sysVal);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static boolean canPostNotifications(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        return nm != null && nm.areNotificationsEnabled();
    }

    static boolean isIgnoringBatteryOptimizations(Context context) {
        if (context == null) return false;
        PowerManager pm = context.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    private static Boolean queryMiuiCanShowFocus(Context context) {
        try {
            Bundle args = new Bundle();
            args.putString("package", context.getPackageName());
            Bundle reply = context.getContentResolver().call(
                    FOCUS_PROVIDER_URI, "canShowFocus", null, args);
            if (reply != null && reply.containsKey("canShowFocus")) {
                return reply.getBoolean("canShowFocus");
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static Boolean queryMiuiCanShowOnKeyguard(Context context, String channelId) {
        if (context == null) return null;
        try {
            Bundle args = new Bundle();
            args.putString("package", context.getPackageName());
            if (channelId != null && !channelId.isEmpty()) {
                args.putString("channel_id", channelId);
            }
            Bundle reply = context.getContentResolver().call(
                    FOCUS_PROVIDER_URI, "canShowOnKeyguard", null, args);
            if (reply != null && reply.containsKey("canShowOnKeyguard")) {
                return reply.getBoolean("canShowOnKeyguard");
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static Boolean queryMiuiAutostartAllowed(Context context) {
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return null;
            Method checkOp = AppOpsManager.class.getMethod(
                    "checkOpNoThrow", int.class, int.class, String.class);
            Object mode = checkOp.invoke(ops, MIUI_OP_AUTO_START, Process.myUid(), context.getPackageName());
            if (mode instanceof Integer code) {
                return code == AppOpsManager.MODE_ALLOWED;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return null;
    }

    static void openNotificationSettings(Context context) {
        if (context == null) return;
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!tryStart(context, intent)) {
            openAppDetails(context);
        }
    }

    static void openRearChannelSettings(Context context, Consumer<String> toast) {
        if (context == null) return;
        String activeChannelId = XiaomiRearCardController.ensureNotificationChannel(context);
        Intent channelIntent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, activeChannelId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (toast != null) {
            toast.accept("请确认已开启「允许通知」「锁屏通知」与「焦点通知」");
        }
        if (!tryStart(context, channelIntent)) {
            openNotificationSettings(context);
        }
    }

    static String formatSubScreenSettingsToast(boolean directOverlayActive, boolean openedDirectly) {
        return XiaomiRearScreenModel.formatSubScreenSettingsToast(directOverlayActive, openedDirectly);
    }

    static String buildStep2SubScreenNotificationGuideBody(boolean directOverlayActive) {
        return XiaomiRearScreenModel.buildStep2SubScreenNotificationGuideBody(directOverlayActive);
    }

    static boolean openSubScreenSettings(Context context, Consumer<String> toast) {
        return openSubScreenSettings(context, false, toast);
    }

    static boolean openSubScreenSettings(Context context, boolean directOverlayActive, Consumer<String> toast) {
        return openSubScreenSettings(
                context,
                directOverlayActive
                        ? XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY
                        : XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                toast);
    }

    static boolean openSubScreenSettings(
            Context context,
            XiaomiRearEnhancementPolicy.CarrierMode mode,
            Consumer<String> toast) {
        if (context == null) return false;
        String directToast = XiaomiRearScreenModel.formatSubScreenSettingsToast(mode, true);
        for (String action : SUBSCREEN_SETTINGS_ACTIONS) {
            Intent byAction = new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (tryStart(context, byAction)) {
                if (toast != null) {
                    toast.accept(directToast);
                }
                return true;
            }
        }
        for (ComponentName cn : KNOWN_SUBSCREEN_SETTINGS_COMPONENTS) {
            if (!XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(cn.getClassName())) continue;
            Intent byComp = new Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (tryStart(context, byComp)) {
                if (toast != null) {
                    toast.accept(directToast);
                }
                return true;
            }
        }
        try {
            PackageManager pm = context.getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN)
                    .setPackage(XiaomiRearScreenModel.SUBSCREEN_CENTER_PACKAGE);
            List<ResolveInfo> activities = pm.queryIntentActivities(query, 0);
            if (activities != null) {
                for (ResolveInfo ri : activities) {
                    ActivityInfo ai = ri == null ? null : ri.activityInfo;
                    if (ai != null && ai.exported
                            && XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(ai.name)) {
                        Intent candidate = new Intent()
                                .setClassName(ai.packageName, ai.name)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        if (tryStart(context, candidate)) {
                            if (toast != null) {
                                toast.accept(directToast);
                            }
                            return true;
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }

        if (toast != null) {
            toast.accept(XiaomiRearScreenModel.formatSubScreenSettingsToast(mode, false));
        }
        tryStart(context, new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return false;
    }

    static void openAutostartSettings(Context context) {
        if (context == null) return;
        Intent miui = new Intent()
                .setComponent(MIUI_AUTOSTART_COMPONENT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!tryStart(context, miui)) {
            openAppDetails(context);
        }
    }

    @SuppressLint("BatteryLife")
    static void openBatterySettings(Context context) {
        if (context == null) return;
        if (!isIgnoringBatteryOptimizations(context)) {
            Intent req = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", context.getPackageName(), null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (tryStart(context, req)) return;
        }
        openAppDetails(context);
    }

    static void openAppDetails(Context context) {
        if (context == null) return;
        Intent details = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        tryStart(context, details);
    }

    /**
     * Presents the MIUIX 28dp bottom-sheet Xiaomi 17 Pro / 18 Pro rear-screen setup, face-auth
     * self-test, troubleshooting checklist, and community acknowledgment card.
     */
    static void showSetupAndTroubleshootingDialog(
            Context context,
            PhoneUiKit ui,
            ThemeDialogs dialogs,
            Consumer<String> toast,
            XiaomiRearCardController ctrl,
            Runnable onMutated) {
        if (context == null || ui == null || dialogs == null || ctrl == null) return;
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
        boolean systemCardRegistered = ctrl.hasRegisteredSystemAppCard();

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        LinearLayout root = ui.column();
        int padH = ui.dp(18);
        int padV = ui.dp(10);
        root.setPadding(padH, padV, padH, padV);

        LinearLayout statusCard = ui.column();
        statusCard.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(statusCard, PhoneUiKit.CONTROL, 14);

        boolean isXiaomi18 = XiaomiRearScreenModel.isLikelyXiaomi18Series(
                Build.MODEL, ctrl.displayHelper().resolveMarketName(), Build.DEVICE);
        String seriesSuffix = env.isXiaomi17Series()
                ? " · 小米 17 Pro 系列"
                : (isXiaomi18 ? " · 小米 18 Pro 系列" : "");
        String deviceLine = "硬件识别："
                + (env.hasHardwareRearDisplay()
                        ? ("已识别内置背屏 #" + env.rearDisplayId()
                                + " (" + ctrl.displayHelper().rearDisplayWidthPx()
                                + "×" + ctrl.displayHelper().rearDisplayHeightPx() + ")")
                        : "未检测到内置背屏（当前为预览模式）")
                + seriesSuffix;
        statusCard.addView(ui.text(deviceLine, 12, PhoneUiKit.INK, true));

        String compLine;
        if (env.subScreenCenterStatus() == XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED) {
            compLine = "背屏组件：未安装系统背屏中心";
        } else if (env.subScreenCenterStatus() == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED) {
            compLine = "背屏组件：v" + env.subScreenCenterVersionShort() + "（版本较旧，建议升级澎湃系统与背屏组件）";
        } else if (env.subScreenCenterStatus() == XiaomiRearScreenModel.SubScreenCenterStatus.TRANSITIONAL) {
            compLine = "背屏组件：v" + env.subScreenCenterVersionShort() + "（可用；17 Pro 建议升至 1.0.261210+）";
        } else {
            compLine = "背屏组件：v" + env.subScreenCenterVersionShort() + "（系统应用卡与背屏面部识别就绪 ✓）";
        }
        TextView compTv = ui.text(compLine, 12,
                env.subScreenCenterStatus() == XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED
                        ? 0xFFF59E0B : PhoneUiKit.MINT,
                false);
        LinearLayout.LayoutParams compLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        compLp.topMargin = ui.dp(3);
        statusCard.addView(compTv, compLp);

        boolean activeInShade = ctrl.isNotificationCurrentlyActive();
        boolean shadeDismissed = ctrl.isShadeDismissedWhileEnabled();
        XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts = ctrl.currentEnhancementOptions();
        XiaomiRearEnhancementPolicy.CarrierMode reqMode = enhOpts.carrierMode();
        XiaomiRearEnhancementPolicy.CarrierMode effMode = ctrl.effectiveCarrierMode();
        boolean hostParked = ctrl.peekOverlayController() != null
                && ctrl.peekOverlayController().isHostParkedOnRearDisplay();
        String cardStateLine;
        boolean stateHealthy;
        if (!ctrl.isEnabled()) {
            cardStateLine = "背屏状态：开关未开启（点下方一键添加或同步即可激活）";
            stateHealthy = false;
        } else if (effMode.usesDirectRearOverlay()) {
            cardStateLine = "背屏状态：无通知直显已就绪（"
                    + (hostParked ? "副屏栈已预驻留 ✓" : "Shizuku 副屏宿主驱动 ✓")
                    + " · 呼出：" + enhOpts.wakePresentation().label + "）";
            stateHealthy = true;
        } else if (reqMode.usesDirectRearOverlay()) {
            cardStateLine = "背屏状态：无通知直显待启动 Shizuku · 当前已自动回退系统应用卡通道";
            stateHealthy = systemCardRegistered && !ctrl.needsSystemAppCardTemplateRefresh();
        } else if (systemCardRegistered && ctrl.needsSystemAppCardTemplateRefresh()) {
            cardStateLine = "系统应用卡：检测到旧版卡片缓存，请点下方「"
                    + ctrl.systemAppCardButtonLabel() + "」覆盖更新";
            stateHealthy = false;
        } else {
            cardStateLine = "系统应用卡："
                    + (systemCardRegistered ? "已注册 ✓（主屏零常驻通知，锁屏反扣滑动即可使用）"
                    : "尚未添加（请点下方「添加至背屏『我的应用』」）");
            stateHealthy = systemCardRegistered;
        }
        TextView cardStateTv = ui.text(cardStateLine, 12,
                stateHealthy ? PhoneUiKit.MUTED : 0xFFF59E0B,
                false);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = ui.dp(2);
        statusCard.addView(cardStateTv, csLp);

        String diagText = effMode.requiresOngoingNotification()
                ? ("权限体检：" + env.summaryLine())
                : ("运行体检：" + env.systemCardSummaryLine(systemCardRegistered, enhOpts.faceAuthScene(), enhOpts.lockAuthMode()));
        TextView permTv = ui.text(diagText, 11, PhoneUiKit.MUTED, false);
        LinearLayout.LayoutParams permLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        permLp.topMargin = ui.dp(3);
        statusCard.addView(permTv, permLp);
        root.addView(statusCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        appendGuideStep(root, ui,
                "1. 两种零通知背屏模式（系统应用卡推荐 / 无通知直显）",
                "• 系统应用卡（推荐）：点击下方「" + ctrl.systemAppCardButtonLabel()
                        + "」一键拉起详情页加入背屏「我的应用」与息屏显示，主屏零常驻通知，支持多车切换。\n"
                        + "• 无通知直显：由 Shizuku 驱动背屏独立宿主，支持点亮直显（点收起或下滑即退回原生应用卡）与底部灵动上滑条。");
        appendGuideStep(root, ui,
                "2. 背屏面部识别（关闭 / 仅锁屏 / 始终验证）",
                "可按习惯设为「关闭」、「仅锁屏」或「始终验证」（主屏已解锁时控车亦需刷脸），并支持选择仅对解锁、尾门、车窗、启动等高风险动作验证，或对全部控车按键验证。可点下方「测试面部识别」体验。");
        appendGuideStep(root, ui,
                "3. 按当前模式核对系统「妙享 / 百变背屏」通知开关",
                XiaomiRearScreenModel.buildStep2SubScreenNotificationGuideBody(effMode));
        appendGuideStep(root, ui,
                "4. 小米 17 Pro / 18 Pro 系统与背屏组件版本要求",
                XiaomiRearScreenModel.buildStep4VersionGuideBody());

        LinearLayout actionRow1 = ui.row();
        actionRow1.setGravity(Gravity.CENTER_VERTICAL);
        Button installCardBtn = compactSheetButton(
                ui,
                ctrl.systemAppCardButtonLabel(),
                () -> {
                    ctrl.launchSystemAppCardInstaller(context, safeToast);
                    if (onMutated != null) onMutated.run();
                });
        Button testFaceBtn = compactSheetButton(
                ui,
                "测试面部识别",
                () -> ctrl.startFaceAuthSelfTest(safeToast));
        actionRow1.addView(installCardBtn, new LinearLayout.LayoutParams(0, ui.dp(34), 1.15f));
        LinearLayout.LayoutParams faceBtnLp = new LinearLayout.LayoutParams(0, ui.dp(34), 0.85f);
        faceBtnLp.setMarginStart(ui.dp(8));
        actionRow1.addView(testFaceBtn, faceBtnLp);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r1Lp.topMargin = ui.dp(12);
        root.addView(actionRow1, r1Lp);

        LinearLayout actionRow2 = ui.row();
        actionRow2.setGravity(Gravity.CENTER_VERTICAL);
        Button sysRearBtn = compactSheetButton(
                ui, "系统背屏设置", () -> openSubScreenSettings(context, effMode, safeToast));
        Button syncOrChannelBtn = effMode.requiresOngoingNotification()
                ? compactSheetButton(ui, "背屏通知渠道", () -> openRearChannelSettings(context, safeToast))
                : compactSheetButton(ui, "立即同步背屏数据", () -> {
                    if (!ctrl.isEnabled()) {
                        ctrl.setEnabled(true);
                    } else {
                        ctrl.refreshMamlCardNow();
                    }
                    if (onMutated != null) onMutated.run();
                    safeToast.accept("已向背屏卡片推送最新车况与图标");
                });
        actionRow2.addView(sysRearBtn, new LinearLayout.LayoutParams(0, ui.dp(34), 1f));
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
        rpLp.setMarginStart(ui.dp(8));
        actionRow2.addView(syncOrChannelBtn, rpLp);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = ui.dp(8);
        root.addView(actionRow2, r2Lp);

        if (effMode.requiresOngoingNotification()) {
            LinearLayout actionRow3 = ui.row();
            actionRow3.setGravity(Gravity.CENTER_VERTICAL);
            Button focusAppBtn = compactSheetButton(ui, "应用焦点/通知设置", () -> openNotificationSettings(context));
            Button repostBtn = compactSheetButton(ui, "立即重推通知卡", () -> {
                if (!ctrl.isEnabled()) {
                    ctrl.setEnabled(true);
                } else {
                    ctrl.forceRepostNow();
                }
                if (onMutated != null) onMutated.run();
                safeToast.accept("已重新推送原生背屏车控卡，请按电源键锁屏后反扣手机查看");
            });
            actionRow3.addView(focusAppBtn, new LinearLayout.LayoutParams(0, ui.dp(34), 1f));
            LinearLayout.LayoutParams r3BtnLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            r3BtnLp.setMarginStart(ui.dp(8));
            actionRow3.addView(repostBtn, r3BtnLp);
            LinearLayout.LayoutParams r3Lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            r3Lp.topMargin = ui.dp(8);
            root.addView(actionRow3, r3Lp);
        }

        Button quarkRearBtn = compactSheetButton(
                ui,
                "夸克网盘 · 『" + XiaomiRearScreenModel.QUARK_REAR_UPDATE_FOLDER + "』 ↗",
                () -> openQuarkRearUpdateShare(context, safeToast));
        LinearLayout.LayoutParams qkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(34));
        qkLp.topMargin = ui.dp(8);
        root.addView(quarkRearBtn, qkLp);

        // Community contributor acknowledgment box ("特别鸣谢 · 捂耳听风")
        LinearLayout thanksCard = ui.column();
        thanksCard.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        ui.bindSurface(thanksCard, PhoneUiKit.CONTROL, 12);
        thanksCard.addView(ui.text(AppNotices.SPECIAL_THANKS_TITLE, 12, PhoneUiKit.INK, true));
        TextView thanksBodyTv = ui.text(AppNotices.SPECIAL_THANKS_BODY, 11, PhoneUiKit.MUTED, false);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = ui.dp(2);
        thanksCard.addView(thanksBodyTv, tbLp);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tcLp.topMargin = ui.dp(10);
        root.addView(thanksCard, tcLp);

        scroll.addView(root);

        dialogs.builder()
                .setTitle("小米背屏应用卡、面部识别与排查引导")
                .setView(scroll)
                .setNegativeButton("完成", null)
                .show();
    }

    static void openQuarkRearUpdateShare(Context context, Consumer<String> toast) {
        if (context == null) return;
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(BrandCatalog.QUARK_SHARE_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tryStart(context, view)) {
            safeToast.accept("请在夸克网盘进入『" + XiaomiRearScreenModel.QUARK_REAR_UPDATE_FOLDER + "』目录下载官方更新包");
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控夸克网盘", BrandCatalog.QUARK_SHARE_URL));
        }
        safeToast.accept("未找到可用浏览器，已复制夸克网盘链接：" + BrandCatalog.QUARK_SHARE_URL);
    }

    private static void appendGuideStep(LinearLayout parent, PhoneUiKit ui, String title, String body) {
        LinearLayout box = ui.column();
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = ui.dp(9);
        box.addView(ui.text(title, 13, PhoneUiKit.INK, true));
        TextView bodyTv = ui.text(body, 12, PhoneUiKit.MUTED, false);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = ui.dp(2);
        box.addView(bodyTv, bodyLp);
        parent.addView(box, boxLp);
    }

    private static Button compactSheetButton(PhoneUiKit ui, String text, Runnable action) {
        Button b = ui.button(text, action);
        b.setTextSize(11.5f);
        b.setMinHeight(ui.dp(34));
        b.setMinimumHeight(ui.dp(34));
        b.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        return b;
    }

    private static boolean tryStart(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
