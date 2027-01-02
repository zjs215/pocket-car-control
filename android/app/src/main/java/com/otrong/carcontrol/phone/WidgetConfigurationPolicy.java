package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.appwidget.AppWidgetManager;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Pure-Java policy and lifecycle state machine for official widgets that declare an
 * {@code AppWidgetProviderInfo.configure} setup activity (such as BYD's {@code WidgetSetActivity},
 * which uses {@code launchMode="singleTask"}), expose an in-card settings action, or run in an
 * isolated widget sub-process requiring explicit host exposure/refresh broadcasts (such as Chery's
 * {@code :widgetProvider} with {@code miuiWidgetRefresh="exposure"}).
 */
final class WidgetConfigurationPolicy {
    static final long CONFIGURE_LISTEN_TIMEOUT_MS = 5 * 60_000L;
    static final long SETUP_BROADCAST_REFRESH_TIMEOUT_MS = 3_500L;
    static final long SETUP_RESUME_BROADCAST_COOLDOWN_MS = 3_000L;
    static final String INCOMPLETE_RECOGNITION_ACTION_LABEL = "反馈快照 ›";
    static final String INCOMPLETE_RECOGNITION_SUMMARY_MARKER = "小组件功能识别不全（";
    static final String DUPLICATE_LOCK_ICONS_HINT =
            "检测到官方小组件配置了重复的同向车锁图标，请在官方 App 小组件设置中改为一锁一解或单锁键";
    static final String DUPLICATE_LOCK_SLOT_SUMMARY_LABEL = "重复车锁";

    record IncompleteRecognitionGuide(
            boolean visible,
            int recognizedCount,
            int totalSlotCount,
            String actionLabel,
            String disarmedZeroReadyHint,
            String prefillSummary) {
        static final IncompleteRecognitionGuide HIDDEN =
                new IncompleteRecognitionGuide(false, 0, 0, "", "", "");
    }

    private WidgetConfigurationPolicy() {}

    static boolean shouldAutoConfigureOnBind(boolean bindSucceeded, boolean hasSystemConfigure) {
        return bindSucceeded && hasSystemConfigure;
    }

    static boolean needsConfiguration(boolean hasCard, boolean hasSystemConfigure, boolean validReading,
                                      boolean showsUnavailable, boolean loading) {
        return needsConfiguration(hasCard, hasSystemConfigure, validReading, false, showsUnavailable, loading);
    }

    static boolean needsConfiguration(boolean hasCard, boolean hasSystemConfigure, boolean validReading,
                                      boolean hasConfiguredTelemetry, boolean showsUnavailable, boolean loading) {
        return hasCard && hasSystemConfigure && !validReading && !hasConfiguredTelemetry
                && !showsUnavailable && !loading;
    }

    static boolean showsConfigureButton(boolean armed, boolean hasReady,
                                        boolean hasSystemConfigure, boolean canConfigure) {
        if (armed) return false;
        return hasSystemConfigure || (!hasReady && canConfigure);
    }

    static boolean showsRebindButton(boolean armed, boolean hasReady) {
        return !armed && !hasReady;
    }

    static String mappingStatusOverride(boolean showsUnavailable, boolean showsSetup,
                                        boolean recognizedIconsOnly, boolean needsConfiguration,
                                        String brandName, String appName) {
        if (showsUnavailable) return "当前车辆不支持远程控制";
        if (recognizedIconsOnly && showsSetup) return "请在" + appName + " App 绑定车辆并配置小组件";
        if (needsConfiguration) return "待配置" + brandName + "小组件";
        return "";
    }

    static String unavailableControlHint(boolean hasSystemConfigure, String appName) {
        return hasSystemConfigure
                ? "官方小组件提示当前车辆暂不支持远程控制（如名下有其他已适配车辆，可点击下方「配置小组件」切换）"
                : "官方小组件提示当前车辆暂不支持远程控制，请在" + appName + " App 核对车型适配状态";
    }

    static String cockpitAutoRevealToast(boolean showsUnavailable, String appName) {
        return showsUnavailable
                ? "当前车辆在" + appName + "官方小组件中暂不支持远程控制，已切换展示官方卡片原貌"
                : "请先在下方官方小组件完成登录、选车或确认操作，就绪后自动切回原生座舱";
    }

