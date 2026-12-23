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
        if (brand.controls != null && brand.controls.foregroundLaunch()) {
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
        if (brand == null || brand.controls == null) return false;
        return brand.controls.foregroundLaunch()
                || (confirmations != null && confirmations.foregroundLaunchEnabled());
    }
}
