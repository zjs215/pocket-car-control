package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.appwidget.AppWidgetManager;

import java.util.List;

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

    private WidgetConfigurationPolicy() {}

    static boolean shouldAutoConfigureOnBind(boolean bindSucceeded, boolean hasSystemConfigure) {
        return bindSucceeded && hasSystemConfigure;
    }

    static boolean needsConfiguration(boolean hasCard, boolean hasSystemConfigure, boolean validReading,
                                      boolean showsUnavailable, boolean loading) {
        return hasCard && hasSystemConfigure && !validReading && !showsUnavailable && !loading;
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
        if (needsConfiguration) {
            return "请点击下方「配置小组件」，在" + appName + "选择车辆与车控按钮";
        }
        if (showsSetup) {
            return "请点击上方卡片打开" + appName + "，进入车控页刷新一次车况后切回";
        }
        return "请刷新车况或在" + appName + " App 核对小组件按钮";
    }

    static String setupRefreshBlockedNote(String appName) {
        return "仍未同步登录态，请点击上方卡片打开" + appName + "进入车控页刷新一次后切回";
    }

    static boolean isLegacyRangeOnlyFawvwLayout(String brandId, String layout) {
        if (!"FAWVW".equals(brandId) || layout == null || layout.isEmpty()) return false;
        return layout.startsWith("mos_love_car_") && layout.endsWith("_widget_2x4");
    }

    static String unsupportedLegacyCardReason(String brandId, String layout) {
        return isLegacyRangeOnlyFawvwLayout(brandId, layout)
                ? "legacy_range_only:" + layout
                : "";
    }

    static String unsupportedLegacyCardStatus(String brandId, String layout) {
        return isLegacyRangeOnlyFawvwLayout(brandId, layout)
                ? "当前车辆仅支持旧版续航卡（不含车控按钮）"
                : "";
    }

    static String unsupportedLegacyCardHint(String brandId, String layout, String appName) {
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
        String appName = (brand == null || brand.appName == null || brand.appName.isEmpty())
                ? "官方" : brand.appName;
        if (brand != null && brand.external()
                && externalOfficialStatus == BrandPack.OfficialStatus.UNRECOGNIZED) {
            return new MissingProviderGuidance(
                    "检测到签名不符的应用，请安装官方正版" + appName + " App。", null, "");
        }
        BrandConfig sibling = siblingGeelyFamilyBrand(brand);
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
            return new MissingProviderGuidance(
                    "未在当前" + appName + " App 中发现对应桌面小组件（请确认已在主空间打开过一次该官方 App，且未置于应用分身/隐私空间或冻结状态）。",
                    null,
                    "");
        }
        if (currentPackageVisible) {
            return new MissingProviderGuidance(
                    "已检测到" + appName + " App，但系统未返回其桌面小组件：请先在主空间打开并登录一次"
                            + appName + " App，确认未置于应用分身/隐私空间或冻结状态。",
                    null,
                    "");
        }
        return new MissingProviderGuidance(
                "请先在主空间安装并登录" + appName
                        + " App（若已安装仍置灰，请检查是否放在应用分身/隐私空间，或在系统权限管理中允许口袋车控「读取应用列表」）。",
                null,
                "");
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
