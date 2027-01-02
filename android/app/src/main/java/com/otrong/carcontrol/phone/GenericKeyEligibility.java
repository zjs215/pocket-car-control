package com.otrong.carcontrol.phone;

import java.util.Collection;

/**
 * Dynamically determines whether a brand supports the Generic Bluetooth Proximity Key
 * based solely on its widget control capabilities (zero hardcoded external brand names).
 */
final class GenericKeyEligibility {
    enum LockMode {
        /** Ineligible: Galaxy/Lynk dedicated modules, read-only brands, foreground-launch brands without Shizuku relay, two-wheelers without verified BLE frames, or missing lock/unlock. */
        NONE,
        /** Single stateful CarAction.LOCK slot distinguishing LOCKED (-> UNLOCK) and UNLOCKED (-> LOCK). */
        STATEFUL_SINGLE,
        /** Separate dedicated CarAction.UNLOCK and CarAction.LOCK(direction=LOCK) slots (e.g. BYD, Changan, GWM, Volvo). */
        SEPARATE_BUTTONS
    }

    private GenericKeyEligibility() {}

    static LockMode lockMode(BrandConfig brand) {
        return lockMode(brand, false);
    }

    static LockMode lockMode(BrandConfig brand, boolean allowShizukuForegroundRelay) {
        return lockMode(brand, allowShizukuForegroundRelay, null);
    }