    static String setupHint(boolean needsConfiguration, String appName) {
        return setupHint(needsConfiguration, false, appName);
    }

    static String setupHint(boolean needsConfiguration, boolean showsSetup, String appName) {
        return setupHint(needsConfiguration, showsSetup, false, appName);
    }

    static String setupHint(boolean needsConfiguration,
                            boolean showsSetup,
                            boolean duplicateLockIconsDropped,
                            String appName) {
        if (needsConfiguration) {
            return "请点击下方「配置小组件」，在" + appName + "选择车辆与车控按钮";
        }
        if (showsSetup) {
            return "请点击上方卡片打开" + appName + "，进入车控页刷新一次车况后切回";
        }
        if (duplicateLockIconsDropped) {
            return DUPLICATE_LOCK_ICONS_HINT;
        }
        return "请刷新车况或在" + appName + " App 核对小组件按钮";
    }

    static String duplicateLockIconsHint(boolean duplicateLockIconsDropped) {
        return duplicateLockIconsDropped ? DUPLICATE_LOCK_ICONS_HINT : "";
    }

    static String setupRefreshBlockedNote(String appName) {
        return "仍未同步登录态，请点击上方卡片打开" + appName + "进入车控页刷新一次后切回";
    }

    static boolean isIncompleteRecognitionSummary(String summary) {
        return summary != null && summary.contains(INCOMPLETE_RECOGNITION_SUMMARY_MARKER);
    }

    static IncompleteRecognitionGuide resolveIncompleteRecognitionGuide(
            boolean hasCard,
            boolean readOnly,
            boolean strictRefreshStale,
            boolean layoutPending,
            boolean showsUnavailable,
            boolean showsSetup,
            boolean needsConfiguration,
            boolean hasUnsupportedLegacyCard,
            boolean cardLoading,
            boolean hasOfficialConfirmation,
            boolean isLynk,
            int recognizedControlCount,
            int matchedDisplaySlotCount,
            int totalSlotCount,
            String brandName,
            String appName,
            String mappingStatusText,
            List<String> slotRecognitionLabels) {
        return resolveIncompleteRecognitionGuide(
                hasCard,
                readOnly,
                strictRefreshStale,
                layoutPending,
                showsUnavailable,
                showsSetup,
                needsConfiguration,
                hasUnsupportedLegacyCard,
                cardLoading,
                hasOfficialConfirmation,
                isLynk,
                recognizedControlCount,
                matchedDisplaySlotCount,
                totalSlotCount,
                brandName,
                appName,
                mappingStatusText,
                slotRecognitionLabels,
                Collections.emptySet());
    }

