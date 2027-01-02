package com.otrong.carcontrol.wear;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared pure-Java 8 wearable hardware classifier and 4-form-factor bezel resolver used across
 * the phone companion app ({@code :app}) and the Wear Installer ({@code :installer}).
 *
 * <p>Intentionally free of {@code android.*} framework imports so pure JVM JUnit 4 tests execute
 * directly without Android stub exceptions while enforcing 100% consistent device recognition.
 */
public final class WearDeviceClassifier {

    /** {@code android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO} */
    public static final int BT_CLASS_CAR_AUDIO = 0x0420;
    /** {@code android.bluetooth.BluetoothClass.Device.Major.WEARABLE} */
    public static final int BT_MAJOR_WEARABLE = 0x0700;

    public enum Ecosystem {
        XIAOMI_VELA("vela", "小米手环 / 小米·REDMI 手表"),
        ANDROID_WATCH_APK("android_watch", "安卓手表 APK"),
        VIVO_BLUEOS("blueos", "蓝河手表（vivo / iQOO）"),
        HUAMI_ZEPP("zepp", "华米手表（Amazfit / Zepp）"),
        HUAWEI_LITE("huawei_lite", "华为运动手表（GT / FIT）"),
        HUAWEI_STAGE("huawei_stage", "华为智能手表（WATCH 5+ 纯血鸿蒙）"),
        UNSUPPORTED_REDMI_WATCH_4("unsupported_rw4", "REDMI Watch 4（官方未开放跨端通信节点）"),
        UNSUPPORTED_XIAOMI_RTOS("unsupported_xiaomi_rtos", "小米/红米封闭系统机型"),
        UNSUPPORTED_OTHER_RTOS("unsupported_other_rtos", "非开放第三方应用的轻智能穿戴"),
        UNKNOWN_WEARABLE("unknown_wearable", "其他蓝牙穿戴"),
        NON_WEARABLE("non_wearable", "非穿戴设备");

        public final String id;
        public final String label;

        Ecosystem(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public boolean isSupportedWearable() {
            return this == XIAOMI_VELA
                    || this == ANDROID_WATCH_APK
                    || this == VIVO_BLUEOS
                    || this == HUAMI_ZEPP
                    || this == HUAWEI_LITE
                    || this == HUAWEI_STAGE;
        }

        public boolean isInstallerSupported() {
            return this == XIAOMI_VELA || this == ANDROID_WATCH_APK;
        }

        public boolean isUnsupportedWearable() {
            return this == UNSUPPORTED_REDMI_WATCH_4
                    || this == UNSUPPORTED_XIAOMI_RTOS
                    || this == UNSUPPORTED_OTHER_RTOS;
        }
    }

    public enum ScreenFormFactor {
        ROUND("round"),
        SQUARE("square"),
        RECT("rect"),
        CAPSULE("capsule"),
        UNKNOWN("");

        public final String wireToken;

        ScreenFormFactor(String wireToken) {
            this.wireToken = wireToken;
        }

        public boolean isKnown() {
            return this != UNKNOWN;
        }

        public static ScreenFormFactor fromWireToken(String raw) {
            if (raw == null) return UNKNOWN;
            String cleaned = raw.trim().toLowerCase(Locale.ROOT);
            if ("round".equals(cleaned)) return ROUND;
            if ("square".equals(cleaned)) return SQUARE;
            if ("rect".equals(cleaned)) return RECT;
            if ("capsule".equals(cleaned)) return CAPSULE;
            return UNKNOWN;
        }
    }

    public enum VelaGeneration {
        NONE,
        SPP_V1,
        VELA_V2
    }

    public static final class Classification {
        private final Ecosystem ecosystem;
        private final ScreenFormFactor screenFormFactor;
        private final VelaGeneration velaGeneration;
        private final String installerProfileKey;
        private final boolean prefersLiteRpk;
        private final boolean xiaomiAndroidWatch;
        private final String canonicalLabel;

        public Classification(
                Ecosystem ecosystem,
                ScreenFormFactor screenFormFactor,
                VelaGeneration velaGeneration,
                String installerProfileKey,
                boolean prefersLiteRpk,
                boolean xiaomiAndroidWatch,
                String canonicalLabel) {
            this.ecosystem = ecosystem == null ? Ecosystem.NON_WEARABLE : ecosystem;
            this.screenFormFactor = screenFormFactor == null ? ScreenFormFactor.UNKNOWN : screenFormFactor;
            this.velaGeneration = velaGeneration == null ? VelaGeneration.NONE : velaGeneration;
            this.installerProfileKey = installerProfileKey == null ? "" : installerProfileKey;
            this.prefersLiteRpk = prefersLiteRpk;
            this.xiaomiAndroidWatch = xiaomiAndroidWatch;
            this.canonicalLabel = canonicalLabel == null ? "" : canonicalLabel;
        }

