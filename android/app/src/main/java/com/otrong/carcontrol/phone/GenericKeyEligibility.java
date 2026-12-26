package com.otrong.carcontrol.phone;

/**
 * Dynamically determines whether a brand supports the Generic Bluetooth Proximity Key
 * based solely on its widget control capabilities (zero hardcoded external brand names).
 */
final class GenericKeyEligibility {
    enum LockMode {
        /** Ineligible: Galaxy/Lynk dedicated modules, read-only brands, foreground-launch brands, two-wheelers without verified BLE frames, or missing lock/unlock. */
        NONE,
        /** Single stateful CarAction.LOCK slot distinguishing LOCKED (-> UNLOCK) and UNLOCKED (-> LOCK). */
        STATEFUL_SINGLE,
        /** Separate dedicated CarAction.UNLOCK and CarAction.LOCK(direction=LOCK) slots (e.g. BYD, Changan, GWM, Volvo). */
        SEPARATE_BUTTONS
    }

    private GenericKeyEligibility() {}

    static LockMode lockMode(BrandConfig brand) {
        if (brand == null || brand == BrandConfig.GALAXY || brand == BrandConfig.LYNKCO || brand.readOnly()) {
            return LockMode.NONE;
        }
        // Compliance Redline 5.1.3: Before official BLE frames & real-vehicle verification, two-wheel
        // electric vehicle brands strictly keep Generic Bluetooth Key disabled (widget control only).
        if (brand.isTwoWheel()) {
            return LockMode.NONE;
        }
        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand)) {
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
            boolean statefulUnlock = false;
            boolean statefulLock = false;
            boolean separateUnlock = false;
            boolean separateLock = false;
            for (WidgetIcons.Match match : brand.controls.icons().values()) {
                if (match == null || match.action() == null) continue;
                if (match.action() == CarAction.LOCK) {
                    if (!match.lockState().isEmpty()) {
                        ControlDirection dir = ControlDirection.forLockState(match.lockState());
                        if (dir == ControlDirection.UNLOCK) statefulUnlock = true;
                        else if (dir == ControlDirection.LOCK) statefulLock = true;
                    } else if (match.direction() == ControlDirection.LOCK) {
                        separateLock = true;
                    } else if (match.direction() == ControlDirection.UNLOCK) {
                        separateUnlock = true;
                    }
                } else if (match.action() == CarAction.UNLOCK) {
                    separateUnlock = true;
                }
            }
            if (statefulUnlock && statefulLock) return LockMode.STATEFUL_SINGLE;
            if (separateUnlock && separateLock) return LockMode.SEPARATE_BUTTONS;
        }
        return LockMode.NONE;
    }

    static boolean supportsBrand(BrandConfig brand) {
        return lockMode(brand) != LockMode.NONE;
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand, ConfirmationCoordinator confirmations) {
        return blockedByForegroundLaunch(
                brand, confirmations != null && confirmations.foregroundLaunchEnabled());
    }

    static boolean blockedByForegroundLaunch(BrandConfig brand, boolean userForegroundSwitchEnabled) {
        if (brand == null || brand.controls == null) return false;
        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand)) return true;
        // When a brand declares fine-grained action rules (e.g. only trunk requires foreground),
        // enabling the foreground permission switch does NOT block verified background lock/unlock.
        return userForegroundSwitchEnabled && !brand.controls.hasActionLevelForegroundRules();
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
                ? ("已保留原蓝牙钥匙配置"
                        + (cleanSavedLabel.isEmpty() ? "" : "（" + cleanSavedLabel + "）")
                        + "，未丢失。\n")
                : "";

        if (ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand)) {
            return new UnavailableGuidance(
                    UnavailableReason.FOREGROUND_LAUNCH_REQUIRED,
                    "暂不支持后台无感 · 需前台执行",
                    savedPrefix
                            + "当前「" + brandName + "」官方小组件车控需拉起「" + appName
                            + "」前台执行，息屏锁屏下无法通过小组件静默自动解闭锁，已自动停用后台蓝牙钥匙监测。"
                            + "请直接使用「" + appName + "」原生蓝牙钥匙；亮屏控车仍可使用座舱、穿戴、语音或快捷磁贴。",
                    actionLabel);
        }
        if (brand.readOnly()) {
            return new UnavailableGuidance(
                    UnavailableReason.READ_ONLY_WIDGET,
                    "暂不支持 · 当前卡片仅读车况",
                    savedPrefix
                            + "当前「" + brandName + "」适配包仅支持车况展示，不包含小组件解闭锁按钮，暂无法联动无感蓝牙钥匙。"
                            + "请使用「" + appName + "」原生蓝牙钥匙，或在品牌资源中心检查是否有新版车控适配包。",
                    actionLabel);
        }
        return new UnavailableGuidance(
                UnavailableReason.MISSING_BIDIRECTIONAL_LOCK,
                "暂不支持 · 小组件缺少双向车锁",
                savedPrefix
                        + "无感蓝牙钥匙需要官方桌面小组件同时支持「解锁」与「上锁」，当前「"
                        + brandName + "」小组件未提供完整双向车锁按钮，请直接使用「" + appName + "」原生蓝牙钥匙。",
                actionLabel);
    }
}