    static IncompleteRecognitionGuide resolveIncompleteRecognitionGuide(
            boolean hasCard,
            boolean readOnly,
            boolean strictRefreshStale,
            boolean layoutPending,
            boolean showsUnavailable,
            boolean showsSetup,
            boolean needsConfiguration,
            boolean hasUnsupportedLegacyCard,
            boolean cardLoading,
            boolean hasOfficialConfirmation,
            boolean isLynk,
            int recognizedControlCount,
            int matchedDisplaySlotCount,
            int totalSlotCount,
            String brandName,
            String appName,
            String mappingStatusText,
            List<String> slotRecognitionLabels,
            Set<String> droppedDuplicateLockSlots) {
        if (!hasCard
                || readOnly
                || strictRefreshStale
                || layoutPending
                || showsUnavailable
                || showsSetup
                || needsConfiguration
                || hasUnsupportedLegacyCard
                || cardLoading
                || hasOfficialConfirmation
                || totalSlotCount <= 0) {
            return IncompleteRecognitionGuide.HIDDEN;
        }
        int effectiveRecognized = isLynk
                ? Math.max(0, Math.min(recognizedControlCount, totalSlotCount))
                : Math.max(0, Math.min(Math.min(recognizedControlCount, matchedDisplaySlotCount), totalSlotCount));
        int droppedDuplicateLocks = droppedDuplicateLockSlots == null ? 0 : droppedDuplicateLockSlots.size();
        if (effectiveRecognized >= totalSlotCount) {
            return IncompleteRecognitionGuide.HIDDEN;
        }
        if (droppedDuplicateLocks > 0 && effectiveRecognized + droppedDuplicateLocks >= totalSlotCount) {
            // All missing slots are explained by the owner configuring duplicate same-direction lock icons
            // (e.g. BYD F4PX 2/4); surface explicit diagnostic guidance instead of false "反馈快照" bug reports.
            return IncompleteRecognitionGuide.HIDDEN;
        }
        String safeBrand = (brandName == null || brandName.trim().isEmpty()) ? "当前品牌" : brandName.trim();
        String safeApp = (appName == null || appName.trim().isEmpty()) ? safeBrand : appName.trim();
        String zeroReadyHint = droppedDuplicateLocks > 0
                ? (DUPLICATE_LOCK_ICONS_HINT + "；其余未识别槽位可点击右上角「反馈快照」一键提交组件快照适配")
                : ("请刷新车况或在" + safeApp
                        + " App 核对小组件按钮；若功能仍识别不全，可点击右上角「反馈快照」一键提交组件快照适配");
        String statusPart = (mappingStatusText != null && !mappingStatusText.trim().isEmpty())
                ? mappingStatusText.trim()
                : ("功能已同步 · " + effectiveRecognized + "/" + totalSlotCount);
        String slotsPart = (slotRecognitionLabels != null && !slotRecognitionLabels.isEmpty())
                ? ("；自动识别 · " + String.join("、", slotRecognitionLabels))
                : "";
        String dupPart = droppedDuplicateLocks > 0 ? "；含重复同向车锁剔除" : "";
        String prefill = "【现象：无按钮或灰显】 " + safeBrand + INCOMPLETE_RECOGNITION_SUMMARY_MARKER
                + statusPart + slotsPart + dupPart
                + "），附当前组件快照申请核对适配。可补充卡片上从左到右的实际按钮名称：";
        return new IncompleteRecognitionGuide(
                true,
                effectiveRecognized,
                totalSlotCount,
                INCOMPLETE_RECOGNITION_ACTION_LABEL,
                zeroReadyHint,
                prefill);
    }

    static boolean isLegacyRangeOnlyFawvwLayout(String brandId, String layout) {
        if (!"FAWVW".equals(brandId) || layout == null || layout.isEmpty()) return false;
        return layout.startsWith("mos_love_car_") && layout.endsWith("_widget_2x4");
    }

    static String unsupportedLegacyCardReason(String brandId, String layout) {
        BrandPackDsl.UnsupportedLayoutRule dslRule = BrandPackDsl.matchUnsupportedLayout(brandId, layout);
        if (dslRule != null) {
            return "unsupported_layout:" + layout;
        }
        return isLegacyRangeOnlyFawvwLayout(brandId, layout)
                ? "legacy_range_only:" + layout
                : "";
    }

    static String unsupportedLegacyCardStatus(String brandId, String layout) {
        BrandPackDsl.UnsupportedLayoutRule dslRule = BrandPackDsl.matchUnsupportedLayout(brandId, layout);
        if (dslRule != null) {
            return dslRule.status();
        }
        return isLegacyRangeOnlyFawvwLayout(brandId, layout)
                ? "当前车辆仅支持旧版续航卡（不含车控按钮）"
                : "";
    }

    static String unsupportedLegacyCardHint(String brandId, String layout, String appName) {
        BrandPackDsl.UnsupportedLayoutRule dslRule = BrandPackDsl.matchUnsupportedLayout(brandId, layout);
        if (dslRule != null) {
            return dslRule.hint();
        }
        if (!isLegacyRangeOnlyFawvwLayout(brandId, layout)) return "";
        return "一汽大众当前返回旧代际卡片 " + layout + "（仅含续航与健康报告，无远程控车按钮）。"
                + "请升级或在" + appName + " App 切换新版 MOS CEA / MDK 桌面组件后再试";
    }

    static boolean canFallbackToProviderBroadcastRefresh(boolean readOnly,
                                                         boolean hasRefreshButton,
                                                         boolean needsConfiguration,
                                                         boolean loading,
                                                         boolean showsUnavailable,
                                                         boolean showsSetup,
                                                         boolean layoutPending) {
        return !readOnly && !hasRefreshButton && !needsConfiguration && !loading
                && !showsUnavailable && (showsSetup || layoutPending);
    }

