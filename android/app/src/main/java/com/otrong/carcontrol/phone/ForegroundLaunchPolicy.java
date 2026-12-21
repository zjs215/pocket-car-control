package com.otrong.carcontrol.phone;

/**
 * Policy and user-facing copy for brands whose official widget control button uses
 * {@code PendingIntent.getActivity} to jump into the official app foreground and execute directly.
 *
 * <p>Foreground launch is always opt-in via user settings so pure background-broadcast brands are
 * completely unaffected. When enabled, screen-off or locked states no longer hard-block dispatch;
 * instead the router attempts a brief wake-up via the existing {@code WAKE_LOCK} permission before
 * forwarding the click and reports an honest lock-screen hint.
 */
final class ForegroundLaunchPolicy {
    static final long WAKE_LOCK_TIMEOUT_MS = 2_500L;
    static final String FEATURE_TAG = "需跳官方App（解锁/语音）";
    static final String CONFIRM_CONDITION_COPY =
            "需跳转官方 App 执行（请在授权确认中开启「允许跳转官方 App 执行」，手机解锁状态下配合语音或快捷磁贴即可控车）";
    static final String PERMISSION_HINT =
            "前台跳转执行：建议亮屏解锁时使用（快捷磁贴/语音最稳；息屏锁屏下手环/手表可能受系统限制）。"
                    + "需授予后台弹出界面/悬浮窗权限；开启手环/手表蓝牙解锁更易免密直达。";

    enum Readiness {
        READY,
        DISABLED,
        SCREEN_OFF,
        LOCKED
    }

    private ForegroundLaunchPolicy() {}

    static boolean defaultEnabled() {
        return false;
    }

    static boolean isForegroundFeatureTag(String label) {
        return label != null && label.startsWith("需跳官方App");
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

    static String blockedHint(Readiness readiness, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        return switch (readiness) {
            case DISABLED -> "该操作会跳转" + name + "前台执行，请在授权确认中开启「允许跳转官方 App 执行」";
            case SCREEN_OFF, LOCKED, READY -> "";
        };
    }

    static String settingsHint(boolean brandDeclares, String appName) {
        String name = appName == null || appName.isEmpty() ? "官方 App" : appName;
        if (brandDeclares) {
            return "该品牌官方小组件需跳转" + name + "前台执行（默认关闭）。"
                    + PERMISSION_HINT + " 若无状态回传，请以官方 App 为准。";
        }
        return "默认关闭（纯后台广播车型无需开启）。" + PERMISSION_HINT;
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
