package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

enum WearableProfile {
    MANUAL_LITE(R.string.manual_lite, InstallTarget.BAND_LITE),
    MANUAL_FULL(R.string.manual_full, InstallTarget.BAND),
    BAND_10_PRO(R.string.band_10_pro, InstallTarget.BAND),
    BAND_8_PRO(R.string.band_8_pro, InstallTarget.BAND_LITE),
    BAND_9_PRO(R.string.band_9_pro, InstallTarget.BAND_LITE),
    STRAIGHT_BAND(R.string.straight_band, InstallTarget.BAND_LITE),
    WATCH_S4(R.string.watch_s4, InstallTarget.BAND_LITE),
    REDMI_WATCH_4(R.string.redmi_watch_4, InstallTarget.BAND),
    VELA_WATCH(R.string.vela_watch, InstallTarget.BAND),
    WATCH_5(R.string.watch_5, InstallTarget.WATCH);

    private static final String BAND_PREFIX = "(小米手环|xiaomi(smart)?band|mismartband|miband)";
    private static final String SUFFIX =
            "(nfc版?|esim版?|sport|ceramic|陶瓷版|特别版|标准版|蓝牙版|41mm|42mm|46mm|47mm){0,2}([-_]?[0-9a-f]{4,12})?";

    private static final Pattern INTERNAL_MODEL_CODE = Pattern.compile(
            "(?:lchz|miwear|mijia|hqbd3)\\.watch\\.[a-z0-9]+");
    private static final Pattern EMBEDDED_BAND_10_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "10pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_8_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "8pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_9_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "9pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_STRAIGHT_BAND =
            Pattern.compile(".*" + BAND_PREFIX + "(9|10|11)(?!pro|active|lite|[0-9]).*");
    private static final Pattern EMBEDDED_WATCH_5 =
            Pattern.compile(".*(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S4 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s4(?![0-9]).*");
    private static final Pattern EMBEDDED_REDMI_WATCH_4 =
            Pattern.compile(".*(redmi|红米)(watch|手表)4(?!active|lite|[0-9]).*");
    private static final Pattern EMBEDDED_VELA_WATCH =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)(s[35-9]|h1)|(redmi|红米)(watch|手表)[5-9])(?!active|lite|[0-9]).*");
    private static final Pattern EMBEDDED_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(" + BAND_PREFIX + "([1-7](pro)?(?![0-9])|8(?!pro|[0-9]))"
                    + "|" + BAND_PREFIX + "(8|9|10|11)active"
                    + "|(redmi|红米)(smart)?(band|手环)[0-9]*"
                    + "|(redmi|红米)(watch|手表)([1-3](?![0-9])|[4-9](active|lite))).*");

    final int label;
    final InstallTarget target;

    WearableProfile(int label, InstallTarget target) {
        this.label = label;
        this.target = target;
    }

    /** First-generation Xiaomi SPP quick-app devices (Band 8 Pro, REDMI Watch 4) use SPP V1 + AES-CCM. */
    boolean prefersV1Spp() {
        return this == BAND_8_PRO || this == REDMI_WATCH_4;
    }

    /** Generic RPK selections probe Vela V2 first and fall back to Xiaomi SPP V1 if V2 session init times out. */
    boolean allowsV1SppFallback() {
        return this == MANUAL_LITE || this == MANUAL_FULL || this == VELA_WATCH;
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

    static WearableProfile fromInternalModelCode(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        Matcher matcher = INTERNAL_MODEL_CODE.matcher(lower);
        while (matcher.find()) {
            String code = matcher.group();
            if (code.equals("lchz.watch.m67")) return BAND_8_PRO;
            if (code.equals("lchz.watch.n65")) return REDMI_WATCH_4;
            if (code.startsWith("miwear.watch.p67")) return BAND_10_PRO;
            if (code.startsWith("miwear.watch.n67")) return BAND_9_PRO;
            if (code.startsWith("miwear.watch.n66")
                    || code.startsWith("miwear.watch.o66")
                    || code.startsWith("miwear.watch.q66")) {
                return STRAIGHT_BAND;
            }
            if (code.equals("mijia.watch.n62s") || code.startsWith("mijia.watch.o62")) {
                return WATCH_S4;
            }
            if (code.equals("mijia.watch.n62")
                    || code.startsWith("miwear.watch.o65")
                    || code.startsWith("miwear.watch.p65")
                    || code.startsWith("miwear.watch.p62")) {
                return VELA_WATCH;
            }
        }
        return null;
    }

    static boolean isUnsupportedXiaomiRtos(String name, String model) {
        if (fromLogMetadata(name, model) != null) return false;
        return matchesUnsupportedRtos(model) || matchesUnsupportedRtos(name);
    }

    private static boolean matchesUnsupportedRtos(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        if (lower.contains("miwear.watch.m66") || lower.contains("hqbd3.watch.l67")) {
            return true;
        }
        String normalized = normalizeBluetoothName(text);
        return EMBEDDED_RTOS_UNSUPPORTED.matcher(normalized).matches();
    }

    static WearableProfile fromBluetoothName(String name) {
        if (name == null) return null;
        WearableProfile byCode = fromInternalModelCode(name);
        if (byCode != null) return byCode;
        String normalized = normalizeBluetoothName(name);
        if (normalized.matches(BAND_PREFIX + "10pro" + SUFFIX)) return BAND_10_PRO;
        if (normalized.matches(BAND_PREFIX + "8pro" + SUFFIX)) return BAND_8_PRO;
        if (normalized.matches(BAND_PREFIX + "9pro" + SUFFIX)) return BAND_9_PRO;
        if (normalized.matches(BAND_PREFIX + "(9|10|11)" + SUFFIX)) return STRAIGHT_BAND;
        if (normalized.matches("(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)" + SUFFIX)) return WATCH_5;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s4" + SUFFIX)) return WATCH_S4;
        if (normalized.matches("(redmi|红米)(watch|手表)4" + SUFFIX)) return REDMI_WATCH_4;
        if (normalized.matches("((xiaomi|小米)(watch|手表)(s[35-9]|h1)|(redmi|红米)(watch|手表)[5-9])" + SUFFIX)) {
            return VELA_WATCH;
        }
        return null;
    }

    static WearableProfile fromLogMetadata(String name, String model) {
        WearableProfile byModelCode = fromInternalModelCode(model);
        if (byModelCode != null) return byModelCode;
        WearableProfile byNameCode = fromInternalModelCode(name);
        if (byNameCode != null) return byNameCode;
        WearableProfile directName = fromBluetoothName(name);
        if (directName != null) return directName;
        WearableProfile directModel = fromBluetoothName(model);
        if (directModel != null) return directModel;
        WearableProfile embeddedModel = fromEmbeddedText(model);
        if (embeddedModel != null) return embeddedModel;
        return fromEmbeddedText(name);
    }

    private static WearableProfile fromEmbeddedText(String text) {
        if (text == null || text.isEmpty() || isVehicleBluetooth(text, 0)) return null;
        WearableProfile byCode = fromInternalModelCode(text);
        if (byCode != null) return byCode;
        String normalized = normalizeBluetoothName(text);
        if (EMBEDDED_BAND_10_PRO.matcher(normalized).matches()) return BAND_10_PRO;
        if (EMBEDDED_BAND_8_PRO.matcher(normalized).matches()) return BAND_8_PRO;
        if (EMBEDDED_BAND_9_PRO.matcher(normalized).matches()) return BAND_9_PRO;
        if (EMBEDDED_STRAIGHT_BAND.matcher(normalized).matches()) return STRAIGHT_BAND;
        if (EMBEDDED_WATCH_5.matcher(normalized).matches()) return WATCH_5;
        if (EMBEDDED_WATCH_S4.matcher(normalized).matches()) return WATCH_S4;
        if (EMBEDDED_REDMI_WATCH_4.matcher(normalized).matches()) return REDMI_WATCH_4;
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