    static boolean shouldRefreshSetupCardOnResume(boolean pausedSinceResume,
                                                  boolean hasCard,
                                                  boolean needsConfiguration,
                                                  boolean showsUnavailable,
                                                  boolean showsSetup,
                                                  boolean layoutPending,
                                                  long lastNudgeElapsedMs,
                                                  long nowElapsedMs) {
        if (!pausedSinceResume || !hasCard || needsConfiguration || showsUnavailable) return false;
        if (!showsSetup && !layoutPending) return false;
        return lastNudgeElapsedMs < 0L
                || (nowElapsedMs - lastNudgeElapsedMs) >= SETUP_RESUME_BROADCAST_COOLDOWN_MS;
    }

    record MissingProviderGuidance(String statusHint, BrandConfig switchTarget, String switchButtonLabel) {}

    static <T> T selectMatchingProvider(
            Iterable<T> packageProviders,
            java.util.function.Supplier<Iterable<T>> profileProvidersFallback,
            java.util.function.Predicate<T> matchesTarget) {
        if (matchesTarget == null) return null;
        if (packageProviders != null) {
            for (T item : packageProviders) {
                if (item != null && matchesTarget.test(item)) return item;
            }
        }
        if (profileProvidersFallback != null) {
            try {
                Iterable<T> fallback = profileProvidersFallback.get();
                if (fallback != null) {
                    for (T item : fallback) {
                        if (item != null && matchesTarget.test(item)) return item;
                    }
                }
            } catch (RuntimeException ignored) {
                // Degrade gracefully when a custom ROM restricts profile-wide provider enumeration.
            }
        }
        return null;
    }

    static BrandConfig siblingGeelyFamilyBrand(BrandConfig current) {
        if (current == BrandConfig.GALAXY) return BrandConfig.GEELY;
        if (current == BrandConfig.GEELY) return BrandConfig.GALAXY;
        return null;
    }

    static MissingProviderGuidance resolveMissingProviderGuidance(
            BrandConfig brand,
            BrandPack.OfficialStatus externalOfficialStatus,
            boolean currentPackageVisible,
            boolean siblingAppOrWidgetVisible) {
        return resolveMissingProviderGuidance(
                brand,
                externalOfficialStatus,
                currentPackageVisible,
                siblingAppOrWidgetVisible,
                VendorKeepAlive.RomFamily.GENERIC);
    }

    static MissingProviderGuidance resolveMissingProviderGuidance(
            BrandConfig brand,
            BrandPack.OfficialStatus externalOfficialStatus,
            boolean currentPackageVisible,
            boolean siblingAppOrWidgetVisible,
            VendorKeepAlive.RomFamily rom) {
        return resolveMissingProviderGuidance(
                brand,
                externalOfficialStatus,
                currentPackageVisible,
                false,
                siblingAppOrWidgetVisible,
                rom);
    }

