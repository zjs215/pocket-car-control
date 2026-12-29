package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.PowerManager;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Correlates XMS query results with local Bluetooth and companion-app observations.
 * A Bluetooth peer or an installed tool alone cannot establish the state of an XMS node.
 */
final class WearConnectionDiagnostics {
    static final String MI_HEALTH_PACKAGE = "com.mi.health";
    static final String LEGACY_MI_WEAR_PACKAGE = "com.xiaomi.wearable";
    static final String VIVO_HEALTH_PACKAGE = "com.vivo.health";
    static final String ZEPP_PACKAGE = "com.huami.watch.hmwatchmanager";

    private static final String BAND_PREFIX = "(?:小米手环|xiaomi(?:smart)?band|mismartband|miband)";
    private static final Pattern TRAILING_BT_HEX_SUFFIX =
            Pattern.compile("(?:[\\s_-]*\\([0-9a-fA-F]{3,8}\\)|[\\s_-]+(?!2019(?![0-9a-fA-F]))[0-9a-fA-F]{4,12})+$");
    private static final Pattern INTERNAL_MODEL_CODE = Pattern.compile(
            "(?:lchz|miwear|mijia|hqbd3|hmpace)\\.watch\\.[a-z0-9]+");
    private static final Pattern ANDROID_WATCH_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])(?:sm-r(?:8[6-9][0-9]|9[0-6][0-9])[0-9a-z]*|sm-l(?:3[0-9]{2}|5[0-9]{2}|70[05])[0-9a-z]*"
                    + "|(?:gll|arc|lna)-(?:al|lx)[0-9a-z]+|mds-al(?:00|10)|wds-al00"
                    + "|wh1[12]0[0-9]{2}|ow(?:19|20)w[1-9]|oww(?:e)?2[0-9][0-9a-z]*|opww(?:e)?2[3-9][0-9a-z]*)(?![a-z0-9])");
    private static final Pattern TIZEN_RTOS_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])sm-r(?:3[0-9]{2}|500|8[0-5][0-9])[0-9a-z]*(?![a-z0-9])");
    private static final Pattern REDMI_WATCH_4_HW_CODE = Pattern.compile(
            "(?:^|[^a-z0-9])m231[45]w1(?![0-9a-z])");

    private static final Pattern VELA_SPP_V1_PATTERN = Pattern.compile(
            ".*(?:" + BAND_PREFIX + "8pro(?![0-9])"
                    + "|(?:xiaomi|小米)(?:watch|手表)h1e?(?![0-9])"
                    + "|小米腕部心电血压记录仪).*");
    private static final Pattern REDMI_WATCH_4_UNSUPPORTED_PATTERN = Pattern.compile(
            ".*(?:(?:redmi|红米)(?:watch|手表)4(?!active|lite|活力|青春|[0-9])"
                    + "|m231[45]w1(?![0-9a-z])).*");
    private static final Pattern VELA_V2_PATTERN = Pattern.compile(
            ".*(?:" + BAND_PREFIX + "(?:9pro|10pro|(?:9|10|11)(?!pro|active|lite|活力|青春))(?![0-9])"
                    + "|(?:redmi|红米)(?:watch|手表)[5-9](?!active|lite|move|活力|青春|[0-9])"
                    + "|(?:xiaomi|小米)(?:watch|手表)s[3-9](?![0-9])).*");
    private static final Pattern XIAOMI_ANDROID_WATCH_PATTERN = Pattern.compile(
            ".*(?:(?:xiaomi|小米)(?:watch|手表)(?:[56](?!active|lite|[0-9])|2(?:pro)?(?![0-9]))|m2501w1(?![0-9])).*");
    private static final Pattern UNSUPPORTED_XIAOMI_RTOS_PATTERN = Pattern.compile(
            ".*(?:" + BAND_PREFIX + "(?:[1-7](?:pro)?(?![0-9])|8(?!pro|active|lite|活力|青春|[0-9]))"
                    + "|" + BAND_PREFIX + "(?:8|9|10|11)(?:active|lite|活力版?|青春版?)"
                    + "|(?:redmi|红米)(?:smart)?(?:band|手环)"
                    + "|(?:redmi|红米)(?:watch|手表)(?:[1-3](?!active|lite|活力|青春|[0-9])|[2-9](?:active|lite|活力版?|青春版?)|move(?![a-z0-9]))"
                    + "|(?:xiaomi|小米)?(?:watch|手表)(?:color(?:2|sport|sports|运动版)?|s1(?:pro|active)?(?![0-9])|s2(?![0-9]))"
                    + "|(?:xiaomi|小米)(?:watch|手表)(?:2019|初代|老款|第一代)).*");

    private static final Pattern BLUEOS_WATCH_PATTERN = Pattern.compile(
            ".*(?:vivo|iqoo)(?:watch|手表).*");
    private static final Pattern ZEPP_WATCH_PATTERN = Pattern.compile(
            ".*(?:amazfit|zepp|华米).*");

    private static final Pattern OTHER_ANDROID_WATCH_PATTERN = Pattern.compile(
            ".*(?:oppo(?:watch|手表)(?:[123](?:pro)?|4pro|se|x(?:[23](?:mini)?)?)(?![0-9])"
                    + "|(?:oneplus|一加)(?:watch|手表)[23]r?(?![0-9])"
                    + "|(?:samsung|三星)?galaxywatch(?:[4-9](?:classic|pro)?|ultra|fe)(?![0-9])"
                    + "|(?:出门问问)?ticwatch(?:pro(?:3(?:ultra|gps|lte)?|5(?:enduro)?|x|2020|4g)?|atlas|e3|c2\\+?)(?![0-9])"
                    + "|(?:google)?pixelwatch[1-4]?(?![0-9])"
                    + "|fossil(?:gen[56]|sport)(?![0-9])"
                    + "|montblancsummit[23]?\\+?(?![0-9])"
                    + "|suunto7(?![0-9])"
                    + "|(?:huawei|华为)(?:watch|手表)[34](?:pro(?:new)?)?(?![0-9])).*");

    private static final Pattern UNSUPPORTED_OTHER_RTOS_PATTERN = Pattern.compile(
            ".*(?:(?:huawei|华为)(?:watch|手表)?(?:gt[0-9]*|fit[0-9]*|ultimate|d[12]?(?![0-9a-z]))"
                    + "|(?:huawei|华为)(?:watch|手表)(?:[5-9]|1[0-9])(?![0-9])"
                    + "|(?:huawei|华为)(?:smart)?(?:band|手环)"
                    + "|(?:^|[^a-z0-9])watchgt[0-9]*(?:pro|runner|cyber)?(?![0-9])"
                    + "|(?:honor|荣耀)(?:watch|手表|band|手环)"
                    + "|oppo(?:watch|手表)?(?:free|s(?![e0-9a-z]))|oppo手环|oppoband"
                    + "|(?:oneplus|一加)(?:watch|手表)(?:1(?:代)?|初代)(?![0-9])|(?:oneplus|一加)(?:band|手环)"
                    + "|(?:samsung|三星)?galaxy(?:watch(?:[13](?:classic)?(?![0-9])|active[12]?(?![0-9]))|fit)"
                    + "|(?:samsung|三星)?gear(?:s[23](?![0-9])|sport|fit)"
                    + "|(?:出门问问)?ticwatchgt[a-z0-9]*).*");

    private static final Pattern NON_WEARABLE_AUDIO_OR_VEHICLE_PATTERN = Pattern.compile(
            ".*(?:buds|airpods|freebuds|earbuds|earphone|headphone|headset|tws|speaker|soundbar"
                    + "|耳机|音箱|音响|车载蓝牙|车机|caraudio|carmultimedia|androidauto|lynkcovehicle"
                    + "|mouse|keyboard|gamepad|controller|pencil|stylus|键盘|鼠标|手柄).*");

    enum PeerFamily {
        VELA_SPP_V1("小米 Vela SPP V1"),
        VELA_V2("小米/红米 Vela V2"),
        XIAOMI_ANDROID_WATCH("小米安卓全智能表"),
        OTHER_ANDROID_WATCH("安卓/Wear OS 全智能表"),
        BLUEOS_WATCH("vivo/iQOO 蓝河手表"),
        ZEPP_WATCH("华米 Amazfit/Zepp 手表"),
        UNSUPPORTED_REDMI_WATCH_4("REDMI Watch 4（官方未开放跨端通信节点）"),
        UNSUPPORTED_XIAOMI_RTOS("小米/红米封闭系统机型"),
        UNSUPPORTED_OTHER_RTOS("非开放第三方应用的轻智能穿戴"),
        UNKNOWN_WEARABLE("其他蓝牙穿戴");

        final String label;

        PeerFamily(String label) {
            this.label = label;
        }

        boolean isSupportedVela() {
            return this == VELA_SPP_V1 || this == VELA_V2;
        }
    }

    enum Verdict {
        CONNECTED_ACTIVE,
        SERVICE_STOPPED,
        BLUETOOTH_PERMISSION_MISSING,
        BLUETOOTH_DISABLED,
        COMPANION_DISABLED,
        VELA_SERVICE_MISSING,
        VELA_NODE_VISIBLE_NEEDS_AUTH,
        VELA_AUTH_INCOMPLETE,
        VELA_AUTH_TIMEOUT,
        VELA_NODE_VISIBLE_MISSING_OR_MISMATCHED_RPK,
        VELA_NODE_VISIBLE_WAITING_WATCH_OPEN,
        VELA_NODE_VISIBLE_CHECKING,
        VELA_QUERY_PENDING,
        VELA_QUERY_FAILED,
        VELA_XMS_EMPTY_SPP_V1,
        VELA_XMS_EMPTY_POST_INSTALL_RECONNECT,
        VELA_XMS_EMPTY_MI_HEALTH_RESTRICTED_OR_STOPPED,
        VELA_XMS_EMPTY_BT_DISCONNECTED,
        VELA_XMS_EMPTY_CHANNEL_OCCUPIED_OR_AUTH,
        VELA_XMS_EMPTY_NO_PEER_VISIBLE,
        CHANNEL_MISMATCH_XIAOMI_ANDROID_WATCH,
        CHANNEL_MISMATCH_BLUEOS_WATCH,
        CHANNEL_MISMATCH_ZEPP_WATCH,
        CHANNEL_MISMATCH_OTHER_ANDROID_WATCH,
        DEVICE_UNSUPPORTED_REDMI_WATCH_4,
        DEVICE_UNSUPPORTED_XIAOMI_RTOS,
        DEVICE_UNSUPPORTED_OTHER_RTOS,
        BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED,
        WAITING_NON_VELA_CHANNEL
    }

    record ObservedWearablePeer(
            String displayName,
            String maskedSuffix,
            boolean bonded,
            boolean aclConnected,
            boolean gattConnected,
            String transportType,
            PeerFamily family
    ) {
        boolean anyConnected() {
            return aclConnected || gattConnected;
        }

        String shortLabel() {
            String base = (displayName == null || displayName.trim().isEmpty()) ? "蓝牙穿戴设备" : displayName.trim();
            if (maskedSuffix == null || maskedSuffix.trim().isEmpty()) return base;
            return base + " (" + maskedSuffix.trim() + ")";
        }
    }

    record CompanionAppSnapshot(
            String packageName,
            String label,
            boolean installed,
            String versionName,
            long versionCode,
            boolean batteryUnrestricted,
            boolean appEnabled,
            boolean forceStopped
    ) {
        static CompanionAppSnapshot missing(String packageName, String label) {
            return new CompanionAppSnapshot(packageName, label, false, "", 0L, false, false, false);
        }

        boolean batteryRestricted() {
            return installed && !batteryUnrestricted;
        }
    }

    record RuntimeSnapshot(
            boolean bluetoothEnabled,
            boolean btConnectGranted,
            List<ObservedWearablePeer> peers,
            CompanionAppSnapshot miHealth,
            CompanionAppSnapshot vivoHealth,
            CompanionAppSnapshot zeppApp,
            List<String> competingVelaTools,
            boolean hasPendingVelaInstall,
            String pendingVelaVersion,
            String pendingVelaDeviceLabel,
            VendorKeepAlive.RomFamily hostRomFamily
    ) {
        RuntimeSnapshot(
                boolean bluetoothEnabled,
                boolean btConnectGranted,
                List<ObservedWearablePeer> peers,
                CompanionAppSnapshot miHealth,
                CompanionAppSnapshot vivoHealth,
                CompanionAppSnapshot zeppApp,
                List<String> competingVelaTools,
                boolean hasPendingVelaInstall,
                String pendingVelaVersion,
                String pendingVelaDeviceLabel
        ) {
            this(
                    bluetoothEnabled,
                    btConnectGranted,
                    peers,
                    miHealth,
                    vivoHealth,
                    zeppApp,
                    competingVelaTools,
                    hasPendingVelaInstall,
                    pendingVelaVersion,
                    pendingVelaDeviceLabel,
                    VendorKeepAlive.RomFamily.GENERIC);
        }
    }

    record Diagnosis(
            Verdict verdict,
            String logTitle,
            String headline,
            String detail,
            boolean warning,
            String quickActionPackage,
            String quickActionAppName,
            String quickActionButtonLabel
    ) {
        String signature() {
            return verdict.name() + "|" + headline + "|" + quickActionPackage;
        }

        boolean hasModalGuidance() {
            return verdict != Verdict.CONNECTED_ACTIVE
                    && verdict != Verdict.SERVICE_STOPPED
                    && verdict != Verdict.WAITING_NON_VELA_CHANNEL
                    && headline != null
                    && !headline.trim().isEmpty();
        }
    }

    private WearConnectionDiagnostics() {}

    static boolean suggestVelaInsteadOfBlueOs(String name) {
        PeerFamily family = classifyPeerFamily(name, 0, 0);
        return family != null && family.isSupportedVela();
    }

    static boolean isUnsupportedRedmiWatch4(String text) {
        return classifyPeerFamily(text, 0, 0) == PeerFamily.UNSUPPORTED_REDMI_WATCH_4;
    }

    static PeerFamily classifyPeerFamily(String rawName, int majorDeviceClass, int fullDeviceClass) {
        if (fullDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO) {
            return null;
        }
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty()) {
            return majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                    ? PeerFamily.UNKNOWN_WEARABLE : null;
        }
        String lowerRaw = normalizeRaw(trimmed);
        if (NON_WEARABLE_AUDIO_OR_VEHICLE_PATTERN.matcher(lowerRaw).matches()) {
            return null;
        }

        PeerFamily byInternalCode = classifyByInternalModelCode(trimmed);
        if (byInternalCode != null) {
            return byInternalCode;
        }

        if (lowerRaw.contains("2019") && (lowerRaw.contains("xiaomiwatch") || lowerRaw.contains("小米手表"))) {
            return PeerFamily.UNSUPPORTED_XIAOMI_RTOS;
        }

        String normalized = normalizeWithoutHexSuffix(trimmed);
        if (normalized.isEmpty()) {
            return majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                    ? PeerFamily.UNKNOWN_WEARABLE : null;
        }
        if (normalized.equals("小米手表") || normalized.equals("miwatch")) {
            return PeerFamily.UNSUPPORTED_XIAOMI_RTOS;
        }
        if (normalized.equals("onepluswatch") || normalized.equals("一加手表") || normalized.equals("一加watch")
                || normalized.equals("galaxywatch") || normalized.equals("samsunggalaxywatch")) {
            return PeerFamily.UNSUPPORTED_OTHER_RTOS;
        }

        if (VELA_SPP_V1_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.VELA_SPP_V1;
        }
        if (REDMI_WATCH_4_UNSUPPORTED_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.UNSUPPORTED_REDMI_WATCH_4;
        }
        if (UNSUPPORTED_XIAOMI_RTOS_PATTERN.matcher(normalized).matches()
                && !normalized.contains("galaxy") && !normalized.contains("samsung") && !normalized.contains("三星")
                && !normalized.contains("huawei") && !normalized.contains("华为")
                && !normalized.contains("oppo") && !normalized.contains("oneplus") && !normalized.contains("一加")) {
            return PeerFamily.UNSUPPORTED_XIAOMI_RTOS;
        }
        if (VELA_V2_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.VELA_V2;
        }
        if (XIAOMI_ANDROID_WATCH_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.XIAOMI_ANDROID_WATCH;
        }
        if (BLUEOS_WATCH_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.BLUEOS_WATCH;
        }
        if (ZEPP_WATCH_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.ZEPP_WATCH;
        }
        if (UNSUPPORTED_OTHER_RTOS_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.UNSUPPORTED_OTHER_RTOS;
        }
        if (OTHER_ANDROID_WATCH_PATTERN.matcher(normalized).matches()) {
            return PeerFamily.OTHER_ANDROID_WATCH;
        }
        if (majorDeviceClass == BluetoothClass.Device.Major.WEARABLE) {
            return PeerFamily.UNKNOWN_WEARABLE;
        }
        return null;
    }

    private static PeerFamily classifyByInternalModelCode(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (TIZEN_RTOS_HW_CODE.matcher(lower).find()) {
            return PeerFamily.UNSUPPORTED_OTHER_RTOS;
        }
        if (REDMI_WATCH_4_HW_CODE.matcher(lower).find()) {
            return PeerFamily.UNSUPPORTED_REDMI_WATCH_4;
        }
        if (ANDROID_WATCH_HW_CODE.matcher(lower).find()) {
            return PeerFamily.OTHER_ANDROID_WATCH;
        }
        Matcher matcher = INTERNAL_MODEL_CODE.matcher(lower);
        while (matcher.find()) {
            String code = matcher.group();
            if (code.startsWith("lchz.watch.n65")) {
                return PeerFamily.UNSUPPORTED_REDMI_WATCH_4;
            }
            if (code.startsWith("lchz.watch.m67")
                    || code.startsWith("mijia.watch.n60")) {
                return PeerFamily.VELA_SPP_V1;
            }
            if (code.startsWith("miwear.watch.p67")
                    || code.startsWith("miwear.watch.n67")
                    || code.startsWith("miwear.watch.n66")
                    || code.startsWith("miwear.watch.o66")
                    || code.startsWith("miwear.watch.q66")
                    || code.startsWith("mijia.watch.n62")
                    || code.startsWith("mijia.watch.o62")
                    || code.startsWith("miwear.watch.o63")
                    || code.startsWith("miwear.watch.p62")
                    || code.startsWith("miwear.watch.q63")
                    || code.startsWith("miwear.watch.o65")
                    || code.startsWith("miwear.watch.p65")) {
                return PeerFamily.VELA_V2;
            }
            if (code.startsWith("miwear.watch.m66")
                    || code.startsWith("hqbd3.watch.l67")
                    || code.startsWith("hmpace.watch.l66")
                    || code.startsWith("mijia.watch.l61")
                    || code.startsWith("miwear.watch.q65a")) {
                return PeerFamily.UNSUPPORTED_XIAOMI_RTOS;
            }
        }
        return null;
    }

    static Diagnosis evaluate(WearDeviceMode mode,
                              boolean serviceRunning,
                              XiaomiNodeDiscovery.Result nodeResult,
                              String linkStatus,
                              boolean canAuthorize,
                              boolean authorizing,
                              RuntimeSnapshot snapshot) {
        WearDeviceMode effectiveMode = mode == null ? WearDeviceMode.AUTO : mode;
        String safeStatus = linkStatus == null ? "" : linkStatus.trim();

        if (!serviceRunning) {
            return new Diagnosis(
                    Verdict.SERVICE_STOPPED,
                    "穿戴通信未启动",
                    "穿戴通信服务当前已停止",
                    "请点击「启动穿戴通信」，并在穿戴设备上打开「腕上车控」。",
                    false,
                    "",
                    "",
                    "");
        }

        if (WearableCardModel.isConnectedLinkStatus(safeStatus, true)) {
            return new Diagnosis(
                    Verdict.CONNECTED_ACTIVE,
                    "穿戴通信已连接",
                    "",
                    "",
                    false,
                    "",
                    "",
                    "");
        }

        RuntimeSnapshot snap = snapshot == null
                ? new RuntimeSnapshot(true, true, Collections.<ObservedWearablePeer>emptyList(),
                CompanionAppSnapshot.missing(MI_HEALTH_PACKAGE, "小米运动健康"),
                CompanionAppSnapshot.missing(VIVO_HEALTH_PACKAGE, "vivo 运动健康"),
                CompanionAppSnapshot.missing(ZEPP_PACKAGE, "Zepp"),
                Collections.<String>emptyList(), false, "", "")
                : snapshot;

        // A Vela service reply / installer receipt is independent of Bluetooth peer visibility.
        if (!snap.btConnectGranted() && !effectiveMode.runsZepp()
                && (!snap.bluetoothEnabled() || !effectiveMode.runsVela())) {
            return new Diagnosis(Verdict.BLUETOOTH_PERMISSION_MISSING,
                    "缺少附近设备权限", "口袋车控尚未获得附近设备权限",
                    "在应用权限中允许连接附近设备，返回后再确认蓝牙状态。", true, "", "", "");
        }
        if (!snap.bluetoothEnabled()) {
            return new Diagnosis(
                    Verdict.BLUETOOTH_DISABLED,
                    "手机蓝牙未开启",
                    "手机系统蓝牙处于关闭状态",
                    "请先开启手机系统蓝牙，等待穿戴设备回连后再打开表端「腕上车控」。",
                    true,
                    "",
                    "",
                    "");
        }

        // AUTO can connect an Android watch directly even if Xiaomi Health is disabled.
        CompanionAppSnapshot companion = switch (effectiveMode) {
            case XIAOMI_VELA -> snap.miHealth();
            case BLUEOS -> snap.vivoHealth();
            case ZEPP_OS -> snap.zeppApp();
            case AUTO, ANDROID_WATCH -> null;
        };
        if (companion != null && companion.installed() && !companion.appEnabled()) {
            String label = companion.label();
            String title = "「" + label + "」已被停用";
            return new Diagnosis(Verdict.COMPANION_DISABLED, title, title,
                    "在应用设置中启用后，打开一次「" + label + "」并确认穿戴设备已连接。",
                    true, companion.packageName(), label, "打开「" + label + "」应用设置");
        }

        // When XiaomiLink already sees an XMS node, disambiguate auth vs missing RPK vs awaiting watch open.
        if (effectiveMode.runsVela() && nodeResult == XiaomiNodeDiscovery.Result.VISIBLE) {
            if (!authorizing && (safeStatus.contains("通信权限未授予") || safeStatus.contains("设备授权未完成")
                    || safeStatus.contains("设备授权超时"))) {
                boolean timeout = safeStatus.contains("设备授权超时");
                String title = timeout ? "设备授权超时" : "设备授权未完成";
                return new Diagnosis(timeout ? Verdict.VELA_AUTH_TIMEOUT : Verdict.VELA_AUTH_INCOMPLETE,
                        title, title, "请先打开小米运动健康，确认设备已连接，再点「授权小米设备通信」。",
                        true, "", "", "");
            }
            if (canAuthorize || authorizing || safeStatus.contains("授权")) {
                return new Diagnosis(
                        Verdict.VELA_NODE_VISIBLE_NEEDS_AUTH,
                        "等待小米运动健康通信授权",
                        "已识别到穿戴设备，等待授予设备通信权限",
                        "请点击下方「授权小米设备通信」并在弹窗中允许（若未弹窗，可前往小米运动健康「我的 → 设备授权管理」开启口袋车控授权）。",
                        false,
                        "",
                        "",
                        "");
            }
            if (safeStatus.contains("AppNotInstalled") || safeStatus.contains("SignatureVerifyFailed")
                    || safeStatus.contains("未检测到腕上车控")) {
                return new Diagnosis(
                        Verdict.VELA_NODE_VISIBLE_MISSING_OR_MISMATCHED_RPK,
                        "穿戴端未检测到配套 RPK",
                        "已连上穿戴设备，但表端未安装或签名不匹配",
                        safeStatus,
                        true,
                        "",
                        "",
                        "");
            }
            if (safeStatus.contains("等待打开腕上车控")) {
                return new Diagnosis(
                        Verdict.VELA_NODE_VISIBLE_WAITING_WATCH_OPEN,
                        "底层通道已就绪，等待打开表端",
                        "小米运动健康节点与监听均已就绪",
                        "请在手表 / 手环上点开一次「腕上车控」即可完成双向握手与车况同步。",
                        false,
                        "",
                        "",
                        "");
            }
            return new Diagnosis(Verdict.VELA_NODE_VISIBLE_CHECKING,
                    "小米运动健康已返回设备", "已发现穿戴设备，正在检查通信状态",
                    "请保持表端「腕上车控」在前台，等待授权检查和消息监听完成。",
                    false, "", "", "");
        }

        if (!effectiveMode.runsVela()) {
            if (effectiveMode == WearDeviceMode.BLUEOS) {
                CompanionAppSnapshot vivo = snap.vivoHealth();
                boolean ownVivoRom = snap.hostRomFamily() == VendorKeepAlive.RomFamily.VIVO_ORIGINOS;
                boolean vivoStopped = vivo != null && vivo.forceStopped();
                boolean vivoRestricted = !ownVivoRom && vivo != null && vivo.batteryRestricted();
                boolean hasLiveBlueOsGatt = false;
                if (snap.peers() != null) {
                    for (ObservedWearablePeer p : snap.peers()) {
                        if (p != null && p.family() == PeerFamily.BLUEOS_WATCH && p.gattConnected()) {
                            hasLiveBlueOsGatt = true;
                            break;
                        }
                    }
                }
                if (!hasLiveBlueOsGatt && (vivoRestricted || vivoStopped)) {
                    String vivoPkg = vivo.packageName();
                    String vivoLabel = (vivo.label() == null || vivo.label().trim().isEmpty())
                            ? "vivo 运动健康" : vivo.label().trim();
                    ObservedWearablePeer bluePeer = findFirstPeerAnyState(snap.peers(), PeerFamily.BLUEOS_WATCH);
                    String peerName = bluePeer != null ? bluePeer.displayName() : "蓝河手表";
                    if (ownVivoRom) {
                        String ownGuide = "① 检测到本机「" + vivoLabel + "」处于强行停止态，共享低功耗蓝牙通道已断开（gatt=false），请点下方按钮打开应用设置或启动一次「"
                                + vivoLabel + "」恢复手表连接（如需核对后台耗电，路径为系统「设置 → 电池 → 后台耗电管理 → 允许后台高耗电」，系统内置免管控无此项可跳过）；\n"
                                + "② 在手表上打开「腕上车控」（v1.1.2 及以上）并保持在前台亮屏 5~10 秒，切回口袋车控即可自动扫描握手。";
                        return new Diagnosis(
                                Verdict.BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED,
                                "蓝河手表待连接（" + vivoLabel + "已强行停止）",
                                "未检测到 " + peerName + " 车控 GATT 通道，且「" + vivoLabel + "」处于强行停止态",
                                ownGuide,
                                true,
                                vivoPkg,
                                vivoLabel,
                                "打开「" + vivoLabel + "」应用设置");
                    }
                    String stateDesc = vivoStopped ? "处于强行停止态" : "省电未设为「无限制」";
                    String guide = "① 异厂系统回收「" + vivoLabel + "」后台会断开共享低功耗蓝牙通道（gatt=false），请点下方按钮将「"
                            + vivoLabel + "」省电策略设为「无限制」（允许后台运行），并打开一次确认手表已连接；\n"
                            + "② 在手表上打开「腕上车控」（v1.1.2 及以上）并保持在前台亮屏 5~10 秒，切回口袋车控即可自动扫描握手。";
                    return new Diagnosis(
                            Verdict.BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED,
                            "蓝河手表待连接（" + vivoLabel + "后台受限）",
                            "未检测到 " + peerName + " 车控 GATT 通道，且「" + vivoLabel + "」" + stateDesc,
                            guide,
                            true,
                            vivoPkg,
                            vivoLabel,
                            vivoStopped ? "打开「" + vivoLabel + "」应用设置" : "设置「" + vivoLabel + "」省电无限制");
                }
            }
            return new Diagnosis(
                    Verdict.WAITING_NON_VELA_CHANNEL,
                    "",
                    "",
                    "",
                    false,
                    "",
                    "",
                    "");
        }

        CompanionAppSnapshot mi = snap.miHealth();
        if (mi == null || !mi.installed()) {
            if (effectiveMode == WearDeviceMode.XIAOMI_VELA) {
                return new Diagnosis(
                        Verdict.VELA_SERVICE_MISSING,
                        "未检测到小米运动健康",
                        "本机未安装支持穿戴开放能力的小米运动健康",
                        "请先安装官方「小米运动健康」并绑定手表 / 手环后再启动穿戴通信。",
                        true,
                        "",
                        "",
                        "");
            }
            return evaluateNonVelaPeerFallbackInAuto(snap);
        }

        String miPkg = mi.packageName();
        String miLabel = (mi.label() == null || mi.label().trim().isEmpty()) ? "小米运动健康" : mi.label().trim();
        boolean miRestricted = mi.batteryRestricted();
        boolean miStopped = mi.forceStopped();

        if (nodeResult != XiaomiNodeDiscovery.Result.EMPTY) {
            if (nodeResult == XiaomiNodeDiscovery.Result.NO_SERVICE) {
                if (effectiveMode == WearDeviceMode.AUTO) return evaluateNonVelaPeerFallbackInAuto(snap);
                return new Diagnosis(Verdict.VELA_SERVICE_MISSING, "未检测到小米穿戴服务",
                        "已安装小米运动健康，未找到穿戴通信服务",
                        "请检查应用是否启用，打开小米运动健康并确认已登录，再回到口袋车控。",
                        true, miPkg, miLabel, "检查小米运动健康设置");
            }
            if (nodeResult == null || nodeResult == XiaomiNodeDiscovery.Result.INACTIVE) {
                return new Diagnosis(Verdict.VELA_QUERY_PENDING, "", "", "", false, "", "", "");
            }
            String problem = switch (nodeResult) {
                case BIND_TIMEOUT -> "小米穿戴服务绑定超时，尚未查询设备";
                case QUERY_TIMEOUT -> "小米穿戴服务已绑定，设备查询超时";
                case QUERY_FAILED -> "小米穿戴设备查询失败";
                case INVALID_REPLY -> "小米运动健康返回的设备列表无效";
                default -> "";
            };
            if (!problem.isEmpty()) {
                return new Diagnosis(Verdict.VELA_QUERY_FAILED, problem, problem,
                        "请打开小米运动健康，确认手表能完成同步，再回到口袋车控重试。若仍失败，请提交手机诊断。",
                        true, miPkg, miLabel, "检查小米运动健康设置");
            }
            String pending = nodeResult == XiaomiNodeDiscovery.Result.WAITING_BIND
                    ? "正在连接小米运动健康服务" : "正在查询小米穿戴设备";
            return new Diagnosis(Verdict.VELA_QUERY_PENDING, pending, pending, "", false, "", "", "");
        }

        ObservedWearablePeer connectedSppV1 = findFirstPeer(snap.peers(), PeerFamily.VELA_SPP_V1, true);
        ObservedWearablePeer disconnectedSppV1 = findFirstPeer(snap.peers(), PeerFamily.VELA_SPP_V1, false);
        ObservedWearablePeer connectedVelaV2 = findFirstPeer(snap.peers(), PeerFamily.VELA_V2, true);
        ObservedWearablePeer disconnectedVelaV2 = findFirstPeer(snap.peers(), PeerFamily.VELA_V2, false);

        // 1. SPP V1 identifies the installer family. Neither the install receipt nor
        // Android's Bluetooth state proves a particular app currently owns the channel.
        boolean pendingSppV1 = snap.hasPendingVelaInstall()
                && classifyPeerFamily(snap.pendingVelaDeviceLabel(), 0, 0) == PeerFamily.VELA_SPP_V1;
        if (connectedSppV1 != null || (connectedVelaV2 == null && (disconnectedSppV1 != null || pendingSppV1))) {
            String observed;
            if (connectedSppV1 != null) observed = "系统蓝牙已连接 " + connectedSppV1.displayName();
            else if (disconnectedSppV1 != null) observed = "已配对 " + disconnectedSppV1.displayName() + "，暂未确认蓝牙连接";
            else observed = "已有穿戴安装回执，尚未收到应用握手";
            String toolsNote = formatCompetingToolsClause(snap.competingVelaTools(), true);
            StringBuilder guide = new StringBuilder("① 退出正在使用的").append(toolsNote)
                    .append("，打开「").append(miLabel).append("」并手动同步一次。")
                    .append("\n② 在表端打开「腕上车控」，手机切回口袋车控，保持亮屏 30 秒。")
                    .append("\n③ 若仍为空，请提交手机诊断，并注明穿戴固件版本和刚才是否同步成功。");
            if (miStopped) {
                guide.append("\n检测到「").append(miLabel).append("」已停止，请先手动打开。");
            } else if (miRestricted) {
                guide.append("\n若仅切到后台后断开，请检查「").append(miLabel).append("」的后台运行设置。");
            }
            return new Diagnosis(
                    Verdict.VELA_XMS_EMPTY_SPP_V1,
                    "小米运动健康返回空设备列表",
                    observed + "，但「" + miLabel + "」返回的设备列表为空",
                    guide.toString(),
                    true,
                    miPkg,
                    miLabel,
                    "检查「" + miLabel + "」应用设置");
        }

        // 2. Vela V2 devices (Band 9-11 / REDMI Watch 5-6 / Watch S3-S5) connected at OS Bluetooth layer while XMS returns []
        if (connectedVelaV2 != null) {
            String peerName = connectedVelaV2.displayName();
            String toolsNote = formatCompetingToolsClause(snap.competingVelaTools(), snap.hasPendingVelaInstall());
            if (snap.hasPendingVelaInstall()) {
                StringBuilder guide = new StringBuilder();
                guide.append("① 刚通过安装助手刷入 v").append(snap.pendingVelaVersion())
                        .append("（刷入重配对后「").append(miLabel).append("」内部跨应用节点需重新挂载）：请先划掉后台").append(toolsNote).append("；");
                if (miRestricted || miStopped) {
                    guide.append("\n② 检测到「").append(miLabel).append("」省电受限，请点下方按钮将其省电策略设为「无限制」；\n③ ");
                } else {
                    guide.append("\n② ");
                }
                guide.append("强行停止并重新打开一次「").append(miLabel)
                        .append("」（或点击设备重连），确认显示已连接后再在穿戴设备打开「腕上车控」。");
                return new Diagnosis(
                        Verdict.VELA_XMS_EMPTY_POST_INSTALL_RECONNECT,
                        "小米运动健康暂未返回设备（刷入后待重挂通道）",
                        "系统蓝牙已连上 " + peerName + "，刷入重配对后需刷新「" + miLabel + "」会话",
                        guide.toString(),
                        true,
                        miPkg,
                        miLabel,
                        (miRestricted || miStopped)
                                ? "设置「" + miLabel + "」省电无限制 / 强行停止重连"
                                : "打开「" + miLabel + "」应用设置（强行停止重连）");
            }
            if (miRestricted || miStopped) {
                return new Diagnosis(
                        Verdict.VELA_XMS_EMPTY_MI_HEALTH_RESTRICTED_OR_STOPPED,
                        "小米运动健康暂未返回设备（运动健康后台受限）",
                        "系统蓝牙已连上 " + peerName + "，但「" + miLabel + "」"
                                + (miStopped ? "处于强行停止态" : "后台省电受限"),
                        "「" + miLabel + "」未设为省电「无限制」时，切到后台后跨进程接口易返回无连接设备。请点下方按钮将其省电设为「无限制」（允许后台运行与附近设备权限），划掉"
                                + toolsNote + "后重新打开「" + miLabel + "」同步一次即可。",
                        true,
                        miPkg,
                        miLabel,
                        "设置「" + miLabel + "」省电无限制");
            }
            return new Diagnosis(
                    Verdict.VELA_XMS_EMPTY_CHANNEL_OCCUPIED_OR_AUTH,
                    "小米运动健康暂未返回设备（" + peerName + " 通道占连或未就绪）",
                    "系统蓝牙已连上 " + peerName + "，但「" + miLabel + "」返回空设备列表",
                    "请确认：① 已从最近任务彻底关闭" + toolsNote
                            + "；② 手表未停留在「连接新手机」页面；③ 在系统设置强行停止并重开一次「" + miLabel
                            + "」，待连接同步后打开表端「腕上车控」并核对「我的 → 设备授权管理」。",
                    true,
                    miPkg,
                    miLabel,
                    "打开「" + miLabel + "」应用设置（强行停止重连）");
        }

        // 3. Supported Vela wearable is paired in OS Bluetooth, but neither ACL nor GATT is connected
        ObservedWearablePeer disconnectedVela = disconnectedVelaV2;
        if (disconnectedVela != null) {
            String peerName = disconnectedVela.displayName();
            String prefix = snap.hasPendingVelaInstall()
                    ? "安装助手刷入重配对后设备尚未回连："
                    : "";
            String restrictTail = (miRestricted || miStopped)
                    ? "同时建议将「" + miLabel + "」省电策略设为「无限制」，避免切后台断连。"
                    : "";
            return new Diagnosis(
                    Verdict.VELA_XMS_EMPTY_BT_DISCONNECTED,
                    "小米运动健康暂未返回设备（" + peerName + " 蓝牙未连接）",
                    "系统蓝牙显示已配对的 " + peerName + " 当前未连接",
                    prefix + "请先划掉后台安装助手或表盘工具，打开「" + miLabel
                            + "」点击设备完成回连（确认穿戴端未停留在「连接新手机」界面，必要时开关一次手机蓝牙）。"
                            + restrictTail,
                    true,
                    (miRestricted || miStopped) ? miPkg : "",
                    (miRestricted || miStopped) ? miLabel : "",
                    (miRestricted || miStopped) ? "设置「" + miLabel + "」省电无限制" : "");
        }

        // 4. Platform / ecosystem mismatch & official XMS node exclusion checks
        ObservedWearablePeer unsupportedRw4 = findFirstPeerAnyState(snap.peers(), PeerFamily.UNSUPPORTED_REDMI_WATCH_4);
        boolean pendingUnsupportedRw4 = isUnsupportedRedmiWatch4(snap.pendingVelaDeviceLabel());
        if (unsupportedRw4 != null || pendingUnsupportedRw4) {
            String peerName = unsupportedRw4 != null
                    ? unsupportedRw4.displayName()
                    : snap.pendingVelaDeviceLabel().trim();
            return new Diagnosis(
                    Verdict.DEVICE_UNSUPPORTED_REDMI_WATCH_4,
                    "机型暂不支持跨端通信（" + peerName + "）",
                    "检测到 " + peerName + "：官方「" + miLabel + "」未向该机型开放第三方应用通信节点",
                    "虽然 " + peerName + " 可通过蓝牙 SPP V1 刷入快应用包，但小米官方「" + miLabel
                            + "」未向 Redmi Watch 4 开放 XMS 第三方跨端通信节点（始终返回空设备列表），无法与手机端建立车控同步；"
                            + "REDMI 手表需 REDMI Watch 5 / 6 及以上型号（手环支持小米手环 8 Pro–11 全系，圆表支持小米 Watch S3–S5）。"
                            + "你仍可关闭「穿戴设备」开关，直接在手机端独立使用多车原生座舱、下拉快捷磁贴、语音与蓝牙钥匙。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer xiaomiAndroidWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.XIAOMI_ANDROID_WATCH);
        if (xiaomiAndroidWatch != null) {
            String peerName = xiaomiAndroidWatch.displayName();
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_XIAOMI_ANDROID_WATCH,
                    "检测到 " + peerName + "（需切至安卓手表蓝牙直连）",
                    "已配对的 " + peerName + " 属于安卓全智能表，不走小米快应用通道",
                    "虽然该表在「" + miLabel + "」绑定，但属于 Wear OS / 安卓全智能表，快应用接口不会返回该设备。请在下方「穿戴设备类型」切换为「安卓手表（蓝牙直连）」，并用安装助手通过无线调试安装手表端 APK。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer unsupportedXiaomi = findFirstPeerAnyState(snap.peers(), PeerFamily.UNSUPPORTED_XIAOMI_RTOS);
        if (unsupportedXiaomi != null) {
            String peerName = unsupportedXiaomi.displayName();
            return new Diagnosis(
                    Verdict.DEVICE_UNSUPPORTED_XIAOMI_RTOS,
                    "已配对机型不支持第三方快应用（" + peerName + "）",
                    "检测到 " + peerName + " 为封闭轻智能固件，不支持第三方跨端通信",
                    "该机型不含开放的 Vela 第三方快应用通信引擎，因此即使在「" + miLabel
                            + "」显示已连接，官方服务也不会向第三方应用返回该设备（你仍可在手机端独立使用多车座舱、快捷磁贴、语音与无感钥匙）。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer blueOsWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.BLUEOS_WATCH);
        if (blueOsWatch != null) {
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_BLUEOS_WATCH,
                    "检测到蓝河手表 " + blueOsWatch.displayName() + "（请切换穿戴类型）",
                    "系统蓝牙已配对 " + blueOsWatch.displayName() + "（vivo / iQOO 蓝河系统）",
                    "该手表不走小米运动健康通道，请在「穿戴设备类型」切换为「蓝河手表（vivo / iQOO）」并绑定该手表。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer zeppWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.ZEPP_WATCH);
        if (zeppWatch != null) {
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_ZEPP_WATCH,
                    "检测到华米手表 " + zeppWatch.displayName() + "（请切换穿戴类型）",
                    "系统蓝牙已配对 " + zeppWatch.displayName() + "（华米 Zepp OS）",
                    "该手表不走小米运动健康通道，请在「穿戴设备类型」切换为「华米手表（Amazfit / Zepp）」配合 Zepp App 配对连接。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer otherAndroidWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.OTHER_ANDROID_WATCH);
        if (otherAndroidWatch != null && effectiveMode == WearDeviceMode.XIAOMI_VELA) {
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_OTHER_ANDROID_WATCH,
                    "检测到安卓手表 " + otherAndroidWatch.displayName() + "（请切换穿戴类型）",
                    "系统蓝牙已配对 " + otherAndroidWatch.displayName() + "（安卓 / Wear OS 手表）",
                    "当前误选了「小米手环 / 小米·REDMI 手表」模式，请切换为「安卓手表（蓝牙直连）」并安装手表端 APK。",
                    true,
                    "",
                    "",
                    "");
        }

        ObservedWearablePeer unsupportedOther = findFirstPeerAnyState(snap.peers(), PeerFamily.UNSUPPORTED_OTHER_RTOS);
        if (unsupportedOther != null && effectiveMode == WearDeviceMode.XIAOMI_VELA) {
            return new Diagnosis(
                    Verdict.DEVICE_UNSUPPORTED_OTHER_RTOS,
                    "检测到非小米 Vela 穿戴（" + unsupportedOther.displayName() + "）",
                    "已配对的 " + unsupportedOther.displayName() + " 不属于小米 Vela 快应用设备",
                    "该设备采用轻鸿蒙 / 封闭 RTOS 系统，不支持通过小米运动健康连接腕上车控（可在手机端独立使用座舱、磁贴与无感钥匙）。",
                    true,
                    "",
                    "",
                    "");
        }

        // 5. No paired wearable visible in OS Bluetooth (e.g., pure BLE band inside Mi Fitness, or BLUETOOTH_CONNECT denied)
        String toolsNote = formatCompetingToolsClause(snap.competingVelaTools(), snap.hasPendingVelaInstall());
        if (snap.hasPendingVelaInstall()) {
            String dev = (snap.pendingVelaDeviceLabel() == null || snap.pendingVelaDeviceLabel().trim().isEmpty())
                    ? "穿戴设备" : snap.pendingVelaDeviceLabel().trim();
            return new Diagnosis(
                    Verdict.VELA_XMS_EMPTY_POST_INSTALL_RECONNECT,
                    "小米运动健康暂未返回设备（刚刷入待回连）",
                    "刚为 " + dev + " 刷入 v" + snap.pendingVelaVersion() + "，「" + miLabel + "」尚未挂载快应用通道",
                    "请先划掉后台" + toolsNote + "，打开「" + miLabel + "」确认设备已回连（若仍无反应请强行停止并重开一次「"
                            + miLabel + "」），再在表端打开「腕上车控」。"
                            + ((miRestricted || miStopped) ? "同时请点下方按钮将「" + miLabel + "」省电设为「无限制」。" : ""),
                    true,
                    miPkg,
                    miLabel,
                    (miRestricted || miStopped)
                            ? "设置「" + miLabel + "」省电无限制 / 强行停止重连"
                            : "打开「" + miLabel + "」应用设置（强行停止重连）");
        }

        if (miRestricted || miStopped) {
            String permPrefix = !snap.btConnectGranted()
                    ? "授予口袋车控「附近设备」权限可进一步识别蓝牙配对型号；" : "";
            return new Diagnosis(
                    Verdict.VELA_XMS_EMPTY_MI_HEALTH_RESTRICTED_OR_STOPPED,
                    "小米运动健康暂未返回已连接设备（运动健康省电受限）",
                    "「" + miLabel + "」当前" + (miStopped ? "处于强行停止态" : "省电未设为「无限制」"),
                    permPrefix + "「" + miLabel + "」后台受限时，切出界面后跨进程接口易返回无连接设备。请点下方按钮将其省电设为「无限制」并允许后台运行，关闭"
                            + toolsNote + "后在「" + miLabel + "」确认设备已连接。",
                    effectiveMode == WearDeviceMode.XIAOMI_VELA,
                    miPkg,
                    miLabel,
                    "设置「" + miLabel + "」省电无限制");
        }

        String permNote = !snap.btConnectGranted()
                ? "（未授予口袋车控「附近设备」蓝牙权限，暂无法比对系统配对型号）" : "";
        return new Diagnosis(
                Verdict.VELA_XMS_EMPTY_NO_PEER_VISIBLE,
                "小米运动健康暂未返回已连接设备",
                "「" + miLabel + "」当前返回已连接支持设备数为 0" + permNote,
                "请确认：① 穿戴设备为支持快应用跨端通信的型号（手环 8 Pro–11、REDMI Watch 5–6、Watch S3–S5）且在「"
                        + miLabel + "」内显示已连接；② 已关闭" + toolsNote
                        + "；③ 若在「" + miLabel + "」显示已连接仍读取不到，请强行停止并重开一次「" + miLabel + "」。",
                false,
                effectiveMode == WearDeviceMode.XIAOMI_VELA ? miPkg : "",
                effectiveMode == WearDeviceMode.XIAOMI_VELA ? miLabel : "",
                effectiveMode == WearDeviceMode.XIAOMI_VELA ? "打开「" + miLabel + "」应用设置" : "");
    }

    private static Diagnosis evaluateNonVelaPeerFallbackInAuto(RuntimeSnapshot snap) {
        ObservedWearablePeer unsupportedRw4 = findFirstPeerAnyState(snap.peers(), PeerFamily.UNSUPPORTED_REDMI_WATCH_4);
        if (unsupportedRw4 != null) {
            String peerName = unsupportedRw4.displayName();
            return new Diagnosis(
                    Verdict.DEVICE_UNSUPPORTED_REDMI_WATCH_4,
                    "机型暂不支持跨端通信（" + peerName + "）",
                    "检测到 " + peerName + "：官方小米运动健康未向该机型开放第三方应用通信节点",
                    "虽然该表支持蓝牙刷入快应用包，但小米官方运动健康未向 Redmi Watch 4 开放 XMS 第三方跨端通信节点（REDMI 手表需 Watch 5 / 6 及以上）。你仍可直接在手机端独立使用多车座舱、快捷磁贴、语音与蓝牙钥匙。",
                    true,
                    "",
                    "",
                    "");
        }
        ObservedWearablePeer blueOsWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.BLUEOS_WATCH);
        if (blueOsWatch != null) {
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_BLUEOS_WATCH,
                    "检测到蓝河手表 " + blueOsWatch.displayName(),
                    "系统蓝牙已配对 " + blueOsWatch.displayName() + "（vivo / iQOO 蓝河系统）",
                    "请在「穿戴设备类型」切换为「蓝河手表（vivo / iQOO）」并完成绑定。",
                    false,
                    "",
                    "",
                    "");
        }
        ObservedWearablePeer zeppWatch = findFirstPeerAnyState(snap.peers(), PeerFamily.ZEPP_WATCH);
        if (zeppWatch != null) {
            return new Diagnosis(
                    Verdict.CHANNEL_MISMATCH_ZEPP_WATCH,
                    "检测到华米手表 " + zeppWatch.displayName(),
                    "系统蓝牙已配对 " + zeppWatch.displayName() + "（华米 Zepp OS）",
                    "请在「穿戴设备类型」切换为「华米手表（Amazfit / Zepp）」配合 Zepp App 配对连接。",
                    false,
                    "",
                    "",
                    "");
        }
        return new Diagnosis(
                Verdict.WAITING_NON_VELA_CHANNEL,
                "",
                "",
                "",
                false,
                "",
                "",
                "");
    }

    private static ObservedWearablePeer findFirstPeer(List<ObservedWearablePeer> peers,
                                                      PeerFamily targetFamily,
                                                      boolean wantConnected) {
        if (peers == null) return null;
        for (ObservedWearablePeer peer : peers) {
            if (peer != null && peer.family() == targetFamily && peer.anyConnected() == wantConnected) {
                return peer;
            }
        }
        return null;
    }

    private static ObservedWearablePeer findFirstPeerAnyState(List<ObservedWearablePeer> peers,
                                                              PeerFamily targetFamily) {
        ObservedWearablePeer connected = findFirstPeer(peers, targetFamily, true);
        return connected != null ? connected : findFirstPeer(peers, targetFamily, false);
    }

    private static String formatCompetingToolsClause(List<String> tools, boolean includeInstaller) {
        List<String> names = new ArrayList<>();
        if (includeInstaller) {
            names.add("车控安装助手");
        }
        if (tools != null) {
            for (String t : tools) {
                if (t != null && !t.trim().isEmpty() && !names.contains(t.trim())) {
                    names.add(t.trim());
                }
            }
        }
        if (names.isEmpty()) {
            return "表盘自定义工具 / AstroBox 等占连应用";
        }
        return "「" + String.join(" / ", names) + "」";
    }

    static String formatDiagnosticSection(RuntimeSnapshot snap, Diagnosis diagnosis) {
        if (snap == null) return "";
        StringBuilder out = new StringBuilder();
        out.append("系统蓝牙穿戴雷达: 蓝牙开启=").append(snap.bluetoothEnabled())
                .append(" | 蓝牙连接权限=").append(snap.btConnectGranted())
                .append(" | 识别穿戴设备=");
        if (!snap.bluetoothEnabled()) {
            out.append("蓝牙已关闭\n");
        } else if (!snap.btConnectGranted()) {
            out.append("无BLUETOOTH_CONNECT权限\n");
        } else if (snap.peers() == null || snap.peers().isEmpty()) {
            out.append("0台(无已配对或GATT在线穿戴)\n");
        } else {
            List<String> items = new ArrayList<>(snap.peers().size());
            for (ObservedWearablePeer p : snap.peers()) {
                if (p == null) continue;
                String suffix = (p.maskedSuffix() == null || p.maskedSuffix().isEmpty())
                        ? "-" : "**:**:**:**:" + p.maskedSuffix();
                items.add(FeedbackDiagnosticProbes.sanitizeDiagnosticText(p.displayName())
                        + "(" + suffix
                        + ", " + p.family().name()
                        + ", " + p.transportType()
                        + ", bonded=" + p.bonded()
                        + ", acl=" + p.aclConnected()
                        + ", gatt=" + p.gattConnected() + ")");
            }
            out.append(String.join("; ", items)).append('\n');
        }

        List<String> apps = new ArrayList<>(3);
        appendCompanionSummary(apps, snap.miHealth(), true);
        appendCompanionSummary(apps, snap.vivoHealth(), false);
        appendCompanionSummary(apps, snap.zeppApp(), false);
        out.append("穿戴伴生与占连环境: ").append(apps.isEmpty() ? "未安装" : String.join(" | ", apps));
        if (snap.competingVelaTools() != null && !snap.competingVelaTools().isEmpty()) {
            out.append(" | 同机第三方工具=").append(
                    FeedbackDiagnosticProbes.sanitizeDiagnosticText(String.join(",", snap.competingVelaTools())));
        }
        if (snap.hasPendingVelaInstall()) {
            out.append(" | 待首握刷入=v").append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(snap.pendingVelaVersion()));
            if (snap.pendingVelaDeviceLabel() != null && !snap.pendingVelaDeviceLabel().trim().isEmpty()) {
                out.append('(').append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(snap.pendingVelaDeviceLabel())).append(')');
            }
        }
        out.append('\n');

        if (diagnosis != null && diagnosis.verdict() != null) {
            out.append("穿戴连接自检结论: [").append(diagnosis.verdict().name()).append(']');
            if (diagnosis.headline() != null && !diagnosis.headline().trim().isEmpty()) {
                out.append(' ').append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(diagnosis.headline().trim()));
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static void appendCompanionSummary(List<String> out, CompanionAppSnapshot app, boolean includeWhenMissing) {
        if (app == null) return;
        if (!app.installed()) {
            if (includeWhenMissing) {
                out.add(app.label() + "=未安装");
            }
            return;
        }
        out.add(app.label() + "(" + app.packageName() + " v"
                + (app.versionName().isEmpty() ? app.versionCode() : app.versionName())
                + ", 无限制=" + app.batteryUnrestricted()
                + ", 启用=" + app.appEnabled()
                + ", 强停=" + app.forceStopped() + ")");
    }

    // ---- Android Runtime Collectors (defensive against OEM SecurityException / binder errors) ----

    static RuntimeSnapshot collectRuntimeSnapshot(Context context, WearVersionTracker.Snapshot wearSnap) {
        boolean btEnabled = false;
        boolean btConnect = Build.VERSION.SDK_INT < 31 || hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT);
        List<ObservedWearablePeer> peers = Collections.emptyList();
        if (context != null) {
            try {
                BluetoothManager manager = context.getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                btEnabled = adapter != null && adapter.isEnabled();
                if (btEnabled && btConnect && adapter != null) {
                    peers = collectObservedWearablePeers(manager, adapter);
                }
            } catch (RuntimeException ignored) {
            }
        }

        PackageManager pm = context == null ? null : context.getPackageManager();
        PowerManager power = context == null ? null : context.getSystemService(PowerManager.class);
        String resolvedMiPkg = XiaomiLink.resolveWearableServicePackage(pm);
        CompanionAppSnapshot miHealth;
        if (!resolvedMiPkg.isEmpty()) {
            String defaultLabel = LEGACY_MI_WEAR_PACKAGE.equals(resolvedMiPkg) ? "Xiaomi Wear" : "小米运动健康";
            miHealth = inspectPackage(pm, power, resolvedMiPkg, defaultLabel);
        } else {
            CompanionAppSnapshot primary = inspectPackage(pm, power, MI_HEALTH_PACKAGE, "小米运动健康");
            miHealth = primary.installed()
                    ? primary : inspectPackage(pm, power, LEGACY_MI_WEAR_PACKAGE, "Xiaomi Wear");
        }
        CompanionAppSnapshot vivoHealth = inspectPackage(pm, power, VIVO_HEALTH_PACKAGE, "vivo 运动健康");
        CompanionAppSnapshot zeppApp = inspectPackage(pm, power, ZEPP_PACKAGE, "Zepp");
        List<String> competingTools = detectCompetingVelaTools(pm);

        boolean velaChannel = wearSnap != null && WearVersionTracker.LABEL_VELA.equals(wearSnap.channelLabel());
        boolean pendingVela = velaChannel && wearSnap.hasPendingInstall();
        String pendingVer = pendingVela ? wearSnap.pendingInstalledVersion() : "";
        String pendingDev = velaChannel && wearSnap.pendingDeviceLabel() != null
                ? wearSnap.pendingDeviceLabel() : "";

        return new RuntimeSnapshot(
                btEnabled,
                btConnect,
                peers,
                miHealth,
                vivoHealth,
                zeppApp,
                competingTools,
                pendingVela,
                pendingVer,
                pendingDev,
                VendorKeepAlive.currentRomFamily());
    }

    static Diagnosis collectAndEvaluate(Context context,
                                        WearDeviceMode mode,
                                        boolean serviceRunning,
                                        XiaomiNodeDiscovery.Result nodeResult,
                                        String linkStatus,
                                        boolean canAuthorize,
                                        boolean authorizing,
                                        WearVersionTracker.Snapshot wearSnap) {
        RuntimeSnapshot snap = collectRuntimeSnapshot(context, wearSnap);
        return evaluate(mode, serviceRunning, nodeResult, linkStatus, canAuthorize, authorizing, snap);
    }

    @SuppressLint("MissingPermission")
    private static List<ObservedWearablePeer> collectObservedWearablePeers(BluetoothManager manager,
                                                                           BluetoothAdapter adapter) {
        Map<String, BluetoothDevice> gattConnectedByAddr = new LinkedHashMap<>();
        if (manager != null) {
            collectProfileConnected(manager, BluetoothProfile.GATT, gattConnectedByAddr);
            collectProfileConnected(manager, BluetoothProfile.GATT_SERVER, gattConnectedByAddr);
        }

        Map<String, ObservedWearablePeer> byAddr = new LinkedHashMap<>();
        Set<BluetoothDevice> bonded = null;
        try {
            bonded = adapter.getBondedDevices();
        } catch (RuntimeException ignored) {
        }
        if (bonded != null) {
            for (BluetoothDevice device : bonded) {
                if (device == null) continue;
                String addr = safeUpperAddress(device);
                if (addr.isEmpty()) continue;
                boolean gattConn = gattConnectedByAddr.containsKey(addr) || isGattConnected(manager, device);
                ObservedWearablePeer peer = toObservedPeer(device, addr, true, gattConn);
                if (peer != null) {
                    byAddr.put(addr, peer);
                }
            }
        }

        for (Map.Entry<String, BluetoothDevice> entry : gattConnectedByAddr.entrySet()) {
            if (byAddr.containsKey(entry.getKey())) continue;
            ObservedWearablePeer peer = toObservedPeer(entry.getValue(), entry.getKey(), false, true);
            if (peer != null) {
                byAddr.put(entry.getKey(), peer);
            }
        }

        if (byAddr.isEmpty()) return Collections.emptyList();
        List<ObservedWearablePeer> sorted = new ArrayList<>(byAddr.values());
        Collections.sort(sorted, new Comparator<ObservedWearablePeer>() {
            @Override
            public int compare(ObservedWearablePeer a, ObservedWearablePeer b) {
                if (a.anyConnected() != b.anyConnected()) {
                    return a.anyConnected() ? -1 : 1;
                }
                return a.displayName().compareToIgnoreCase(b.displayName());
            }
        });
        return Collections.unmodifiableList(sorted);
    }

    @SuppressLint("MissingPermission")
    private static void collectProfileConnected(BluetoothManager manager,
                                                int profile,
                                                Map<String, BluetoothDevice> out) {
        try {
            List<BluetoothDevice> list = manager.getConnectedDevices(profile);
            if (list == null) return;
            for (BluetoothDevice dev : list) {
                String addr = safeUpperAddress(dev);
                if (!addr.isEmpty() && !out.containsKey(addr)) {
                    out.put(addr, dev);
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private static boolean isGattConnected(BluetoothManager manager, BluetoothDevice device) {
        if (manager == null || device == null) return false;
        try {
            return manager.getConnectionState(device, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED
                    || manager.getConnectionState(device, BluetoothProfile.GATT_SERVER) == BluetoothProfile.STATE_CONNECTED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private static ObservedWearablePeer toObservedPeer(BluetoothDevice device,
                                                       String upperAddress,
                                                       boolean bonded,
                                                       boolean gattConnected) {
        if (device == null) return null;
        String rawName = "";
        int majorClass = 0;
        int fullClass = 0;
        int type = BluetoothDevice.DEVICE_TYPE_UNKNOWN;
        try {
            if (device.getName() != null) rawName = device.getName().trim();
        } catch (RuntimeException ignored) {
        }
        try {
            BluetoothClass btClass = device.getBluetoothClass();
            if (btClass != null) {
                majorClass = btClass.getMajorDeviceClass();
                fullClass = btClass.getDeviceClass();
            }
        } catch (RuntimeException ignored) {
        }
        try {
            type = device.getType();
        } catch (RuntimeException ignored) {
        }
        PeerFamily family = classifyPeerFamily(rawName, majorClass, fullClass);
        if (family == null) return null;

        boolean aclConnected = isReflectiveAclConnected(device);
        String cleanName = rawName.isEmpty()
                ? family.label
                : FeedbackDiagnosticProbes.sanitizeDiagnosticText(rawName);
        String suffix = maskAddressSuffix(upperAddress);
        return new ObservedWearablePeer(
                cleanName,
                suffix,
                bonded,
                aclConnected,
                gattConnected,
                deviceTypeLabel(type),
                family);
    }

    private static boolean isReflectiveAclConnected(BluetoothDevice device) {
        if (device == null) return false;
        try {
            Method method = BluetoothDevice.class.getMethod("isConnected");
            Object result = method.invoke(device);
            return result instanceof Boolean && (Boolean) result;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    private static String safeUpperAddress(BluetoothDevice device) {
        if (device == null) return "";
        try {
            String addr = device.getAddress();
            return addr == null ? "" : addr.trim().toUpperCase(Locale.ROOT);
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    static String maskAddressSuffix(String address) {
        if (address == null) return "";
        String trimmed = address.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() >= 5 && trimmed.charAt(trimmed.length() - 3) == ':') {
            return trimmed.substring(trimmed.length() - 5);
        }
        return "";
    }

    private static String deviceTypeLabel(int type) {
        return switch (type) {
            case BluetoothDevice.DEVICE_TYPE_CLASSIC -> "CLASSIC";
            case BluetoothDevice.DEVICE_TYPE_LE -> "LE";
            case BluetoothDevice.DEVICE_TYPE_DUAL -> "DUAL";
            default -> "UNKNOWN";
        };
    }

    private static CompanionAppSnapshot inspectPackage(PackageManager pm,
                                                       PowerManager power,
                                                       String packageName,
                                                       String defaultLabel) {
        if (pm == null || packageName == null || packageName.trim().isEmpty()) {
            return CompanionAppSnapshot.missing(packageName == null ? "" : packageName, defaultLabel);
        }
        String pkg = packageName.trim();
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            if (pi == null) return CompanionAppSnapshot.missing(pkg, defaultLabel);
            String verName = pi.versionName == null ? "" : pi.versionName.trim();
            long verCode = pi.getLongVersionCode();
            boolean enabled = true;
            boolean stopped = false;
            if (pi.applicationInfo != null) {
                enabled = pi.applicationInfo.enabled;
                stopped = (pi.applicationInfo.flags & ApplicationInfo.FLAG_STOPPED) != 0;
            }
            boolean unrestricted = power != null && power.isIgnoringBatteryOptimizations(pkg);
            return new CompanionAppSnapshot(pkg, defaultLabel, true, verName, verCode, unrestricted, enabled, stopped);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return CompanionAppSnapshot.missing(pkg, defaultLabel);
        }
    }

    private static List<String> detectCompetingVelaTools(PackageManager pm) {
        if (pm == null) return Collections.emptyList();
        Set<String> found = new LinkedHashSet<>();
        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            if (apps != null) {
                for (ResolveInfo ri : apps) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName == null
                            ? "" : ri.activityInfo.packageName.toLowerCase(Locale.ROOT);
                    String label = "";
                    try {
                        CharSequence loaded = ri.loadLabel(pm);
                        if (loaded != null) label = loaded.toString().trim();
                    } catch (RuntimeException ignored) {
                    }
                    String matched = matchCompetingVelaToolName(pkg, label);
                    if (!matched.isEmpty()) {
                        found.add(matched);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        if (found.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(found));
    }

    static String matchCompetingVelaToolName(String lowerPackageName, String appLabel) {
        String pkg = lowerPackageName == null ? "" : lowerPackageName.trim().toLowerCase(Locale.ROOT);
        String label = appLabel == null ? "" : appLabel.trim();
        String lowerLabel = label.toLowerCase(Locale.ROOT);
        if (pkg.equals(AppUpdater.INSTALLER_PACKAGE) || pkg.equals("com.otrong.carcontrol.phone")) {
            return "";
        }
        if (label.contains("表盘自定义工具") || pkg.contains("watchfacecustom") || pkg.contains("bandbbs.watchface")) {
            return "表盘自定义工具";
        }
        if (lowerLabel.equals("astrobox") || pkg.contains("astrobox")) {
            return "AstroBox";
        }
        if (lowerLabel.equals("oronbox") || pkg.contains("oronbox")) {
            return "OronBox";
        }
        if (lowerLabel.equals("bandburg") || pkg.contains("bandburg")) {
            return "BandBurg";
        }
        return "";
    }

    private static boolean hasPermission(Context context, String perm) {
        if (context == null) return false;
        try {
            return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static String normalizeWithoutHexSuffix(String text) {
        String stripped = TRAILING_BT_HEX_SUFFIX.matcher(text.trim()).replaceFirst("");
        return normalizeRaw(stripped);
    }

    private static String normalizeRaw(String text) {
        String lower = text.toLowerCase(Locale.ROOT).trim();
        // Preserve a boundary space between two distinct numbers (e.g. "S4 41mm" -> "s4 41mm")
        // so model generation digits never fuse with case-size digits ("s441mm").
        String separatedDigits = lower.replaceAll("(?<=\\d)[\\s\\p{Zs}_-]+(?=\\d)", "\u001f");
        return separatedDigits.replaceAll("[\\s\\p{Zs}_-]+", "").replace('\u001f', ' ');
    }
}