        public Ecosystem ecosystem() {
            return ecosystem;
        }

        public ScreenFormFactor screenFormFactor() {
            return screenFormFactor;
        }

        public VelaGeneration velaGeneration() {
            return velaGeneration;
        }

        public String installerProfileKey() {
            return installerProfileKey;
        }

        public boolean prefersLiteRpk() {
            return prefersLiteRpk;
        }

        public boolean xiaomiAndroidWatch() {
            return xiaomiAndroidWatch;
        }

        public String canonicalLabel() {
            return canonicalLabel;
        }

        public boolean isSupportedWearable() {
            return ecosystem.isSupportedWearable();
        }
    }

    public static final Classification NON_WEARABLE_RESULT = new Classification(
            Ecosystem.NON_WEARABLE, ScreenFormFactor.UNKNOWN, VelaGeneration.NONE, "", false, false, "");
    public static final Classification UNKNOWN_WEARABLE_RESULT = new Classification(
            Ecosystem.UNKNOWN_WEARABLE, ScreenFormFactor.UNKNOWN, VelaGeneration.NONE, "", false, false, "其他蓝牙穿戴");

    private static final String BAND_PREFIX = "(?:小米手环|xiaomi(?:smart)?band|mismartband|miband)";
    private static final Pattern TRAILING_BT_HEX_SUFFIX =
            Pattern.compile("(?:[\\s_-]*\\([0-9a-fA-F]{3,8}\\)|[_-][0-9a-fA-F]{3}|[\\s_-]+(?!2019(?![0-9a-fA-F]))[0-9a-fA-F]{4,12})+$");
    private static final Pattern INTERNAL_MODEL_CODE = Pattern.compile(
            "(?:lchz|miwear|mijia|hqbd3|hmpace)\\.watch\\.[a-z0-9]+");