    static MissingProviderGuidance resolveMissingProviderGuidance(
            BrandConfig brand,
            BrandPack.OfficialStatus externalOfficialStatus,
            boolean currentPackageVisible,
            boolean currentPackageDisabled,
            boolean siblingAppOrWidgetVisible,
            VendorKeepAlive.RomFamily rom) {
        String appName = (brand == null || brand.appName == null || brand.appName.isEmpty())
                ? "官方" : brand.appName;
        boolean huawei = rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI;
        if (brand != null && brand.external()
                && externalOfficialStatus == BrandPack.OfficialStatus.UNRECOGNIZED) {
            return new MissingProviderGuidance(
                    "检测到签名不符的应用，请安装官方正版" + appName + " App。", null, "");
        }
        BrandConfig sibling = siblingGeelyFamilyBrand(brand);
        if (currentPackageDisabled) {
            String enableAction = missingProviderActionLabel(rom, true, appName);
            if (sibling != null && siblingAppOrWidgetVisible) {
                return new MissingProviderGuidance(
                        "检测到本机已安装的" + appName + " App 当前已被系统停用或冻结（桌面图标隐藏且无法加载桌面小组件），请点击下方「"
                                + enableAction + "」在系统应用信息页点击「启用」恢复；若您的车辆实际使用「"
                                + sibling.appName + "」App 控车，也可直接切换品牌。",
                        sibling,
                        "切换至「" + sibling.name + "」品牌");
            }
            return new MissingProviderGuidance(
                    "检测到本机已安装的" + appName + " App 当前已被系统停用或冻结（桌面图标隐藏且无法加载桌面小组件）。请点击下方「"
                            + enableAction + "」，在系统应用信息页点击底部「启用」（或移出系统应用冻结/隐藏列表）后返回添加。",
                    null,
                    "");
        }
        if (sibling != null && siblingAppOrWidgetVisible) {
            String switchLabel = "切换至「" + sibling.name + "」品牌";
            if (!currentPackageVisible) {
                return new MissingProviderGuidance(
                        "未检测到" + appName + " App，但发现本机已安装「" + sibling.appName + "」App。若您的车辆使用"
                                + sibling.appName + " App 控车，可一键切换品牌；否则请安装并登录" + appName + " App。",
                        sibling,
                        switchLabel);
            }
            return new MissingProviderGuidance(
                    "已安装" + appName + " App 但系统未返回其小组件（请确认已在主空间打开过一次、未置于应用分身/隐私空间或被冻结）；若您的车辆实际使用「"
                            + sibling.appName + "」App 控车，也可直接切换品牌。",
                    sibling,
                    switchLabel);
        }
        boolean trustedExternal = brand != null && brand.external()
                && (externalOfficialStatus == BrandPack.OfficialStatus.MATCHED
                        || externalOfficialStatus == BrandPack.OfficialStatus.VERSION_MISMATCH);
        if (trustedExternal) {
            String suffix = huawei ? "；若运行在纯血鸿蒙卓易通/出境易容器内未返回小组件，属兼容层系统限制。" : "。";
            return new MissingProviderGuidance(
                    "未在当前" + appName + " App 中发现对应桌面小组件（请确认已在主空间打开过一次该官方 App，且未置于应用分身/隐私空间或冻结状态）"
                            + suffix,
                    null,
                    "");
        }
        if (currentPackageVisible) {
            String suffix = huawei
                    ? "（若运行在纯血鸿蒙卓易通/出境易容器内未返回小组件，属兼容层系统限制）。"
                    : "。";
            return new MissingProviderGuidance(
                    "已检测到" + appName + " App，但系统未返回其桌面小组件：请先在主空间打开并登录一次"
                            + appName + " App，确认未置于应用分身/隐私空间或冻结状态" + suffix,
                    null,
                    "");
        }
        if (huawei) {
            return new MissingProviderGuidance(
                    "请先安装并登录安卓版" + appName
                            + " App（口袋车控未申请「读取应用列表」权限，系统设置中无此开关；纯血鸿蒙 HarmonyOS NEXT 宿主原生版 App 与卓易通/出境易容器隔离且服务卡片不互通，需在同一容器内安装安卓版"
                            + appName + "；HarmonyOS 4.x 请确认未置于隐私空间/应用分身）。",
                    null,
                    "");
        }
        return new MissingProviderGuidance(
                "请先在主空间安装并登录" + appName
                        + " App（若已安装仍置灰，请检查是否放在应用分身/隐私空间，或在系统权限管理中允许口袋车控「读取应用列表」）。",
                null,
                "");
    }

    static String missingProviderActionLabel(VendorKeepAlive.RomFamily rom) {
        return missingProviderActionLabel(rom, false, "");
    }

    static String missingProviderActionLabel(
            VendorKeepAlive.RomFamily rom,
            boolean currentPackageDisabled,
            String appName) {
        if (currentPackageDisabled) {
            String safeApp = (appName == null || appName.trim().isEmpty()) ? "官方" : appName.trim();
            return "去启用" + safeApp + " App";
        }
        return rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI
                ? "鸿蒙权限与小组件兼容说明"
                : "打开应用权限设置";
    }

