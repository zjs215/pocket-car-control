package com.otrong.carcontrol.phone;

/**
 * User-selectable wearable device family controlling which phone-side transport(s) and UI settings run.
 */
enum WearDeviceMode {
    XIAOMI_VELA(
            "vela",
            "小米手环 / 小米·REDMI 手表",
            "小米手环 / 小米·REDMI 手表 · 手环 8 Pro–11、REDMI Watch 5–6、小米 Watch S3–S5（小米运动健康）"
    ),
    ANDROID_WATCH(
            "android_watch",
            "安卓手表 APK",
            "安卓手表 APK · 小米 Watch 5 / 6、华为 WATCH 3 / 4（鸿蒙 2–4）、OPPO / 一加手表（经典蓝牙直连）"
    ),
    BLUEOS(
            "blueos",
            "蓝河手表（vivo / iQOO）",
            "蓝河手表（vivo / iQOO） · vivo / iQOO 手表（BLE 低功耗直连）"
    ),
    ZEPP_OS(
            "zepp",
            "华米手表（Amazfit / Zepp）",
            "华米手表（Amazfit / Zepp） · Balance / GTR / T-Rex / Active / Bip 等（Zepp 本地伴生）"
    ),
    HUAWEI(
            "huawei",
            "华为运动手表（GT / FIT）",
            "华为运动/智能手表 · WATCH 5 / 6、WATCH GT 3–7 / Pro、FIT 2–4、Ultimate（华为运动健康）"
    ),
    AUTO(
            "auto",
            "自动（手环 / 安卓手表）",
            "自动兼容 · 同时开启小米 / REDMI 运动健康（Vela）与安卓手表经典蓝牙直连"
    );

    final String id;
    final String shortLabel;
    final String choiceLabel;

    WearDeviceMode(String id, String shortLabel, String choiceLabel) {
        this.id = id;
        this.shortLabel = shortLabel;
        this.choiceLabel = choiceLabel;
    }

    boolean runsVela() {
        return this == XIAOMI_VELA || this == AUTO;
    }

    boolean runsSpp() {
        return this == ANDROID_WATCH || this == AUTO;
    }

    boolean runsBlueOs() {
        return this == BLUEOS;
    }

    boolean runsZepp() {
        return this == ZEPP_OS;
    }

    boolean runsHuawei() {
        return this == HUAWEI;
    }

    boolean showsBlueOsControls() {
        return this == BLUEOS;
    }

    boolean showsZeppControls() {
        return this == ZEPP_OS;
    }

    boolean showsHuaweiControls() {
        return this == HUAWEI;
    }

    boolean showsVelaBandControls() {
        return this != ANDROID_WATCH;
    }

    boolean showsAutoExitControl() {
        return this == XIAOMI_VELA || this == AUTO;
    }

    boolean showsThemePreview() {
        return true;
    }

    boolean supportsOnlineWearableThemes() {
        return this != BLUEOS && this != ZEPP_OS;
    }

    boolean supportsWearableCarImage() {
        return this != BLUEOS && this != ZEPP_OS;
    }

    boolean usesWatchLayoutTerminology() {
        return this == BLUEOS || this == ZEPP_OS || this == HUAWEI;
    }

    static String buttonLabel(WearDeviceMode mode) {
        WearDeviceMode resolved = mode == null ? AUTO : mode;
        return "穿戴设备类型 · " + resolved.shortLabel;
    }

    static WearDeviceMode resolve(String savedId, boolean hasBlueOsTarget, boolean autoWatchDetected) {
        return resolve(savedId, hasBlueOsTarget, false, autoWatchDetected);
    }

    static WearDeviceMode resolve(String savedId,
                                  boolean hasBlueOsTarget,
                                  boolean hasZeppTarget,
                                  boolean autoWatchDetected) {
        if (savedId != null) {
            String normalized = savedId.trim();
            for (WearDeviceMode candidate : values()) {
                if (candidate.id.equals(normalized)) return candidate;
            }
        }
        if (hasBlueOsTarget) return BLUEOS;
        if (hasZeppTarget) return ZEPP_OS;
        if (autoWatchDetected) return ANDROID_WATCH;
        return AUTO;
    }

    static String[] dialogChoiceLabels() {
        WearDeviceMode[] all = values();
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) {
            labels[i] = all[i].choiceLabel;
        }
        return labels;
    }
}