    static LockMode lockMode(BrandConfig brand,
                             boolean allowShizukuForegroundRelay,
                             LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand == BrandConfig.GALAXY || brand == BrandConfig.LYNKCO || brand.readOnly()) {
            return LockMode.NONE;
        }
        // Compliance Redline 5.1.3: Before official BLE frames & real-vehicle verification, two-wheel
        // electric vehicle brands strictly keep Generic Bluetooth Key disabled (widget control only).
        if (brand.isTwoWheel()) {
            return LockMode.NONE;
        }
        if (!allowShizukuForegroundRelay
                && ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand, learned)) {
            return LockMode.NONE;
        }
        return widgetLockMode(brand);
    }

    /**
     * Evaluates the widget's bidirectional lock topology independently of foreground-launch gating,
     * covering both icon-matched and text-label-matched widget lock controls.
     */
    static LockMode widgetLockMode(BrandConfig brand) {
        if (brand == null || brand == BrandConfig.GALAXY || brand == BrandConfig.LYNKCO
                || brand.readOnly() || brand.isTwoWheel()) {
            return LockMode.NONE;
        }
        if (brand == BrandConfig.GEELY || brand == BrandConfig.ZEEKR) {
            return LockMode.STATEFUL_SINGLE;
        }
        if (brand.ownerButtons != null) {
            boolean hasUnlock = false;
            boolean hasLock = false;
            for (WidgetIcons.Match match : brand.ownerButtons.icons().values()) {
                if (match == null || match.action() != CarAction.LOCK) continue;
                ControlDirection dir = ControlDirection.forLockState(match.lockState());
                if (dir == ControlDirection.UNLOCK) hasUnlock = true;
                else if (dir == ControlDirection.LOCK) hasLock = true;
            }
            return hasUnlock && hasLock ? LockMode.STATEFUL_SINGLE : LockMode.NONE;
        }
        if (brand.controls != null) {
            boolean[] flags = new boolean[4]; // [0]=statefulUnlock, [1]=statefulLock, [2]=separateUnlock, [3]=separateLock
            accumulateLockMatches(brand.controls.icons().values(), flags);
            accumulateLockMatches(brand.controls.textMatches().values(), flags);
            if (flags[0] && flags[1]) return LockMode.STATEFUL_SINGLE;
            if (flags[2] && flags[3]) return LockMode.SEPARATE_BUTTONS;
        }
        return LockMode.NONE;
    }

    private static void accumulateLockMatches(Collection<WidgetIcons.Match> matches, boolean[] flags) {
        if (matches == null) return;
        for (WidgetIcons.Match match : matches) {
            if (match == null || match.action() == null) continue;
            if (match.action() == CarAction.LOCK) {
                if (!match.lockState().isEmpty()) {
                    ControlDirection dir = ControlDirection.forLockState(match.lockState());
                    if (dir == ControlDirection.UNLOCK) flags[0] = true;
                    else if (dir == ControlDirection.LOCK) flags[1] = true;
                } else if (match.direction() == ControlDirection.LOCK) {
                    flags[3] = true;
                } else if (match.direction() == ControlDirection.UNLOCK) {
                    flags[2] = true;
                }
            } else if (match.action() == CarAction.UNLOCK) {
                flags[2] = true;
            }
        }
    }

    static boolean supportsBrand(BrandConfig brand) {
        return lockMode(brand, false) != LockMode.NONE;
    }

    static boolean supportsBrand(BrandConfig brand, boolean allowShizukuForegroundRelay) {
        return lockMode(brand, allowShizukuForegroundRelay, null) != LockMode.NONE;
    }

    static boolean supportsBrand(BrandConfig brand,
                                 boolean allowShizukuForegroundRelay,
                                 LearnedExecutionStore.BrandSnapshot learned) {
        return lockMode(brand, allowShizukuForegroundRelay, learned) != LockMode.NONE;
    }

    static boolean requiresShizukuRelay(BrandConfig brand) {
        return requiresShizukuRelay(brand, null);
    }

    static boolean requiresShizukuRelay(BrandConfig brand,
                                        LearnedExecutionStore.BrandSnapshot learned) {
        return widgetLockMode(brand) != LockMode.NONE
                && ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand, learned);
    }

    static boolean hasShizukuRelaySwitchesConfigured(boolean userForegroundSwitchEnabled,
                                                     boolean shizukuJumpEnabled) {
        return userForegroundSwitchEnabled && shizukuJumpEnabled;
    }

    static boolean isShizukuRelayLiveReady(boolean userForegroundSwitchEnabled,
                                           boolean shizukuJumpEnabled,
                                           ShizukuJump.PrereqSnapshot shizuku) {
        return hasShizukuRelaySwitchesConfigured(userForegroundSwitchEnabled, shizukuJumpEnabled)
                && shizuku != null
                && shizuku.isReady();
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand, ConfirmationCoordinator confirmations) {
        return blockedByForegroundLaunch(
                brand, confirmations != null && confirmations.foregroundLaunchEnabled());
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand, boolean userForegroundSwitchEnabled) {
        return blockedByForegroundLaunch(brand, userForegroundSwitchEnabled, null);
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand,
                                             boolean userForegroundSwitchEnabled,
                                             LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand.controls == null) return false;
        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand, learned)) return true;
        boolean hasFineRules = brand.controls.hasActionLevelForegroundRules()
                || (learned != null && learned.hasActionSpecificLearnedRules());
        return userForegroundSwitchEnabled && !hasFineRules;
    }

    /**
     * Evaluates whether Generic Proximity Key setup/monitoring is blocked by foreground-launch policy.
     *
     * <p>For brands whose lock/unlock requires foreground launch, enabling both「允许跳转官方 App 执行」
     * and「Shizuku 增强模式」unlocks silent virtual-display proximity control:
     * <ul>
     *   <li>Before initial binding ({@code !alreadyBoundProfile}), live {@link ShizukuJump} readiness
     *       is required so first-time setup verifies end-to-end Shizuku authorization.</li>
     *   <li>After binding ({@code alreadyBoundProfile}), transient Shizuku service disconnects
     *       (e.g. after reboot before reconnecting wireless debugging) keep BLE ranging and
     *       departure-lock safety alerts active rather than wiping monitoring state, while actual
     *       clicks remain strictly gated on {@link #isShizukuRelayLiveReady}.</li>
     * </ul>
     */
    static boolean blockedByForegroundLaunch(BrandConfig brand,
                                             boolean userForegroundSwitchEnabled,
                                             boolean shizukuJumpEnabled,
                                             ShizukuJump.PrereqSnapshot shizuku,
                                             boolean alreadyBoundProfile) {
        return blockedByForegroundLaunch(
                brand, userForegroundSwitchEnabled, shizukuJumpEnabled, shizuku, alreadyBoundProfile, null);
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand,
                                             boolean userForegroundSwitchEnabled,
                                             boolean shizukuJumpEnabled,
                                             ShizukuJump.PrereqSnapshot shizuku,
                                             boolean alreadyBoundProfile,
                                             LearnedExecutionStore.BrandSnapshot learned) {
        if (brand == null || brand.controls == null) return false;
        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand, learned)) {
            if (widgetLockMode(brand) == LockMode.NONE) return true;
            if (!hasShizukuRelaySwitchesConfigured(userForegroundSwitchEnabled, shizukuJumpEnabled)) {
                return true;
            }
            if (!alreadyBoundProfile) {
                return !isShizukuRelayLiveReady(userForegroundSwitchEnabled, shizukuJumpEnabled, shizuku);
            }
            return shizuku != null
                    && (shizuku.state() == ShizukuJump.State.UNSUPPORTED_ANDROID
                            || shizuku.state() == ShizukuJump.State.CLEANUP_BLOCKED);
        }
        boolean hasFineRules = brand.controls.hasActionLevelForegroundRules()
                || (learned != null && learned.hasActionSpecificLearnedRules());
        return userForegroundSwitchEnabled && !hasFineRules;
    }

    static String shizukuRuntimeStandbyHint(BrandConfig brand,
                                            boolean userForegroundSwitchEnabled,
                                            boolean shizukuJumpEnabled,
                                            ShizukuJump.PrereqSnapshot shizuku) {
        return shizukuRuntimeStandbyHint(brand, userForegroundSwitchEnabled, shizukuJumpEnabled, shizuku, null);
    }

    static String shizukuRuntimeStandbyHint(BrandConfig brand,
                                            boolean userForegroundSwitchEnabled,
                                            boolean shizukuJumpEnabled,
                                            ShizukuJump.PrereqSnapshot shizuku,
                                            LearnedExecutionStore.BrandSnapshot learned) {
        if (!requiresShizukuRelay(brand, learned)) return "";
        if (isShizukuRelayLiveReady(userForegroundSwitchEnabled, shizukuJumpEnabled, shizuku)) {
            return "";
        }
        if (!userForegroundSwitchEnabled || !shizukuJumpEnabled) {
            return "需同时开启「允许跳转官方 App 执行」与「Shizuku 增强模式」";
        }
        if (shizuku == null) {
            return "Shizuku 状态待核对 · 就绪后自动恢复无感解闭锁";
        }
        ShizukuJump.State st = shizuku.state();
        if (st == ShizukuJump.State.NOT_INSTALLED) {
            return "未安装 Shizuku · 安装并启动授权后自动恢复无感解闭锁";
        }
        if (st == ShizukuJump.State.NOT_RUNNING) {
            return "Shizuku 未运行 · 启动 Shizuku 服务后自动恢复无感解闭锁";
        }
        if (st == ShizukuJump.State.UNAUTHORIZED) {
            return "Shizuku 未授权 · 授权口袋车控后自动恢复无感解闭锁";
        }
        String err = shizuku.readinessError();
        return (err == null || err.trim().isEmpty())
                ? "Shizuku 临时屏暂未就绪 · 恢复后自动生效"
                : (err.trim() + " · 恢复后自动生效");
    }

    static String formatShizukuRelaySetupGuidance(BrandConfig brand,
                                                  boolean userForegroundSwitchEnabled,
                                                  boolean shizukuJumpEnabled,
                                                  ShizukuJump.PrereqSnapshot shizuku,
                                                  boolean hasSavedProfile,
                                                  String savedKeyLabel) {
        String brandName = (brand == null || brand.name == null || brand.name.trim().isEmpty())
                ? "当前车辆" : brand.name.trim();
        String appName = (brand == null || brand.appName == null || brand.appName.trim().isEmpty())
                ? brandName : brand.appName.trim();
        String cleanSaved = savedKeyLabel == null ? "" : savedKeyLabel.trim();
        String savedPrefix = hasSavedProfile
                ? ("已保留原无感钥匙配置" + (cleanSaved.isEmpty() ? "" : "（" + cleanSaved + "）") + "。\n")
                : "";
        ShizukuJump.State st = shizuku == null ? ShizukuJump.State.NOT_INSTALLED : shizuku.state();
        if (st == ShizukuJump.State.UNSUPPORTED_ANDROID) {
            return savedPrefix + "当前「" + brandName + "」小组件需前台跳转执行；Shizuku 临时屏无感接力需 Android 14 及以上系统，"
                    + "当前设备建议直接使用「" + appName + "」原生蓝牙钥匙。";
        }
        if (st == ShizukuJump.State.CLEANUP_BLOCKED) {
            return savedPrefix + "当前系统临时屏回收异常，本次开机已安全停用临时屏，建议重启手机后重试或使用「"
                    + appName + "」原生蓝牙钥匙。";
        }
        String statusPart;
        if (!shizukuJumpEnabled && !userForegroundSwitchEnabled) {
            statusPart = "待开启「Shizuku 增强模式」与「允许跳转官方 App 执行」（Shizuku：" + st.shortLabel() + "）";
        } else if (!shizukuJumpEnabled) {
            statusPart = "待开启「Shizuku 增强模式」（Shizuku：" + st.shortLabel() + "）";
        } else if (!userForegroundSwitchEnabled) {
            statusPart = "待开启「允许跳转官方 App 执行」（Shizuku：" + st.shortLabel() + "）";
        } else {
            String err = shizuku == null ? "Shizuku 未就绪" : shizuku.readinessError();
            statusPart = (err == null || err.trim().isEmpty()) ? ("Shizuku：" + st.shortLabel()) : err.trim();
        }
        return savedPrefix
                + "当前「" + brandName + "」小组件车控需拉起「" + appName + "」，配合 Shizuku 临时屏可在锁屏/亮屏后台无感自动解闭锁。\n"
                + "当前待补齐：" + statusPart + "；点击下方按钮完成配置后即可绑定无感钥匙（未配置时也可直接使用官方原生蓝牙钥匙）。";
    }

    enum UnavailableReason {
        NONE,
        TWO_WHEEL_ISOLATED,
        FOREGROUND_LAUNCH_REQUIRED,
        READ_ONLY_WIDGET,
        MISSING_BIDIRECTIONAL_LOCK
    }

    record UnavailableGuidance(
            UnavailableReason reason,
            String stateLabel,
            String detail,
            String actionLabel) {
        boolean shouldShowCard() {
            return reason != UnavailableReason.NONE && reason != UnavailableReason.TWO_WHEEL_ISOLATED;
        }
    }

    static UnavailableGuidance unavailableGuidance(
            BrandConfig brand,
            boolean needsBrandSelection,
            boolean hasSavedProfile,
            String savedKeyLabel) {
        if (needsBrandSelection
                || brand == null
                || brand == BrandConfig.GALAXY
                || brand == BrandConfig.LYNKCO
                || supportsBrand(brand)) {
            return new UnavailableGuidance(UnavailableReason.NONE, "", "", "");
        }
        if (brand.isTwoWheel()) {
            return new UnavailableGuidance(UnavailableReason.TWO_WHEEL_ISOLATED, "", "", "");
        }
        String brandName = (brand.name == null || brand.name.trim().isEmpty()) ? "当前车辆" : brand.name.trim();
        String appName = (brand.appName == null || brand.appName.trim().isEmpty()) ? brandName : brand.appName.trim();
        String actionLabel = "打开" + appName + " App";
        String cleanSavedLabel = savedKeyLabel == null ? "" : savedKeyLabel.trim();
        String savedPrefix = hasSavedProfile
                ? ("已保留原无感钥匙配置"
                        + (cleanSavedLabel.isEmpty() ? "" : "（" + cleanSavedLabel + "）")
                        + "，未丢失。\n")
                : "";

        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand)) {
            return new UnavailableGuidance(
                    UnavailableReason.FOREGROUND_LAUNCH_REQUIRED,
                    "暂不支持后台无感 · 需前台执行",
                    savedPrefix
                            + "当前「" + brandName + "」官方小组件车控需拉起「" + appName
                            + "」前台执行，息屏锁屏下无法通过小组件静默自动解闭锁，已自动停用后台无感钥匙监测。"
                            + "请直接使用「" + appName + "」原生蓝牙钥匙；亮屏控车仍可使用座舱、穿戴、语音或快捷磁贴。",
                    actionLabel);
        }
        if (brand.readOnly()) {
            return new UnavailableGuidance(
                    UnavailableReason.READ_ONLY_WIDGET,
                    "暂不支持 · 当前卡片仅读车况",
                    savedPrefix
                            + "当前「" + brandName + "」适配包仅支持车况展示，不包含小组件解闭锁按钮，暂无法联动无感钥匙。"
                            + "请使用「" + appName + "」原生蓝牙钥匙，或在品牌资源中心检查是否有新版车控适配包。",
                    actionLabel);
        }
        return new UnavailableGuidance(
                UnavailableReason.MISSING_BIDIRECTIONAL_LOCK,
                "暂不支持 · 小组件缺少双向车锁",
                savedPrefix
                        + "无感钥匙需要官方桌面小组件同时支持「解锁」与「上锁」，当前「"
                        + brandName + "」小组件未提供完整双向车锁按钮，请直接使用「" + appName + "」原生蓝牙钥匙。",
                actionLabel);
    }
}
