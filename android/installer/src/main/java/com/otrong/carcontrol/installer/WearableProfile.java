package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.Locale;

enum WearableProfile {
    MANUAL_LITE(R.string.manual_lite, InstallTarget.BAND_LITE),
    MANUAL_FULL(R.string.manual_full, InstallTarget.BAND),
    BAND_10_PRO(R.string.band_10_pro, InstallTarget.BAND),
    BAND_8_PRO(R.string.band_8_pro, InstallTarget.BAND_LITE),
    BAND_9_PRO(R.string.band_9_pro, InstallTarget.BAND_LITE),
    STRAIGHT_BAND(R.string.straight_band, InstallTarget.BAND_LITE),
    WATCH_S4(R.string.watch_s4, InstallTarget.BAND_LITE),
    VELA_WATCH(R.string.vela_watch, InstallTarget.BAND),
    WATCH_5(R.string.watch_5, InstallTarget.WATCH);

    private static final String BAND_PREFIX = "(小米手环|xiaomi(smart)?band|mismartband|miband)";
    private static final String SUFFIX = "(nfc|esim|sport|41mm|42mm|46mm)?([-_]?[0-9a-f]{4,12})?";

    final int label;
    final InstallTarget target;

    WearableProfile(int label, InstallTarget target) {
        this.label = label;
        this.target = target;
    }

    static WearableProfile[] manualChoices() {
        return new WearableProfile[]{MANUAL_LITE, MANUAL_FULL, WATCH_5};
    }

    static WearableProfile known(String value) {
        for (WearableProfile profile : values()) {
            if (profile.name().equals(value)) return profile;
        }
        return null;
    }

    static WearableProfile fromBluetoothName(String name) {
        if (name == null) return null;
        String normalized = normalizeBluetoothName(name);
        if (normalized.matches(BAND_PREFIX + "10pro" + SUFFIX)) return BAND_10_PRO;
        if (normalized.matches(BAND_PREFIX + "8pro" + SUFFIX)) return BAND_8_PRO;
        if (normalized.matches(BAND_PREFIX + "9pro" + SUFFIX)) return BAND_9_PRO;
        if (normalized.matches(BAND_PREFIX + "(9|10)" + SUFFIX)) return STRAIGHT_BAND;
        if (normalized.matches("(xiaomiwatch5|小米watch5|小米手表5|m2501w1)" + SUFFIX)) return WATCH_5;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s4" + SUFFIX)) return WATCH_S4;
        if (normalized.matches("((xiaomi|小米)(watch|手表)(s[35-9]|h1)|(redmi|红米)(watch|手表)[4-9])" + SUFFIX)) {
            return VELA_WATCH;
        }
        return null;
    }

    static boolean isLikelyXiaomiWearable(String name) {
        if (fromBluetoothName(name) != null) return true;
        if (name == null) return false;
        String normalized = normalizeBluetoothName(name);
        return normalized.contains("xiaomiwatch")
                || normalized.contains("redmiwatch")
                || normalized.contains("小米watch")
                || normalized.contains("小米手表")
                || normalized.contains("红米手表")
                || normalized.contains("xiaomismartband")
                || normalized.contains("xiaomiband")
                || normalized.contains("mismartband")
                || normalized.contains("miband")
                || normalized.contains("redmiband")
                || normalized.contains("小米手环")
                || normalized.contains("红米手环");
    }

    @SuppressLint("MissingPermission")
    static boolean isVehicleBluetooth(BluetoothDevice device, String advertisedName) {
        BluetoothClass deviceClass = device.getBluetoothClass();
        int classId = deviceClass == null ? 0 : deviceClass.getDeviceClass();
        return isVehicleBluetooth(advertisedName, classId) || isVehicleBluetooth(device.getName(), classId);
    }

    static boolean isVehicleBluetooth(String name, int deviceClass) {
        if (deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO) return true;
        if (name == null) return false;
        String normalized = normalizeBluetoothName(name).replace("&", "");
        return normalized.startsWith("lynkcovehicle") || normalized.startsWith("caraudio")
                || normalized.startsWith("carmultimedia") || normalized.equals("androidauto")
                || normalized.contains("车机") || normalized.contains("车载蓝牙");
    }

    private static String normalizeBluetoothName(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Zs}]+", "");
    }
}