    static String harmonyMissingWidgetGuideMessage(String appName) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "官方车控" : appName.trim();
        return "在华为鸿蒙设备上遇到无法添加小组件或找不到权限入口时，请按系统版本核对：\n\n"
                + "1. 为何没有「读取应用列表」权限开关：口袋车控采用 Android 标准定向包查询（<queries>），无需也未申请敏感的「读取已安装应用列表」权限，因此系统权限页中不会出现该入口；蓝牙（附近设备）、位置与通知权限可点下方「打开应用信息」直达。\n\n"
                + "2. HarmonyOS NEXT（5.0 / 6.0 纯血鸿蒙 + 卓易通 / 出境易）：从华为应用市场直接安装的鸿蒙原生版「" + safeName + "」采用鸿蒙服务卡片，与卓易通安卓容器完全隔离；需在同一容器内安装安卓 .apk 版「" + safeName + "」。注意部分容器版本未开放跨应用 Android 桌面小组件绑定授权页（ACTION_APPWIDGET_BIND）与通知使用权，属兼容层系统限制。\n\n"
                + "3. HarmonyOS 3.x / 4.x（兼容安卓层）：请确认安卓版「" + safeName + "」与口袋车控均安装在主空间（非隐私空间/应用分身），先打开并登录一次「" + safeName + "」；若侧载权限受拦截，请在「设置 → 系统和更新 → 纯净模式」关闭「增强防护」。";
    }

    static List<String> providerCustomRefreshActions(String packageName) {
        if (packageName == null || packageName.isEmpty()) return List.of();
        return switch (packageName) {
            case "com.digitalmall.chery" -> List.of("com.digitalmall.chery.ACTION_UPDATE_MYWIDGET");
            case "com.chery.icar" -> List.of("com.ldk.vehicle_control.WIDGET_REFRESH");
            default -> List.of();
        };
    }

    /**
     * Tracks an in-flight system widget configuration session across both standard
     * {@code startActivityForResult} flows and {@code launchMode="singleTask"} configuration
     * activities (which cause Android to deliver an immediate {@code RESULT_CANCELED} before
     * the host activity even pauses).
     */
    static final class ConfigureSession {
        private int widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
        private boolean pausedSinceLaunch;
        private long deadlineElapsedMs;

        void start(int targetWidgetId, long nowElapsedMs) {
            if (targetWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                clear();
                return;
            }
            widgetId = targetWidgetId;
            pausedSinceLaunch = false;
            deadlineElapsedMs = nowElapsedMs + CONFIGURE_LISTEN_TIMEOUT_MS;
        }

        void restore(int savedWidgetId, boolean savedPaused, long savedDeadlineElapsedMs, long nowElapsedMs) {
            if (savedWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || nowElapsedMs >= savedDeadlineElapsedMs) {
                clear();
                return;
            }
            widgetId = savedWidgetId;
            pausedSinceLaunch = savedPaused;
            deadlineElapsedMs = savedDeadlineElapsedMs;
        }

        void onHostPaused() {
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                pausedSinceLaunch = true;
            }
        }

        int onActivityResult(int resultCode, long nowElapsedMs) {
            if (!isActive(nowElapsedMs)) return AppWidgetManager.INVALID_APPWIDGET_ID;
            if (!pausedSinceLaunch && resultCode != Activity.RESULT_OK) {
                // Cross-task singleTask configure activities (e.g. BYD WidgetSetActivity) trigger
                // an immediate RESULT_CANCELED during launch before MainActivity pauses. Keep the
                // session alive so AppWidgetHost stays listening until the user returns in onResume.
                return AppWidgetManager.INVALID_APPWIDGET_ID;
            }
            int completed = widgetId;
            clear();
            return completed;
        }

        int onHostResumed(long nowElapsedMs) {
            if (!isActive(nowElapsedMs)) return AppWidgetManager.INVALID_APPWIDGET_ID;
            if (!pausedSinceLaunch) return AppWidgetManager.INVALID_APPWIDGET_ID;
            int completed = widgetId;
            clear();
            return completed;
        }

        boolean isActive(long nowElapsedMs) {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return false;
            if (nowElapsedMs >= deadlineElapsedMs) {
                clear();
                return false;
            }
            return true;
        }

        void clear() {
            widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
            pausedSinceLaunch = false;
            deadlineElapsedMs = 0L;
        }

        int widgetId() { return widgetId; }
        boolean pausedSinceLaunch() { return pausedSinceLaunch; }
        long deadlineElapsedMs() { return deadlineElapsedMs; }
    }
}