    private static final Pattern TIZEN_RTOS_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])sm-r(?:3[0-9]{2}|500|8[0-5][0-9])[0-9a-z]*(?![a-z0-9])");
    private static final Pattern OPPO_WATCH_S_RTOS_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])oww265(?![0-9a-z])");
    private static final Pattern REDMI_WATCH_4_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])m231[45]w1(?![0-9a-z])");
    private static final Pattern HUAWEI_WATCH_STAGE_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:soc|rts)-(?:al|lx)[0-9a-z]+(?![a-z0-9])");
    private static final Pattern HUAWEI_WATCH_3_4_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:(?:gll|arc|lna)-(?:al|lx)[0-9a-z]+|mds-al[0-9a-z]+|wds-al00)(?![a-z0-9])");
    private static final Pattern OPPO_SQUARE_WATCH_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:ow(?:19|20)w[1-9]|oww(?:e)?2[0-3][0-9a-z]*)(?![a-z0-9])");
    private static final Pattern OPPO_ONEPLUS_ROUND_WATCH_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:oww(?:e)?2[4-9][0-9a-z]*|opww(?:e)?2[3-9][0-9a-z]*)(?![a-z0-9])");
    private static final Pattern SAMSUNG_WEAR_OS_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:sm-r(?:8[6-9][0-9]|9[0-6][0-9])[0-9a-z]*|sm-l(?:3[0-9]{2}|5[0-9]{2}|70[05])[0-9a-z]*)(?![a-z0-9])");
    private static final Pattern TICWATCH_WEAR_OS_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])wh1[12]0[0-9]{2}(?![a-z0-9])");
    private static final Pattern XIAOMI_WATCH_5_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])m2501w1(?![0-9a-z])");

    private static final Pattern HUAWEI_WATCH_BUDS_PATTERN = Pattern.compile(
            ".*(?:huawei|华为)(?:watch|手表)buds.*");
    private static final Pattern NON_WEARABLE_AUDIO_OR_VEHICLE_PATTERN = Pattern.compile(
            ".*(?:buds|airpods|freebuds|earbuds|earphone|headphone|headset|tws|speaker|soundbar"
                    + "|耳机|音箱|音响|车载蓝牙|车机|caraudio|carmultimedia|androidauto|lynkcovehicle"
                    + "|mouse|keyboard|gamepad|controller|pencil|stylus|键盘|鼠标|手柄).*");

    private static final Pattern BAND_8_PRO_PATTERN = Pattern.compile(
            ".*" + BAND_PREFIX + "8pro(?![0-9]).*");
    private static final Pattern WATCH_H1_PATTERN = Pattern.compile(
            ".*(?:(?:xiaomi|小米)(?:watch|手表)h1e?(?![0-9])|小米腕部心电血压记录仪).*");
    private static final Pattern REDMI_WATCH_4_UNSUPPORTED_PATTERN = Pattern.compile(
            ".*(?:redmi|红米)(?:watch|手表)4(?!active|lite|活力|青春|[0-9]).*");

    private static final Pattern BAND_10_PRO_PATTERN = Pattern.compile(
            ".*" + BAND_PREFIX + "10pro(?![0-9]).*");
    private static final Pattern BAND_9_PRO_PATTERN = Pattern.compile(
            ".*" + BAND_PREFIX + "(?:9|11)pro(?![0-9]).*");
    private static final Pattern STRAIGHT_BAND_9_11_PATTERN = Pattern.compile(
            ".*" + BAND_PREFIX + "(?:9|10|11)(?!pro|active|lite|活力|青春|[0-9]).*");
    private static final Pattern REDMI_WATCH_5_PATTERN = Pattern.compile(
            ".*(?:redmi|红米)(?:watch|手表)5(?!active|lite|move|活力|青春|[0-9]).*");
    private static final Pattern REDMI_WATCH_6_PATTERN = Pattern.compile(
            ".*(?:redmi|红米)(?:watch|手表)6(?!active|lite|move|活力|青春|[0-9]).*");
    private static final Pattern REDMI_WATCH_7_9_PATTERN = Pattern.compile(
            ".*(?:redmi|红米)(?:watch|手表)[7-9](?!active|lite|move|活力|青春|[0-9]).*");
    private static final Pattern WATCH_S3_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)s3(?![0-9]).*");
    private static final Pattern WATCH_S4_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)s4(?![0-9]).*");
    private static final Pattern WATCH_S5_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)s5(?![0-9]).*");
    private static final Pattern WATCH_S6_9_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)s[6-9](?![0-9]).*");

    private static final Pattern XIAOMI_WATCH_5_6_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)[56](?!active|lite|[0-9]).*");
    private static final Pattern XIAOMI_WATCH_2_OVERSEAS_PATTERN = Pattern.compile(
            ".*(?:xiaomi|小米)(?:watch|手表)2(?:pro)?(?![0-9]).*");

    private static final Pattern UNSUPPORTED_XIAOMI_RTOS_PATTERN = Pattern.compile(
            ".*(?:" + BAND_PREFIX + "(?:[1-7](?:pro)?(?![0-9])|8(?!pro|active|lite|活力|青春|[0-9]))"
                    + "|" + BAND_PREFIX + "(?:8|9|10|11)(?:active|lite|活力版?|青春版?)"
                    + "|(?:redmi|红米)(?:smart)?(?:band|手环)"
                    + "|(?:redmi|红米)(?:watch|手表)(?:[1-3](?!active|lite|活力|青春|[0-9])|[2-9](?:active|lite|活力版?|青春版?)|move(?![a-z0-9]))"
                    + "|(?:xiaomi|小米)?(?:watch|手表)(?:color(?:2|sport|sports|运动版)?|s1(?:pro|active)?(?![0-9])|s2(?![0-9]))"
                    + "|(?:xiaomi|小米)(?:watch|手表)(?:2019|初代|老款|第一代)).*");

    private static final Pattern BLUEOS_SQUARE_PATTERN = Pattern.compile(
            ".*(?:vivo|iqoo)(?:watch|手表)gt[0-9a-z]*.*");
    private static final Pattern BLUEOS_WATCH_PATTERN = Pattern.compile(
            ".*(?:vivo|iqoo)(?:watch|手表).*");
    private static final Pattern ZEPP_WATCH_PATTERN = Pattern.compile(
            ".*(?:amazfit|zepp|华米).*");
    private static final Pattern HUAWEI_WATCH_STAGE_PATTERN = Pattern.compile(
            ".*(?:(?:huawei|华为)(?:watch|手表)(?:(?:[5-9]|1[0-9])(?:pro)?(?![0-9])|十周年款?)"
                    + "|(?:(?:huawei|华为)(?:watch|手表)?|(?:^|[^a-z0-9])watch)(?:ultimate|非凡大师)(?:2|二代)(?![0-9])).*");
    private static final Pattern HUAWEI_LITE_SQUARE_PATTERN = Pattern.compile(
            ".*(?:(?:huawei|华为)(?:watch|手表)?fit|(?:^|[^a-z0-9])watchfit)(?:[2-9]|1[0-9])(?![0-9]).*");
    private static final Pattern HUAWEI_LITE_ROUND_PATTERN = Pattern.compile(
            ".*(?:(?:huawei|华为)(?:watch|手表)?|(?:^|[^a-z0-9])watch)(?:gt(?:(?:[3-9]|1[0-9])(?![0-9])|runner|cyber)|ultimate|非凡大师).*");

    private static final Pattern OPPO_SQUARE_WATCH_PATTERN = Pattern.compile(
            ".*oppo(?:watch|手表)(?:[123](?:pro)?|4pro|se)(?![0-9]).*");
    private static final Pattern OPPO_ONEPLUS_ROUND_WATCH_PATTERN = Pattern.compile(
            ".*(?:oppo(?:watch|手表)x(?:[23](?:mini)?)?(?![0-9])"
                    + "|(?:oneplus|一加)(?:watch|手表)[23]r?(?![0-9])).*");
    private static final Pattern SAMSUNG_GALAXY_WATCH_PATTERN = Pattern.compile(
            ".*(?:samsung|三星)?galaxywatch(?:[4-9](?:classic|pro)?|ultra|fe)(?![0-9]).*");
    private static final Pattern TICWATCH_WEAR_OS_PATTERN = Pattern.compile(
            ".*(?:出门问问)?ticwatch(?:pro(?:3(?:ultra|gps|lte)?|5(?:enduro)?|x|2020|4g)?|atlas|e3|c2\\+?)(?![0-9]).*");
    private static final Pattern HUAWEI_WATCH_3_4_PATTERN = Pattern.compile(
            ".*(?:huawei|华为)(?:watch|手表)[34](?:pro(?:new)?)?(?![0-9]).*");
    private static final Pattern OTHER_WEAR_OS_WATCH_PATTERN = Pattern.compile(
            ".*(?:(?:google)?pixelwatch[1-4]?|fossil(?:gen[56]|sport)|montblancsummit[23]?\\+?|suunto7|gswh1000|moto360)(?![0-9]).*");

    private static final Pattern UNSUPPORTED_OTHER_RTOS_PATTERN = Pattern.compile(
            ".*(?:(?:huawei|华为)(?:watch|手表)?(?:gt[0-9]*|fit[0-9]*|ultimate|d[12]?(?![0-9a-z]))"
                    + "|(?:huawei|华为)(?:smart)?(?:band|手环)"
                    + "|(?:^|[^a-z0-9])watchgt[0-9]*(?:pro|runner|cyber)?(?![0-9])"
                    + "|(?:honor|荣耀)(?:watch|手表|band|手环)"
                    + "|oppo(?:watch|手表)?(?:free|s2?(?![e0-9a-z]))|oppo手环|oppoband"
                    + "|(?:oneplus|一加)(?:watch|手表)(?:1(?:代)?|初代)(?![0-9])|(?:oneplus|一加)(?:band|手环)"
                    + "|(?:samsung|三星)?galaxy(?:watch(?:[13](?:classic)?(?![0-9])|active[12]?(?![0-9]))|fit)"
                    + "|(?:samsung|三星)?gear(?:s[23](?![0-9])|sport|fit)"
                    + "|(?:出门问问)?ticwatchgt[a-z0-9]*).*");

    private WearDeviceClassifier() {}

    public static Classification classify(String rawName) {
        return classify(rawName, 0, 0);
    }

    public static Classification classify(String rawName, int majorDeviceClass, int fullDeviceClass) {
        if (fullDeviceClass == BT_CLASS_CAR_AUDIO) {
            return NON_WEARABLE_RESULT;
        }
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty()) {
            return majorDeviceClass == BT_MAJOR_WEARABLE ? UNKNOWN_WEARABLE_RESULT : NON_WEARABLE_RESULT;
        }
        String lowerRaw = normalizeRaw(trimmed);
        if (HUAWEI_WATCH_BUDS_PATTERN.matcher(lowerRaw).matches()) {
            return unsupported(Ecosystem.UNSUPPORTED_OTHER_RTOS, ScreenFormFactor.ROUND, "HUAWEI WATCH Buds");
        }
        if (NON_WEARABLE_AUDIO_OR_VEHICLE_PATTERN.matcher(lowerRaw).matches()) {
            return NON_WEARABLE_RESULT;
        }

        Classification byCode = classifyByInternalModelCode(trimmed);
        if (byCode != null) {
            return byCode;
        }

        if (lowerRaw.contains("2019") && (lowerRaw.contains("xiaomiwatch") || lowerRaw.contains("小米手表"))) {
            return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.SQUARE, "小米手表 2019");
        }

        String normalized = normalizeWithoutHexSuffix(trimmed);
        if (normalized.isEmpty()) {
            return majorDeviceClass == BT_MAJOR_WEARABLE ? UNKNOWN_WEARABLE_RESULT : NON_WEARABLE_RESULT;
        }
        if ("小米手表".equals(normalized) || "miwatch".equals(normalized)) {
            return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.SQUARE, "小米手表");
        }
        if ("onepluswatch".equals(normalized)
                || "一加手表".equals(normalized)
                || "一加watch".equals(normalized)
                || "galaxywatch".equals(normalized)
                || "samsunggalaxywatch".equals(normalized)) {
            return unsupported(Ecosystem.UNSUPPORTED_OTHER_RTOS, ScreenFormFactor.ROUND, trimmed);
        }

        if (BAND_8_PRO_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.RECT, VelaGeneration.SPP_V1, "BAND_8_PRO", true, "小米手环 8 Pro");
        }
        if (WATCH_H1_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.ROUND, VelaGeneration.SPP_V1, "WATCH_H1", true, "小米 Watch H1");
        }
        if (REDMI_WATCH_4_UNSUPPORTED_PATTERN.matcher(normalized).matches()) {
            return unsupported(Ecosystem.UNSUPPORTED_REDMI_WATCH_4, ScreenFormFactor.SQUARE, "REDMI Watch 4");
        }
        if (UNSUPPORTED_XIAOMI_RTOS_PATTERN.matcher(normalized).matches()
                && !normalized.contains("galaxy") && !normalized.contains("samsung") && !normalized.contains("三星")
                && !normalized.contains("huawei") && !normalized.contains("华为")
                && !normalized.contains("oppo") && !normalized.contains("oneplus") && !normalized.contains("一加")) {
            return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, inferXiaomiRtosFormFactor(normalized), trimmed);
        }

        if (BAND_10_PRO_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.RECT, VelaGeneration.VELA_V2, "BAND_10_PRO", false, "小米手环 10 Pro");
        }
        if (BAND_9_PRO_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.RECT, VelaGeneration.VELA_V2, "BAND_9_PRO", true, "小米手环 9 Pro");
        }
        if (STRAIGHT_BAND_9_11_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.CAPSULE, VelaGeneration.VELA_V2, "STRAIGHT_BAND", true, "小米手环 9 / 10 / 11");
        }
        if (REDMI_WATCH_5_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.SQUARE, VelaGeneration.VELA_V2, "REDMI_WATCH_5", false, "REDMI Watch 5");
        }
        if (REDMI_WATCH_6_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.SQUARE, VelaGeneration.VELA_V2, "REDMI_WATCH_6", false, "REDMI Watch 6");
        }
        if (REDMI_WATCH_7_9_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.SQUARE, VelaGeneration.VELA_V2, "VELA_WATCH", false, "REDMI Watch");
        }
        if (WATCH_S3_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S3", false, "小米 Watch S3");
        }
        if (WATCH_S4_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S4", false, "小米 Watch S4");
        }
        if (WATCH_S5_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S5", false, "小米 Watch S5");
        }
        if (WATCH_S6_9_PATTERN.matcher(normalized).matches()) {
            return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "VELA_WATCH", false, "小米 Watch S");
        }

        if (XIAOMI_WATCH_5_6_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "WATCH_5", true, "小米 Watch 5 / 6");
        }
        if (XIAOMI_WATCH_2_OVERSEAS_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "WEAR_OS_WATCH", true, "Xiaomi Watch 2");
        }

        if (BLUEOS_SQUARE_PATTERN.matcher(normalized).matches()) {
            return new Classification(
                    Ecosystem.VIVO_BLUEOS, ScreenFormFactor.SQUARE, VelaGeneration.NONE,
                    "", false, false, "vivo / iQOO WATCH GT");
        }
        if (BLUEOS_WATCH_PATTERN.matcher(normalized).matches()) {
            return new Classification(
                    Ecosystem.VIVO_BLUEOS, ScreenFormFactor.ROUND, VelaGeneration.NONE,
                    "", false, false, "vivo / iQOO 蓝河手表");
        }

        if (ZEPP_WATCH_PATTERN.matcher(normalized).matches()) {
            return new Classification(
                    Ecosystem.HUAMI_ZEPP, inferZeppFormFactor(normalized), VelaGeneration.NONE,
                    "", false, false, "华米 Amazfit 手表");
        }

        if (HUAWEI_WATCH_STAGE_PATTERN.matcher(normalized).matches()) {
            String stageLabel = (normalized.contains("ultimate") || normalized.contains("非凡大师"))
                    ? "华为 WATCH Ultimate 2"
                    : "华为 WATCH 5";
            return new Classification(
                    Ecosystem.HUAWEI_STAGE, ScreenFormFactor.ROUND, VelaGeneration.NONE,
                    "", false, false, stageLabel);
        }
        if (HUAWEI_LITE_SQUARE_PATTERN.matcher(normalized).matches()) {
            return new Classification(
                    Ecosystem.HUAWEI_LITE, ScreenFormFactor.SQUARE, VelaGeneration.NONE,
                    "", false, false, "华为 WATCH FIT");
        }
        if (HUAWEI_LITE_ROUND_PATTERN.matcher(normalized).matches()) {
            String huaweiLabel = (normalized.contains("ultimate") || normalized.contains("非凡大师"))
                    ? "华为 WATCH Ultimate"
                    : "华为 WATCH GT";
            return new Classification(
                    Ecosystem.HUAWEI_LITE, ScreenFormFactor.ROUND, VelaGeneration.NONE,
                    "", false, false, huaweiLabel);
        }

        if (UNSUPPORTED_OTHER_RTOS_PATTERN.matcher(normalized).matches()) {
            return unsupported(Ecosystem.UNSUPPORTED_OTHER_RTOS, inferOtherRtosFormFactor(normalized), trimmed);
        }

        if (OPPO_SQUARE_WATCH_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.SQUARE, "OPPO_ONEPLUS_WATCH", false, "OPPO Watch");
        }
        if (OPPO_ONEPLUS_ROUND_WATCH_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "OPPO_ONEPLUS_WATCH", false, "OPPO / 一加手表");
        }
        if (SAMSUNG_GALAXY_WATCH_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "SAMSUNG_GALAXY_WATCH", false, "三星 Galaxy Watch");
        }
        if (TICWATCH_WEAR_OS_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "TICWATCH_WEAR_OS", false, "出门问问 TicWatch");
        }
        if (HUAWEI_WATCH_3_4_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "HUAWEI_WATCH_3_4", false, "华为 WATCH 3 / 4");
        }
        if (OTHER_WEAR_OS_WATCH_PATTERN.matcher(normalized).matches()) {
            return androidWatch(ScreenFormFactor.ROUND, "WEAR_OS_WATCH", false, "Wear OS 智能手表");
        }

        if (majorDeviceClass == BT_MAJOR_WEARABLE) {
            return UNKNOWN_WEARABLE_RESULT;
        }
        return NON_WEARABLE_RESULT;
    }

    /**
     * Resolves a 4-form-factor screen bezel from an explicit wire token, device model label,
     * or connected transport summary string (e.g. {@code "OPPO Watch 4 Pro · 蓝牙直连"}).
     */
    public static ScreenFormFactor resolveScreenFormFactorFromLabel(String rawLabel) {
        if (rawLabel == null) return ScreenFormFactor.UNKNOWN;
        String trimmed = rawLabel.trim();
        if (trimmed.isEmpty()) return ScreenFormFactor.UNKNOWN;

        ScreenFormFactor exactWire = ScreenFormFactor.fromWireToken(trimmed);
        if (exactWire.isKnown()) {
            return exactWire;
        }

        // Strip trailing transport annotations like " · 小米运动健康" or " (C5:03)" for clean matching
        String candidate = trimmed;
        int dotIdx = candidate.indexOf(" · ");
        if (dotIdx > 0) {
            candidate = candidate.substring(0, dotIdx).trim();
        }
        Classification classified = classify(candidate, 0, 0);
        if (classified.screenFormFactor().isKnown()) {
            return classified.screenFormFactor();
        }
        Classification fullClassified = classify(trimmed, 0, 0);
        if (fullClassified.screenFormFactor().isKnown()) {
            return fullClassified.screenFormFactor();
        }

        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("胶囊")) return ScreenFormFactor.CAPSULE;
        if (lower.contains("窄矩")) return ScreenFormFactor.RECT;
        if (lower.contains("手环") || lower.contains("band")) {
            return lower.contains("pro") ? ScreenFormFactor.RECT : ScreenFormFactor.CAPSULE;
        }
        if (lower.contains("方表")
                || lower.contains("square")
                || lower.contains("bip")
                || lower.contains("gts")
                || lower.contains("redmi watch")
                || lower.contains("红米手表")) {
            return ScreenFormFactor.SQUARE;
        }
        if (lower.contains("圆表") || lower.contains("watch") || lower.contains("手表")) {
            return ScreenFormFactor.ROUND;
        }
        return ScreenFormFactor.UNKNOWN;
    }

    /**
     * Resolves a known {@link ScreenFormFactor} only when {@code rawLabel} matches a concrete
     * wearable hardware model fingerprint (excluding generic transport placeholders such as
     * {@code "Android Watch · 蓝牙直连"} or {@code "小米穿戴设备 (C5:03) · 小米运动健康"} and bare
     * wire tokens). Protects known device geometry (e.g. {@code REDMI Watch 5/6}) against stale
     * or misreported legacy {@code hello.screen} tokens.
     */
    public static ScreenFormFactor resolveModelSpecificScreenFormFactor(String rawLabel) {
        if (rawLabel == null) return ScreenFormFactor.UNKNOWN;
        String trimmed = rawLabel.trim();
        if (trimmed.isEmpty() || ScreenFormFactor.fromWireToken(trimmed).isKnown()) {
            return ScreenFormFactor.UNKNOWN;
        }
        String candidate = trimmed;
        int dotIdx = candidate.indexOf(" · ");
        if (dotIdx > 0) {
            candidate = candidate.substring(0, dotIdx).trim();
        }
        Classification classified = classify(candidate, 0, 0);
        if (classified.screenFormFactor().isKnown()) {
            return classified.screenFormFactor();
        }
        Classification fullClassified = classify(trimmed, 0, 0);
        if (fullClassified.screenFormFactor().isKnown()) {
            return fullClassified.screenFormFactor();
        }
        return ScreenFormFactor.UNKNOWN;
    }

    private static Classification classifyByInternalModelCode(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (TIZEN_RTOS_HW_CODE.matcher(lower).find()) {
            ScreenFormFactor form = lower.contains("sm-r3") ? ScreenFormFactor.RECT : ScreenFormFactor.ROUND;
            return unsupported(Ecosystem.UNSUPPORTED_OTHER_RTOS, form, "三星 Tizen 穿戴");
        }
        if (OPPO_WATCH_S_RTOS_HW_CODE.matcher(lower).find()) {
            return unsupported(Ecosystem.UNSUPPORTED_OTHER_RTOS, ScreenFormFactor.ROUND, "OPPO Watch S");
        }
        if (REDMI_WATCH_4_HW_CODE.matcher(lower).find()) {
            return unsupported(Ecosystem.UNSUPPORTED_REDMI_WATCH_4, ScreenFormFactor.SQUARE, "REDMI Watch 4");
        }
        if (XIAOMI_WATCH_5_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.ROUND, "WATCH_5", true, "小米 Watch 5");
        }
        if (HUAWEI_WATCH_STAGE_HW_CODE.matcher(lower).find()) {
            return new Classification(
                    Ecosystem.HUAWEI_STAGE, ScreenFormFactor.ROUND, VelaGeneration.NONE,
                    "", false, false, "华为 WATCH 5");
        }
        if (HUAWEI_WATCH_3_4_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.ROUND, "HUAWEI_WATCH_3_4", false, "华为 WATCH 3 / 4");
        }
        if (OPPO_SQUARE_WATCH_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.SQUARE, "OPPO_ONEPLUS_WATCH", false, "OPPO Watch");
        }
        if (OPPO_ONEPLUS_ROUND_WATCH_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.ROUND, "OPPO_ONEPLUS_WATCH", false, "OPPO / 一加手表");
        }
        if (SAMSUNG_WEAR_OS_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.ROUND, "SAMSUNG_GALAXY_WATCH", false, "三星 Galaxy Watch");
        }
        if (TICWATCH_WEAR_OS_HW_CODE.matcher(lower).find()) {
            return androidWatch(ScreenFormFactor.ROUND, "TICWATCH_WEAR_OS", false, "出门问问 TicWatch");
        }
        Matcher matcher = INTERNAL_MODEL_CODE.matcher(lower);
        while (matcher.find()) {
            String code = matcher.group();
            if (code.startsWith("lchz.watch.n65")) {
                return unsupported(Ecosystem.UNSUPPORTED_REDMI_WATCH_4, ScreenFormFactor.SQUARE, "REDMI Watch 4");
            }
            if (code.startsWith("lchz.watch.m67")) {
                return vela(ScreenFormFactor.RECT, VelaGeneration.SPP_V1, "BAND_8_PRO", true, "小米手环 8 Pro");
            }
            if (code.startsWith("mijia.watch.n60")) {
                return vela(ScreenFormFactor.ROUND, VelaGeneration.SPP_V1, "WATCH_H1", true, "小米 Watch H1");
            }
            if (code.startsWith("miwear.watch.p67")) {
                return vela(ScreenFormFactor.RECT, VelaGeneration.VELA_V2, "BAND_10_PRO", false, "小米手环 10 Pro");
            }
            if (code.startsWith("miwear.watch.n67")) {
                return vela(ScreenFormFactor.RECT, VelaGeneration.VELA_V2, "BAND_9_PRO", true, "小米手环 9 Pro");
            }
            if (code.startsWith("miwear.watch.n66")
                    || code.startsWith("miwear.watch.o66")
                    || code.startsWith("miwear.watch.q66")) {
                return vela(ScreenFormFactor.CAPSULE, VelaGeneration.VELA_V2, "STRAIGHT_BAND", true, "小米手环 9 / 10 / 11");
            }
            if (code.equals("mijia.watch.n62s")
                    || code.startsWith("mijia.watch.o62")
                    || code.startsWith("miwear.watch.o63")) {
                return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S4", false, "小米 Watch S4");
            }
            if (code.startsWith("mijia.watch.n62")) {
                return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S3", false, "小米 Watch S3");
            }
            if (code.startsWith("miwear.watch.p62") || code.startsWith("miwear.watch.q63")) {
                return vela(ScreenFormFactor.ROUND, VelaGeneration.VELA_V2, "WATCH_S5", false, "小米 Watch S5");
            }
            if (code.startsWith("miwear.watch.o65")) {
                return vela(ScreenFormFactor.SQUARE, VelaGeneration.VELA_V2, "REDMI_WATCH_5", false, "REDMI Watch 5");
            }
            if (code.startsWith("miwear.watch.p65")) {
                return vela(ScreenFormFactor.SQUARE, VelaGeneration.VELA_V2, "REDMI_WATCH_6", false, "REDMI Watch 6");
            }
            if (code.startsWith("miwear.watch.m66")) {
                return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.CAPSULE, "小米手环 8");
            }
            if (code.startsWith("hqbd3.watch.l67") || code.startsWith("hmpace.watch.l66")) {
                return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.RECT, "小米手环 7 Pro");
            }
            if (code.startsWith("mijia.watch.l61")) {
                return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.ROUND, "小米手表 S1 / S2");
            }
            if (code.startsWith("miwear.watch.q65a")) {
                return unsupported(Ecosystem.UNSUPPORTED_XIAOMI_RTOS, ScreenFormFactor.SQUARE, "REDMI Watch Active");
            }
        }
        return null;
    }

    private static ScreenFormFactor inferZeppFormFactor(String normalized) {
        if (normalized.contains("square")
                || normalized.contains("bip")
                || normalized.contains("gts")) {
            return ScreenFormFactor.SQUARE;
        }
        if (normalized.contains("active")
                && !normalized.contains("active2")
                && !normalized.contains("activeedge")) {
            return ScreenFormFactor.SQUARE;
        }
        return ScreenFormFactor.ROUND;
    }

    private static ScreenFormFactor inferXiaomiRtosFormFactor(String normalized) {
        if (normalized.contains("band") || normalized.contains("手环")) {
            if (normalized.contains("pro") || normalized.contains("redmi") || normalized.contains("红米")
                    || normalized.contains("active")) {
                return ScreenFormFactor.RECT;
            }
            return ScreenFormFactor.CAPSULE;
        }
        if (normalized.contains("redmi") || normalized.contains("红米") || normalized.contains("2019")) {
            return ScreenFormFactor.SQUARE;
        }
        return ScreenFormFactor.ROUND;
    }

    private static ScreenFormFactor inferOtherRtosFormFactor(String normalized) {
        if (normalized.contains("band") || normalized.contains("手环")
                || normalized.contains("galaxyfit") || normalized.contains("gearfit")) {
            return ScreenFormFactor.RECT;
        }
        if (normalized.contains("fit")
                || normalized.contains("oppowatchfree")
                || normalized.contains("watchd")
                || normalized.contains("手表d")) {
            return ScreenFormFactor.SQUARE;
        }
        return ScreenFormFactor.ROUND;
    }

    private static Classification vela(
            ScreenFormFactor screenFormFactor,
            VelaGeneration generation,
            String profileKey,
            boolean prefersLite,
            String canonicalLabel) {
        return new Classification(
                Ecosystem.XIAOMI_VELA,
                screenFormFactor,
                generation,
                profileKey,
                prefersLite,
                false,
                canonicalLabel);
    }

    private static Classification androidWatch(
            ScreenFormFactor screenFormFactor,
            String profileKey,
            boolean xiaomiAndroidWatch,
            String canonicalLabel) {
        return new Classification(
                Ecosystem.ANDROID_WATCH_APK,
                screenFormFactor,
                VelaGeneration.NONE,
                profileKey,
                false,
                xiaomiAndroidWatch,
                canonicalLabel);
    }

    private static Classification unsupported(
            Ecosystem ecosystem,
            ScreenFormFactor screenFormFactor,
            String canonicalLabel) {
        return new Classification(
                ecosystem,
                screenFormFactor,
                VelaGeneration.NONE,
                "",
                false,
                false,
                canonicalLabel);
    }

    public static String normalizeWithoutHexSuffix(String text) {
        if (text == null) return "";
        String stripped = TRAILING_BT_HEX_SUFFIX.matcher(text.trim()).replaceFirst("");
        return normalizeRaw(stripped);
    }

    public static String normalizeRaw(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(Locale.ROOT).trim();
        String separatedDigits = lower.replaceAll("(?<=\\d)[\\s\\p{Zs}_-]+(?=\\d)", "\u001f");
        return separatedDigits.replaceAll("[\\s\\p{Zs}_-]+", "").replace('\u001f', ' ');
    }
}
