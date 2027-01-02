package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

enum WearableProfile {
    MANUAL_LITE(R.string.manual_lite, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    MANUAL_FULL(R.string.manual_full, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    BAND_10_PRO(R.string.band_10_pro, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, true),
    BAND_8_PRO(R.string.band_8_pro, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    BAND_9_PRO(R.string.band_9_pro, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    STRAIGHT_BAND(R.string.straight_band, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    WATCH_S3(R.string.watch_s3, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    WATCH_S4(R.string.watch_s4, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    WATCH_S5(R.string.watch_s5, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, true, true),
    WATCH_H1(R.string.watch_h1, InstallTarget.BAND_LITE, Category.VELA_LITE_DEFAULT, false, false),
    REDMI_WATCH_5(R.string.redmi_watch_5, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    REDMI_WATCH_6(R.string.redmi_watch_6, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    VELA_WATCH(R.string.vela_watch, InstallTarget.BAND, Category.VELA_FULL_DEFAULT, false, false),
    WATCH_5(R.string.watch_5, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    OPPO_ONEPLUS_WATCH(R.string.oppo_oneplus_watch, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    SAMSUNG_GALAXY_WATCH(R.string.samsung_galaxy_watch, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    TICWATCH_WEAR_OS(R.string.ticwatch_wear_os, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    HUAWEI_WATCH_3_4(R.string.huawei_watch_3_4, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    WEAR_OS_WATCH(R.string.wear_os_watch, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, false, false),
    /** Preserved for SharedPreferences backwards compatibility; not exposed in domestic UI catalogs. */
    WATCH_2(R.string.watch_2, InstallTarget.WATCH, Category.ANDROID_WATCH_APK, true, false);

    enum Category {
        /** A: Android / Wear OS / HarmonyOS 2-4 dual-framework smart watch sideloaded with Watch APK via USB OTG or wireless ADB. */
        ANDROID_WATCH_APK,
        /** B: Vela full RPK by default (with quick switch to Lite if lagging or low storage). */
        VELA_FULL_DEFAULT,
        /** C: Vela Lite RPK by default (with optional manual switch to full RPK). */
        VELA_LITE_DEFAULT,
        /** D: Unsupported wearables (no package offered). */
        UNSUPPORTED
    }

    record UnsupportedInfo(String reason, String alternatives) {}

    record DisambiguationHint(String message, List<WearableProfile> options) {}

    private static final String BAND_PREFIX = "(小米手环|xiaomi(smart)?band|mismartband|miband)";
    private static final String SUFFIX =
            "(nfc版?|esim版?|ecg版?|gps版?|lte版?|wifi版?|sport|ceramic|陶瓷三彩釉版?|陶瓷版|全金属版?|金属版?|15周年纪念版?|15周年版?|特别版|标准版|蓝牙版|原神定制版|原神版|理想汽车定制版?|理想定制版?|太空探索|至臻版|典藏版|活力款|时尚款|运动款|铂黑|冰川灰|星云|钛金属|40mm|41mm|42mm|43mm|44mm|45mm|46mm|47mm|48mm){0,2}(\\([0-9a-f]{3,8}\\)|[-_][0-9a-f]{3,12}|[0-9a-f]{4,12})?";

    private static final String STANDALONE_PHONE_HINT =
            "若暂不更换穿戴设备，也可仅在手机端安装「口袋车控」独立使用多车原生座舱、下拉控制中心快捷磁贴、语音与 NFC 控车。";

    /**
     * Strips trailing Classic/BLE MAC hex suffixes (e.g. "Xiaomi Smart Band 8 4F2A", "小米手表 S2_3F4E",
     * "Galaxy Watch6 (A1B2)") before collapsing spaces so digits in the MAC suffix do not merge into
     * the model generation number (preserving "2019" for the 2019 Mi Watch).
     */
    private static final Pattern TRAILING_BT_HEX_SUFFIX =
            Pattern.compile("(?:[\\s_-]*\\([0-9a-fA-F]{3,8}\\)|[\\s_-]+(?!2019(?![0-9a-fA-F]))[0-9a-fA-F]{4,12})+$");

    private static final Pattern INTERNAL_MODEL_CODE = Pattern.compile(
            "(?:lchz|miwear|mijia|hqbd3|hmpace)\\.watch\\.[a-z0-9]+");
    private static final Pattern HUAWEI_WATCH_3_4_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:(?:gll|arc|lna)-(?:al|lx)[0-9a-z]+|mds-al[0-9a-z]+|wds-al00)(?![a-z0-9])");
    private static final Pattern OPPO_ONEPLUS_WATCH_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:ow(?:19|20)w[1-9]|oww(?:e)?2[0-9][0-9a-z]*|opww(?:e)?2[3-9][0-9a-z]*)(?![a-z0-9])");
    private static final Pattern SAMSUNG_WEAR_OS_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:sm-r(?:8[6-9][0-9]|9[0-6][0-9])[0-9a-z]*|sm-l(?:3[0-9]{2}|5[0-9]{2}|70[05])[0-9a-z]*)(?![a-z0-9])");
    private static final Pattern SAMSUNG_TIZEN_RTOS_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])sm-r(?:3[0-9]{2}|500|8[0-5][0-9])[0-9a-z]*(?![a-z0-9])");
    private static final Pattern TICWATCH_WEAR_OS_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])wh1[12]0[0-9]{2}(?![a-z0-9])");
    private static final Pattern REDMI_WATCH_4_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])m231[45]w1(?![0-9a-z])");

    private static final Pattern EMBEDDED_BAND_10_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "10pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_8_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "8pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_BAND_9_PRO =
            Pattern.compile(".*" + BAND_PREFIX + "9pro(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_STRAIGHT_BAND =
            Pattern.compile(".*" + BAND_PREFIX + "(9|10|11)(?!pro|active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_WATCH_5 =
            Pattern.compile(".*(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)(?![0-9]).*");
    private static final Pattern EMBEDDED_OPPO_ONEPLUS_WATCH = Pattern.compile(
            ".*(?:oppo(?:watch|手表)(?:[123](?:pro)?|4pro|se|x(?:[23](?:mini)?)?)(?![0-9a-z])"
                    + "|(?:oneplus|一加)(?:watch|手表)[23]r?(?![0-9a-z])).*");
    private static final Pattern EMBEDDED_SAMSUNG_GALAXY_WATCH = Pattern.compile(
            ".*(?:samsung|三星)?galaxywatch(?:[4-9](?:classic|pro)?|ultra|fe)(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_TICWATCH_WEAR_OS = Pattern.compile(
            ".*(?:出门问问)?ticwatch(?:pro(?:3(?:ultra|gps|lte)?|5(?:enduro)?|x|2020|4g)?|atlas|e3|c2\\+?)(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_OTHER_WEAR_OS = Pattern.compile(
            ".*(?:(?:google)?pixelwatch[1-4]?|fossil(?:gen[56]|sport)|montblancsummit[23]?\\+?|suunto7|gswh1000|moto360)(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_HUAWEI_WATCH_3_4 =
            Pattern.compile(".*(huawei|华为)(watch|手表)[34](pro(new)?)?(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S3 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s3(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S4 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s4(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_S5 =
            Pattern.compile(".*(xiaomi|小米)(watch|手表)s5(?![0-9]).*");
    private static final Pattern EMBEDDED_WATCH_H1 =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)h1e?(?![0-9a-z])|小米腕部心电血压记录仪).*");
    private static final Pattern EMBEDDED_REDMI_WATCH_4 =
            Pattern.compile(".*(redmi|红米)(watch|手表)4(?!active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_REDMI_WATCH_5 =
            Pattern.compile(".*(redmi|红米)(watch|手表)5(?!active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_REDMI_WATCH_6 =
            Pattern.compile(".*(redmi|红米)(watch|手表)6(?!active|lite|活力|青春|[0-9]).*");
    private static final Pattern EMBEDDED_VELA_WATCH =
            Pattern.compile(".*((xiaomi|小米)(watch|手表)s[6-9]|(redmi|红米)(watch|手表)[7-9])(?!active|lite|活力|青春|[0-9]).*");

    private static final Pattern EMBEDDED_OPPO_ONEPLUS_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(?:oppo(?:watch|手表)?(?:free[0-9a-z]*|s(?![e0-9a-z]))"
                    + "|oppo手环[0-9a-z]*|oppoband[0-9a-z]*"
                    + "|(?:oneplus|一加)(?:watch|手表)(?:1(?:代)?|初代)(?![0-9a-z])"
                    + "|(?:oneplus|一加)(?:band|手环)[0-9a-z]*).*");
    private static final Pattern EMBEDDED_SAMSUNG_TIZEN_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(?:(?:samsung|三星)?galaxy(?:watch(?:[13](?:classic)?|active[12]?)|fit[0-9a-z]*)"
                    + "|(?:samsung|三星)?gear(?:s[23]|sport|fit[0-9a-z]*))(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_TICWATCH_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(?:出门问问)?ticwatchgt[a-z0-9]*.*");
    private static final Pattern EMBEDDED_HUAWEI_NEXT_UNSUPPORTED = Pattern.compile(
            ".*((huawei|华为)(watch|手表)([5-9]|1[0-9])(?![0-9])"
                    + "|纯血鸿蒙|harmonyosnext|harmonyos[5-9]|鸿蒙next|鸿蒙[5-9]).*");
    private static final Pattern EMBEDDED_HUAWEI_LITE_UNSUPPORTED = Pattern.compile(
            ".*((huawei|华为)(watch|手表)?(gt[0-9a-z]*|fit[0-9a-z]*|ultimate[0-9a-z]*|buds|d[12]?(?![0-9a-z]))"
                    + "|(huawei|华为)(smart)?(band|手环)[0-9a-z]*"
                    + "|(^|[^a-z0-9])watchgt[0-9]*(pro|runner|cyber)?(?![0-9a-z])).*");
    private static final Pattern EMBEDDED_STORE_ONLY = Pattern.compile(
            ".*(xiaomi|小米)?(watch|手表)(color(2|sport|sports|运动版)?|s1(pro|active)?|s2)(?![0-9a-z]).*");
    private static final Pattern EMBEDDED_WATCH_2019 = Pattern.compile(
            ".*(xiaomi|小米)(watch|手表)(2019|初代|老款|第一代).*");
    private static final Pattern EMBEDDED_ACTIVE_LITE = Pattern.compile(
            ".*(" + BAND_PREFIX + "(8|9|10|11)(active|lite|活力版?|青春版?)"
                    + "|(redmi|红米)(watch|手表)([2-9](active|lite|活力版?|青春版?)|move(?![a-z0-9]))).*");
    private static final Pattern EMBEDDED_REDMI_BAND_UNSUPPORTED = Pattern.compile(
            ".*(redmi|红米)(smart)?(band|手环)[0-9a-z]*.*");
    private static final Pattern EMBEDDED_RTOS_UNSUPPORTED = Pattern.compile(
            ".*(" + BAND_PREFIX + "([1-7](pro)?(?![0-9])|8(?!pro|active|lite|活力|青春|[0-9]))"
                    + "|(redmi|红米)(watch|手表)[1-3](?!active|lite|活力|青春|[0-9])).*");

    final int label;
    final InstallTarget target;
    final Category category;
    final boolean unverified;
    final boolean noQuickAppLimit;

    WearableProfile(int label, InstallTarget target, Category category,
                    boolean unverified, boolean noQuickAppLimit) {
        this.label = label;
        this.target = target;
        this.category = category;
        this.unverified = unverified;
        this.noQuickAppLimit = noQuickAppLimit;
    }

    /** True for Category A Android / Wear OS / HarmonyOS 2-4 watches installed via USB OTG or wireless ADB. */
    boolean isAndroidWatchApk() {
        return target == InstallTarget.WATCH;
    }

    /** True for OPPO Watch full-smart series and OnePlus Watch 2/3 (ColorOS Watch / Wear OS). */
    boolean isOppoOnePlusWatch() {
        return this == OPPO_ONEPLUS_WATCH;
    }

    /** True for watches whose stock charger is wireless-only (no USB data pins when idle). */
    boolean usesWirelessOnlyCharging() {
        return this == HUAWEI_WATCH_3_4 || this == SAMSUNG_GALAXY_WATCH;
    }

    /**
     * Huawei WATCH 3 / 4 series on HarmonyOS 2-4 exposes legacy TCP ADB/HDC directly on port 5555
     * with on-watch authorization confirmation rather than Android 11+ mDNS six-digit pairing.
     */
    boolean usesLegacyDirectAdbPort() {
        return this == HUAWEI_WATCH_3_4;
    }

    /** Returns the effective RPK target when a user toggles Full <-> Lite without re-selecting device. */
    InstallTarget resolveTarget(InstallTarget override) {
        if (!target.isRpk()) return target;
        if (override != null && override.isRpk()) return override;
        return target;
    }

    /** True for Vela models subject to the typical 20-quick-app firmware limit (10 Pro and S5 have none). */
    boolean hasQuickAppLimit() {
        return target.isRpk() && !noQuickAppLimit;
    }

    /** First-generation Xiaomi SPP quick-app devices (Band 8 Pro, Watch H1) use SPP V1 + AES-CCM. */
    boolean prefersV1Spp() {
        return this == BAND_8_PRO || this == WATCH_H1;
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
        if (HUAWEI_WATCH_3_4_CODE.matcher(lower).find()) {
            return HUAWEI_WATCH_3_4;
        }
        if (OPPO_ONEPLUS_WATCH_CODE.matcher(lower).find()) {
            return OPPO_ONEPLUS_WATCH;
        }
        if (SAMSUNG_WEAR_OS_CODE.matcher(lower).find()) {
            return SAMSUNG_GALAXY_WATCH;
        }
        if (TICWATCH_WEAR_OS_CODE.matcher(lower).find()) {
            return TICWATCH_WEAR_OS;
        }
        Matcher matcher = INTERNAL_MODEL_CODE.matcher(lower);
        while (matcher.find()) {
            String code = matcher.group();
            if (code.startsWith("lchz.watch.m67")) return BAND_8_PRO;
            if (code.startsWith("mijia.watch.n60")) return WATCH_H1;
            if (code.startsWith("miwear.watch.p67")) return BAND_10_PRO;
            if (code.startsWith("miwear.watch.n67")) return BAND_9_PRO;
            if (code.startsWith("miwear.watch.n66")
                    || code.startsWith("miwear.watch.o66")
                    || code.startsWith("miwear.watch.q66")) {
                return STRAIGHT_BAND;
            }
            if (code.equals("mijia.watch.n62s")
                    || code.startsWith("mijia.watch.o62")
                    || code.startsWith("miwear.watch.o63")) {
                return WATCH_S4;
            }
            if (code.startsWith("mijia.watch.n62")) return WATCH_S3;
            if (code.startsWith("miwear.watch.p62") || code.startsWith("miwear.watch.q63")) {
                return WATCH_S5;
            }
            if (code.startsWith("miwear.watch.o65")) return REDMI_WATCH_5;
            if (code.startsWith("miwear.watch.p65")) return REDMI_WATCH_6;
        }
        return null;
    }

    static UnsupportedInfo classifyUnsupported(String name, String model) {
        if (fromLogMetadata(name, model) != null) return null;
        UnsupportedInfo info = classifyUnsupportedText(model);
        return info != null ? info : classifyUnsupportedText(name);
    }

    private static UnsupportedInfo classifyUnsupportedText(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        if (SAMSUNG_TIZEN_RTOS_CODE.matcher(lower).find()) {
            return new UnsupportedInfo(
                    "属于早期三星 Tizen 系统（如 Galaxy Watch 1/3、Active/Active2）或 RTOS 手环（Galaxy Fit），无法安装 Wear OS 手表 APK。",
                    "三星穿戴仅支持搭载 Wear OS 的 Galaxy Watch4 / 5 / 6 / 7 / 8 / Ultra / FE 系列。"
                            + STANDALONE_PHONE_HINT);
        }
        if (lower.contains("lchz.watch.n65") || REDMI_WATCH_4_HW_CODE.matcher(lower).find()) {
            return redmiWatch4UnsupportedInfo();
        }
        if (lower.contains("miwear.watch.m66")
                || lower.contains("hqbd3.watch.l67")
                || lower.contains("hmpace.watch.l66")) {
            return new UnsupportedInfo(
                    "属于轻智能 RTOS 固件，硬件不含快应用引擎，无法安装任何第三方 RPK。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 全系）或 B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5、手环 10 Pro）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (lower.contains("mijia.watch.l61")) {
            return new UnsupportedInfo(
                    "仅支持官方应用商店，无法侧载或蓝牙直装口袋车控第三方包。",
                    "可替代方向：B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5）或 A 类（OPPO/一加全智能表、三星 Galaxy Watch4+、小米 Watch 5/6、TicWatch、华为 WATCH 3/4）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (lower.contains("miwear.watch.q65a")) {
            return new UnsupportedInfo(
                    "Active / Lite / 活力版入门款不含完整快应用直装支持，无法安装口袋车控表端。",
                    "可替代方向：B 类（REDMI Watch 5/6、手环 10 Pro）或 C 类（手环 8 Pro、9 Pro、9/10/11 全系）。"
                            + STANDALONE_PHONE_HINT);
        }
        String rawNormalized = normalizeBluetoothName(text);
        if (EMBEDDED_WATCH_2019.matcher(rawNormalized).matches()) {
            return new UnsupportedInfo(
                    "2019 老款小米手表系统与连接协议过旧，不支持口袋车控表端。",
                    "可替代方向：A 类（小米 Watch 5/6、OPPO/一加全智能表、三星 Galaxy Watch4+、TicWatch）或 B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5）。"
                            + STANDALONE_PHONE_HINT);
        }
        String normalized = normalizeWithoutBtHexSuffix(text);
        if (EMBEDDED_SAMSUNG_TIZEN_RTOS_UNSUPPORTED.matcher(normalized).matches()
                || normalized.equals("galaxywatch")
                || normalized.equals("samsunggalaxywatch")) {
            return new UnsupportedInfo(
                    "属于早期三星 Tizen 系统（初代 Galaxy Watch、Watch3、Active/Active2、Gear S2/S3）或 RTOS 手环（Galaxy Fit），无 Wear OS 环境，无法安装手表 APK。",
                    "三星穿戴支持搭载 Wear OS 的 Galaxy Watch4 / 5 / 6 / 7 / 8 / Ultra / FE 全系。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_TICWATCH_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "TicWatch GTH / GTA / GTK / GTX 系列属于轻智能 RTOS 运动表，非 Wear OS 系统，无法安装手表 APK。",
                    "出门问问穿戴支持搭载 Wear OS 的 TicWatch Pro 3 / Pro X / Pro 5 / Atlas / E3 / C2+ 系列。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_OPPO_ONEPLUS_RTOS_UNSUPPORTED.matcher(normalized).matches()
                || normalized.equals("onepluswatch")
                || normalized.equals("一加手表")
                || normalized.equals("一加watch")) {
            return new UnsupportedInfo(
                    "属于纯轻智能 RTOS 穿戴固件，无 Android 内核与开发者选项，无法安装手表 APK。",
                    "OPPO / 一加穿戴支持 OPPO Watch 1–4 Pro / SE / X / X2 / X3 全智能系列（需切至全智能模式）与一加手表 2 / 2R / 3。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_HUAWEI_NEXT_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "搭载纯血鸿蒙 HarmonyOS NEXT（5.0+ 单框架 Stage 模型），已移除安卓兼容层，不支持通过本助手无线 ADB 侧载手表 APK。",
                    "本助手无线 ADB 直装 APK 仅适用华为 WATCH 3 / 4 数字系列（HarmonyOS 2–4 双框架）；华为 WATCH 5 / 6+ 请安装 Stage 表端 .hap（hdc install 或手表应用市场）并配合手机端「口袋车控」与华为运动健康连接。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_HUAWEI_LITE_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "采用 LiteOS / 轻鸿蒙架构，无安卓兼容层与无线 ADB，不支持安装手表 APK。",
                    "华为穿戴仅支持 WATCH 3 / 4 数字系列（HarmonyOS 2–4 双框架，配安卓或未升 NEXT 的鸿蒙 2–4 手机）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_REDMI_WATCH_4.matcher(normalized).matches()) {
            return redmiWatch4UnsupportedInfo();
        }
        if (EMBEDDED_STORE_ONLY.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "仅支持官方应用商店，无法侧载或蓝牙直装口袋车控第三方包。",
                    "可替代方向：B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5）或 A 类（OPPO/一加全智能表、三星 Galaxy Watch4+、小米 Watch 5/6、华为 WATCH 3/4 鸿蒙 2–4）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_WATCH_2019.matcher(normalized).matches()
                || normalized.equals("小米手表") || normalized.equals("miwatch")) {
            return new UnsupportedInfo(
                    "2019 老款小米手表系统与连接协议过旧，不支持口袋车控表端。",
                    "可替代方向：A 类（小米 Watch 5/6、OPPO/一加全智能表、三星 Galaxy Watch4+、华为 WATCH 3/4 鸿蒙 2–4）或 B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_ACTIVE_LITE.matcher(normalized).matches()
                && !normalized.contains("galaxy") && !normalized.contains("三星") && !normalized.contains("samsung")) {
            return new UnsupportedInfo(
                    "Active / Lite / Move / 活力版 / 青春版入门款不含完整快应用引擎，无法安装口袋车控表端。",
                    "可替代方向：B 类（REDMI Watch 5/6、手环 10 Pro）或 C 类（手环 8 Pro、9 Pro、9/10/11 全系）。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_REDMI_BAND_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "REDMI 手环系列（含搭载轻量 Vela 系统但未内置快应用引擎的 REDMI 手环 3，以及 REDMI 手环 1 / 2）不支持安装第三方快应用 RPK。",
                    "红米穿戴支持 REDMI Watch 5（含 eSIM）/ 6，手环支持小米手环 8 Pro–11 全系。"
                            + STANDALONE_PHONE_HINT);
        }
        if (EMBEDDED_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return new UnsupportedInfo(
                    "属于轻智能 RTOS 固件，硬件不含快应用引擎，无法安装任何第三方 RPK。",
                    "可替代方向：C 类（手环 8 Pro、9 Pro、9/10/11 全系）或 B 类（REDMI Watch 5/6、小米 Watch S3/S4/S5、手环 10 Pro）。"
                            + STANDALONE_PHONE_HINT);
        }
        return null;
    }

    private static UnsupportedInfo redmiWatch4UnsupportedInfo() {
        return new UnsupportedInfo(
                "REDMI Watch 4（lchz.watch.n65）虽内置快应用引擎且可刷入 RPK，但小米官方「小米运动健康」未向该机型开放 XMS 第三方应用跨端通信节点（始终返回空设备列表），无法与手机端同步车况或控车。",
                "红米手表请选用 REDMI Watch 5（含 eSIM）/ 6；手环支持小米手环 8 Pro–11 全系，圆表支持小米 Watch S3 / S4 / S5。"
                        + STANDALONE_PHONE_HINT);
    }

    static boolean isUnsupportedXiaomiRtos(String name, String model) {
        return classifyUnsupported(name, model) != null;
    }

    static DisambiguationHint disambiguateModelQuery(String query) {
        if (query == null) return null;
        String normalized = normalizeWithoutBtHexSuffix(query);
        if (normalized.isEmpty()) return null;
        if (normalized.equals("oppo") || normalized.equals("oppowatch")
                || normalized.equals("oppo手表") || normalized.equals("oppo穿戴")
                || normalized.equals("一加") || normalized.equals("oneplus")
                || normalized.equals("coloros") || normalized.equals("coloroswatch")
                || normalized.equals("欢太") || normalized.equals("欢太健康")) {
            return new DisambiguationHint(
                    "OPPO / 一加手表请确认模式与系列：OPPO Watch 1 / 2 / 3 / 4 Pro / SE / X / X2 / X3 与一加手表 2 / 2R / 3 支持安装手表 APK（必须先切回「全智能模式」，国行推荐插原装充电底座连手机 OTG 3 秒直装，免第三方工具）；OPPO Watch Free、OPPO Watch S 与一加手表 1 代为纯轻智能 RTOS 不支持表端（可仅装手机端独立控车）。",
                    Collections.singletonList(OPPO_ONEPLUS_WATCH));
        }
        if (normalized.equals("三星") || normalized.equals("samsung")
                || normalized.equals("三星手表") || normalized.equals("samsungwatch")
                || normalized.equals("galaxy") || normalized.equals("oneuiwatch")) {
            return new DisambiguationHint(
                    "三星手表请区分系统：Galaxy Watch4 / 5 / 6 / 7 / 8 / Ultra / FE 搭载 Wear OS，支持 mDNS 无线调试直装手表 APK（配对前请先临时关闭手表蓝牙保持 WLAN 在线，遇到公共 Wi-Fi AP 隔离请切换手机热点）；早期 Watch 1/3、Active/Active2（Tizen 系统）与 Galaxy Fit 手环不支持表端。",
                    Collections.singletonList(SAMSUNG_GALAXY_WATCH));
        }
        if (normalized.equals("ticwatch") || normalized.equals("出门问问")
                || normalized.equals("mobvoi") || normalized.equals("ticwatchpro")) {
            return new DisambiguationHint(
                    "出门问问 TicWatch 请区分系列：TicWatch Pro 3 / Pro X / Pro 5 / Enduro / Atlas / E3 / C2+（Wear OS 2–4）支持无线调试（mDNS 6 位配对码或 5555 直连）与 4 触点数据线 OTG 安装手表 APK；TicWatch GTH / GTA / GTK / GTX 轻智能 RTOS 表不支持表端。",
                    Collections.singletonList(TICWATCH_WEAR_OS));
        }
        if (normalized.equals("pixel") || normalized.equals("pixelwatch")
                || normalized.equals("googlewatch") || normalized.equals("googlepixelwatch")
                || normalized.equals("fossil") || normalized.equals("suunto")
                || normalized.equals("montblanc") || normalized.equals("xiaomiwatch2")
                || normalized.equals("xiaomiwatch2pro") || normalized.equals("小米watch2")
                || normalized.equals("小米watch2pro") || normalized.equals("小米手表2")
                || normalized.equals("小米手表2pro")) {
            return new DisambiguationHint(
                    "标准 Wear OS 智能手表（Google Pixel Watch 1–4、海外版 Xiaomi Watch 2 / 2 Pro、Fossil Gen 5/6、万宝龙 Summit、Suunto 7 等）均支持安装手表 APK：连接 Wi-Fi 后 / 配对前请先临时关闭手表蓝牙保持 WLAN 在线，开启「无线调试」即可通过 mDNS 自动发现端口安装（遇公共 Wi-Fi AP 隔离请改连本手机热点）。",
                    Collections.singletonList(WEAR_OS_WATCH));
        }
        if (normalized.equals("wearos") || normalized.equals("安卓手表") || normalized.equals("智能手表")) {
            return new DisambiguationHint(
                    "Wear OS / 安卓全智能手表均支持安装腕上车控手表 APK（支持 mDNS 自动发现配对/连接双端口、免守护直连与 OTG 底座直装；连接后/配对前请临时关闭手表蓝牙保 WLAN 在线，遇公共 Wi-Fi AP 隔离请切手机热点）。请选择你的手表品牌：",
                    Arrays.asList(OPPO_ONEPLUS_WATCH, WATCH_5, SAMSUNG_GALAXY_WATCH, TICWATCH_WEAR_OS, WEAR_OS_WATCH));
        }
        if (normalized.equals("vivo") || normalized.equals("vivowatch") || normalized.equals("vivo手表")
                || normalized.equals("iqoo") || normalized.equals("iqoowatch") || normalized.equals("iqoo手表")
                || normalized.contains("蓝河") || normalized.contains("blueos")
                || normalized.matches("(?:vivo|iqoo)(?:watch|手表)[0-9a-z]*")) {
            return new DisambiguationHint(
                    "vivo / iQOO 手表（蓝河 BlueOS 系统，如 vivo WATCH 3 / 5 / 6 / GT / GT 2、iQOO WATCH / GT）使用专属蓝河 .rpk 独立通道（非 Wear OS APK，也非小米 Vela）：请先在「手机」栏安装口袋车控主应用，前往官网蓝河教程获取表端包并在「口袋车控 → 穿戴设备」切至「蓝河手表（vivo / iQOO）」配合 vivo 健康双连使用。",
                    Collections.emptyList());
        }
        if (normalized.contains("华米") || normalized.contains("amazfit") || normalized.contains("zepp")) {
            return new DisambiguationHint(
                    "华米 / Amazfit 手表（Zepp OS）已上架官方应用商店（非 Wear OS APK，也非小米 Vela）：请先在「手机」栏安装口袋车控主应用，并在手机官方「Zepp」App 应用商店搜索安装「口袋车控」配合使用。",
                    Collections.emptyList());
        }
        if (normalized.equals("oppowatch5") || normalized.equals("oppo手表5")) {
            return new DisambiguationHint(
                    "OPPO Watch 5 请在手表「设置 → 关于手表」核对：若含 Android 版本且可连点版本号开启「开发者选项 → USB 调试」，可点下方卡片尝试底座 OTG 或无线安装；若为无开发者选项的轻智能系统，可仅装手机端独立控车。",
                    Collections.singletonList(OPPO_ONEPLUS_WATCH));
        }
        if (normalized.equals("华为") || normalized.equals("huawei")
                || normalized.equals("华为手表") || normalized.equals("huaweiwatch")
                || normalized.equals("华为穿戴") || normalized.equals("鸿蒙")
                || normalized.equals("harmonyos")) {
            return new DisambiguationHint(
                    "华为穿戴请区分系列与系统：仅 WATCH 3 / 4 数字系列（HarmonyOS 2–4 双框架）支持通过 5555 端口免守护无线安装手表 APK（需配安卓或未升 NEXT 的鸿蒙 2–4 手机）；WATCH GT / FIT / 手环系列（轻鸿蒙）与 WATCH 5 / 纯血鸿蒙 NEXT 均不支持（可仅在安卓或鸿蒙 2–4 手机上独立控车）。",
                    Collections.singletonList(HUAWEI_WATCH_3_4));
        }
        if (normalized.equals("红米") || normalized.equals("redmi")
                || normalized.equals("红米手表") || normalized.equals("redmiwatch")
                || normalized.equals("红米穿戴")) {
            return new DisambiguationHint(
                    "红米（REDMI）穿戴支持：REDMI Watch 6 与 REDMI Watch 5 / 5 eSIM（Vela V2）支持完整版 RPK；REDMI Watch 4（官方小米运动健康未开放第三方应用跨端通信节点）、REDMI 手环 1–3（含无快应用引擎的 REDMI 手环 3）、REDMI Watch 1–3 及 Active / Lite / Move / 青春版不支持表端（可仅装手机端独立控车）。请选择你的型号：",
                    Arrays.asList(REDMI_WATCH_6, REDMI_WATCH_5));
        }
        if (normalized.contains("红米s4") || normalized.contains("redmis4")) {
            return new DisambiguationHint(
                    "没有「红米 S4」这个型号：若为「小米 Watch S4」可点下方卡片安装完整版 RPK；若为「REDMI Watch 4」，因官方小米运动健康未开放第三方跨端通信节点暂不支持表端（可仅装手机端独立控车）。",
                    Collections.singletonList(WATCH_S4));
        }
        if (normalized.equals("s5") || normalized.equals("小米s5")
                || (normalized.contains("s5")
                && !normalized.contains("redmi") && !normalized.contains("红米")
                && !normalized.contains("oppo") && !normalized.contains("oneplus") && !normalized.contains("一加")
                && !normalized.contains("samsung") && !normalized.contains("三星") && !normalized.contains("galaxy")
                && !normalized.contains("ticwatch") && !normalized.contains("pixel")
                && !normalized.contains("harmonyos") && !normalized.contains("huawei")
                && !normalized.contains("华为"))) {
            return new DisambiguationHint(
                    "「S5」易与「Watch 5」混淆：Watch S5 为 B 类 Vela 普通 RPK（蓝牙直装，待验证），小米 Watch 5 为 A 类安卓手表 APK（无线 ADB）。请二选一：",
                    Arrays.asList(WATCH_S5, WATCH_5));
        }
        if (normalized.matches(".*(手环|band)8(标准版|nfc版?)?$")
                && !normalized.contains("pro")
                && !normalized.contains("oppo") && !normalized.contains("一加")
                && !normalized.contains("huawei") && !normalized.contains("华为")) {
            return new DisambiguationHint(
                    "注意区分 Pro 与标准版：小米手环 8 标准版属于 D 类（不支持表端，可仅用手机端独立控车），小米手环 8 Pro 属于 C 类（Lite RPK，SPP V1 免解绑直装）。",
                    Collections.singletonList(BAND_8_PRO));
        }
        if ((normalized.contains("active") || normalized.contains("lite")
                || normalized.contains("move")
                || normalized.contains("活力") || normalized.contains("青春"))
                && (normalized.contains("band") || normalized.contains("手环")
                || normalized.contains("watch") || normalized.contains("手表")
                || normalized.contains("redmi") || normalized.contains("红米"))
                && !normalized.contains("oppo") && !normalized.contains("oneplus") && !normalized.contains("一加")
                && !normalized.contains("galaxy") && !normalized.contains("samsung") && !normalized.contains("三星")
                && !normalized.contains("huawei") && !normalized.contains("华为")) {
            return new DisambiguationHint(
                    "注意区分 Active / Lite / Move（活力版 / 青春版）与标准版：入门款属于 D 类（不支持表端，可仅装手机端独立控车），请确认是否为标准版或 Pro。",
                    Collections.emptyList());
        }
        if (normalized.matches(".*(手环|band)(9|10|11)(标准版|nfc版?|陶瓷版|全金属版?|金属版?)?$")
                && !normalized.contains("pro")
                && !normalized.contains("oppo") && !normalized.contains("一加")
                && !normalized.contains("huawei") && !normalized.contains("华为")) {
            return new DisambiguationHint(
                    "注意区分 Pro 与标准版：手环 10 Pro 默认 B 类普通 RPK，9 Pro 与 9/10/11 全系（标准 / NFC / 陶瓷 / 金属版）默认 C 类 Lite RPK。",
                    Arrays.asList(BAND_10_PRO, BAND_9_PRO, STRAIGHT_BAND));
        }
        return null;
    }

    static WearableProfile fromBluetoothName(String name) {
        if (name == null) return null;
        WearableProfile byCode = fromInternalModelCode(name);
        if (byCode != null) return byCode;
        String normalized = normalizeWithoutBtHexSuffix(name);
        if (normalized.matches(BAND_PREFIX + "10pro" + SUFFIX)) return BAND_10_PRO;
        if (normalized.matches(BAND_PREFIX + "8pro" + SUFFIX)) return BAND_8_PRO;
        if (normalized.matches(BAND_PREFIX + "9pro" + SUFFIX)) return BAND_9_PRO;
        if (normalized.matches(BAND_PREFIX + "(9|10|11)" + SUFFIX)) return STRAIGHT_BAND;
        if (normalized.matches("(xiaomiwatch[56]|小米watch[56]|小米手表[56]|m2501w1)" + SUFFIX)) return WATCH_5;
        if (normalized.matches("(oppo(watch|手表)([123](pro)?|4pro|se|x([23](mini)?)?)|(oneplus|一加)(watch|手表)[23]r?)" + SUFFIX)) {
            return OPPO_ONEPLUS_WATCH;
        }
        if (normalized.matches("(samsung|三星)?galaxywatch([4-9](classic|pro)?|ultra|fe)" + SUFFIX)) {
            return SAMSUNG_GALAXY_WATCH;
        }
        if (normalized.matches("(出门问问)?ticwatch(pro(3(ultra|gps|lte)?|5(enduro)?|x|2020|4g)?|atlas|e3|c2\\+?)" + SUFFIX)) {
            return TICWATCH_WEAR_OS;
        }
        if (normalized.matches("((google)?pixelwatch[1-4]?|fossil(gen[56]|sport)|montblancsummit[23]?\\+?|suunto7|gswh1000|moto360)" + SUFFIX)) {
            return WEAR_OS_WATCH;
        }
        if (normalized.matches("(huawei|华为)(watch|手表)[34](pro(new)?)?" + SUFFIX)) return HUAWEI_WATCH_3_4;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s3" + SUFFIX)) return WATCH_S3;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s4" + SUFFIX)) return WATCH_S4;
        if (normalized.matches("(xiaomi|小米)(watch|手表)s5" + SUFFIX)) return WATCH_S5;
        if (normalized.matches("((xiaomi|小米)(watch|手表)h1e?|小米腕部心电血压记录仪)" + SUFFIX)) return WATCH_H1;
        if (normalized.matches("(redmi|红米)(watch|手表)5" + SUFFIX)) return REDMI_WATCH_5;
        if (normalized.matches("(redmi|红米)(watch|手表)6" + SUFFIX)) return REDMI_WATCH_6;
        if (normalized.matches("((xiaomi|小米)(watch|手表)s[6-9]|(redmi|红米)(watch|手表)[7-9])" + SUFFIX)) {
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
        String normalized = normalizeWithoutBtHexSuffix(text);
        if (EMBEDDED_BAND_10_PRO.matcher(normalized).matches()) return BAND_10_PRO;
        if (EMBEDDED_BAND_8_PRO.matcher(normalized).matches()) return BAND_8_PRO;
        if (EMBEDDED_BAND_9_PRO.matcher(normalized).matches()) return BAND_9_PRO;
        if (EMBEDDED_STRAIGHT_BAND.matcher(normalized).matches()) return STRAIGHT_BAND;
        if (EMBEDDED_WATCH_5.matcher(normalized).matches()) return WATCH_5;
        if (EMBEDDED_OPPO_ONEPLUS_WATCH.matcher(normalized).matches()
                && !EMBEDDED_OPPO_ONEPLUS_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return OPPO_ONEPLUS_WATCH;
        }
        if (EMBEDDED_SAMSUNG_GALAXY_WATCH.matcher(normalized).matches()
                && !EMBEDDED_SAMSUNG_TIZEN_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return SAMSUNG_GALAXY_WATCH;
        }
        if (EMBEDDED_TICWATCH_WEAR_OS.matcher(normalized).matches()
                && !EMBEDDED_TICWATCH_RTOS_UNSUPPORTED.matcher(normalized).matches()) {
            return TICWATCH_WEAR_OS;
        }
        if (EMBEDDED_OTHER_WEAR_OS.matcher(normalized).matches()) {
            return WEAR_OS_WATCH;
        }
        if (EMBEDDED_HUAWEI_WATCH_3_4.matcher(normalized).matches()
                && !EMBEDDED_HUAWEI_NEXT_UNSUPPORTED.matcher(normalized).matches()) {
            return HUAWEI_WATCH_3_4;
        }
        if (EMBEDDED_WATCH_S3.matcher(normalized).matches()) return WATCH_S3;
        if (EMBEDDED_WATCH_S4.matcher(normalized).matches()) return WATCH_S4;
        if (EMBEDDED_WATCH_S5.matcher(normalized).matches()) return WATCH_S5;
        if (EMBEDDED_WATCH_H1.matcher(normalized).matches()) return WATCH_H1;
        if (EMBEDDED_REDMI_WATCH_5.matcher(normalized).matches()) return REDMI_WATCH_5;
        if (EMBEDDED_REDMI_WATCH_6.matcher(normalized).matches()) return REDMI_WATCH_6;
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
                || normalized.contains("红米watch")
                || normalized.contains("红米手表")
                || normalized.contains("小米腕部心电血压记录仪")
                || normalized.contains("xiaomismartband")
                || normalized.contains("xiaomiband")
                || normalized.contains("mismartband")
                || normalized.contains("miband")
                || normalized.contains("redmiband")
                || normalized.contains("redmismartband")
                || normalized.contains("小米手环")
                || normalized.contains("红米手环")
                || normalized.contains("oppowatch")
                || normalized.contains("oppo手表")
                || normalized.contains("onepluswatch")
                || normalized.contains("一加手表")
                || normalized.contains("一加watch")
                || normalized.contains("galaxywatch")
                || normalized.contains("galaxyfit")
                || normalized.contains("三星watch")
                || normalized.contains("三星手表")
                || normalized.contains("ticwatch")
                || normalized.contains("pixelwatch")
                || normalized.contains("huaweiwatch")
                || normalized.contains("华为watch")
                || normalized.contains("华为手表");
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

    private static String normalizeWithoutBtHexSuffix(String text) {
        String stripped = TRAILING_BT_HEX_SUFFIX.matcher(text.trim()).replaceFirst("");
        return normalizeBluetoothName(stripped);
    }

    private static String normalizeBluetoothName(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Zs}]+", "");
    }
}
