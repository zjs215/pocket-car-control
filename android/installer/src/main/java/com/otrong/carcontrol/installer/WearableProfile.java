package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.Locale;
import java.util.regex.Pattern;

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
    private static final String SUFFIX =
            "(nfc版?|esim版?|sport|ceramic|陶瓷版|特别版|标准版|蓝牙版|41mm|42mm|46mm|47mm){0,2}([-_]?[0-9a-f]{4,12})?";

    private static final Pattern EMBEDDED_BAND_10_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "10pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_8_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "8pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_9_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "9pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_STRAIGHT_BAND =
            Pattern.compile(".*" + BAND_PREFIX + "(9|10)(?!pro|active|lite|[0-9]).*");
    private static final Pattern EMBEDDED_WATCH_5 =
            Pattern.compile(".*(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S4 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s4(?![0-9]).*");
    private static final Pattern EMBEDDED_VELA_WATCH =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)(s[35-9]|h1)|(redmi|红米)(watch|手表)[4-9])(?!active|lite|[0-9]).*");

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
        if (normalized.matches("(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)" + SUFFIX)) return WATCH_5;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s4" + SUFFIX)) return WATCH_S4;
        if (normalized.matches("((xiaomi|小米)(watch|手表)(s[35-9]|h1)|(redmi|红米)(watch|手表)[4-9])" + SUFFIX)) {
            return VELA_WATCH;
        }
        return null;
    }

    static WearableProfile fromLogMetadata(String name, String model) {
        WearableProfile directName = fromBluetoothName(name);
        if (directName != null) return directName;
        WearableProfile directModel = fromBluetoothName(model);
        if (directModel != null) return directModel;
        WearableProfile embeddedName = fromEmbeddedText(name);
        if (embeddedName != null) return embeddedName;
        return fromEmbeddedText(model);
    }

    private static WearableProfile fromEmbeddedText(String text) {
        if (text == null || text.isEmpty() || isVehicleBluetooth(text, 0)) return null;
        String normalized = normalizeBluetoothName(text);
        if (EMBEDDED_BAND_10_PRO.matcher(normalized).matches()) return BAND_10_PRO;
        if (EMBEDDED_BAND_8_PRO.matcher(normalized).matches()) return BAND_8_PRO;
        if (EMBEDDED_BAND_9_PRO.matcher(normalized).matches()) return BAND_9_PRO;
        if (EMBEDDED_STRAIGHT_BAND.matcher(normalized).matches()) return STRAIGHT_BAND;
        if (EMBEDDED_WATCH_5.matcher(normalized).matches()) return WATCH_5;
        if (EMBEDDED_WATCH_S4.matcher(normalized).matches()) return WATCH_S4;
        if (EMBEDDED_VELA_WATCH.matcher(normalized).matches()) return VELA_WATCH;
        return null;
    }

    static boolean isLikelyXiaomiWearable(String name) {
        if (fromBluetoothName(name) != null || fromEmbeddedText(name) != null) return true;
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
