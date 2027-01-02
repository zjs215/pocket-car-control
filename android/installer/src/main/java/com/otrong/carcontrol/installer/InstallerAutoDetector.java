package com.otrong.carcontrol.installer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java-8-testable Bluetooth wearable auto-detection, multi-device ranking, and wrong-door
 * ecosystem triage engine for {@code 车控安装助手}.
 *
 * <p>Shares {@link WearDeviceClassifier} byte-for-byte with {@code 口袋车控} so phone-side mode
 * selection and installer-side profile landing recognize identical hardware fingerprints.
 */
final class InstallerAutoDetector {

    enum PermissionState {
        GRANTED,
        NEEDS_BLUETOOTH_CONNECT,
        BLUETOOTH_UNAVAILABLE,
        BLUETOOTH_DISABLED
    }

    enum ResolutionKind {
        NONE,
        NEEDS_PERMISSION,
        SINGLE_MATCH,
        MULTIPLE_MATCHES,
        TRIAGE_ONLY
    }

    enum TriageKind {
        BLUEOS_NO_INSTALLER_NEEDED,
        ZEPP_USE_ZEPP_APP,
        HUAWEI_LITE_USE_HEALTH_HAP,
        HUAWEI_STAGE_USE_HDC_HAP,
        UNSUPPORTED_CLOSED_RTOS
    }

    static final class RawBondedPeer {
        private final String address;
        private final String name;
        private final boolean connected;
        private final int majorDeviceClass;
        private final int fullDeviceClass;
        private final WearableProfile rememberedProfile;

        RawBondedPeer(String address,
                      String name,
                      boolean connected,
                      int majorDeviceClass,
                      int fullDeviceClass,
                      WearableProfile rememberedProfile) {
            this.address = WearableLog.address(address);
            this.name = name == null ? "" : name.trim();
            this.connected = connected;
            this.majorDeviceClass = majorDeviceClass;
            this.fullDeviceClass = fullDeviceClass;
            this.rememberedProfile = rememberedProfile;
        }

        String address() {
            return address;
        }

        String name() {
            return name;
        }

        boolean connected() {
            return connected;
        }

        int majorDeviceClass() {
            return majorDeviceClass;
        }

        int fullDeviceClass() {
            return fullDeviceClass;
        }

        WearableProfile rememberedProfile() {
            return rememberedProfile;
        }
    }

    static final class MatchedCandidate {
        private final WearableProfile profile;
        private final String address;
        private final String rawName;
        private final String canonicalLabel;
        private final boolean connected;

        MatchedCandidate(WearableProfile profile,
                         String address,
                         String rawName,
                         String canonicalLabel,
                         boolean connected) {
            this.profile = profile;
            this.address = WearableLog.address(address);
            this.rawName = rawName == null ? "" : rawName.trim();
            this.canonicalLabel = canonicalLabel == null ? "" : canonicalLabel.trim();
            this.connected = connected;
        }

        WearableProfile profile() {
            return profile;
        }

        String address() {
            return address;
        }

        String rawName() {
            return rawName;
        }

        String canonicalLabel() {
            return canonicalLabel;
        }

        boolean connected() {
            return connected;
        }

        String displayLabel(String fallbackProfileLabel) {
            if (!rawName.isEmpty()) {
                return rawName;
            }
            if (!canonicalLabel.isEmpty()) {
                return canonicalLabel;
            }
            if (fallbackProfileLabel != null && !fallbackProfileLabel.trim().isEmpty()) {
                return fallbackProfileLabel.trim();
            }
            return address;
        }

        String catalogSubtitle(String profileTitle) {
            List<String> parts = new ArrayList<String>(3);
            if (connected) {
                parts.add("当前已连接");
            } else {
                parts.add("系统已配对");
            }
            if (profile.isAndroidWatchApk()) {
                parts.add("USB / 无线调试直装 Watch APK");
            } else if (!address.isEmpty()) {
                parts.add(address);
            }
            if (profileTitle != null && !profileTitle.trim().isEmpty()
                    && !rawName.isEmpty()
                    && !rawName.equalsIgnoreCase(profileTitle.trim())) {
                parts.add(profileTitle.trim());
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(parts.get(i));
            }
            return sb.toString();
        }
    }

    static final class TriageNotice {
        private final TriageKind kind;
        private final String deviceName;
        private final String headline;
        private final String body;
        private final String actionLabel;

        TriageNotice(TriageKind kind,
                     String deviceName,
                     String headline,
                     String body,
                     String actionLabel) {
            this.kind = kind;
            this.deviceName = deviceName == null ? "" : deviceName.trim();
            this.headline = headline == null ? "" : headline.trim();
            this.body = body == null ? "" : body.trim();
            this.actionLabel = actionLabel == null ? "" : actionLabel.trim();
        }

        TriageKind kind() {
            return kind;
        }

        String deviceName() {
            return deviceName;
        }

        String headline() {
            return headline;
        }

        String body() {
            return body;
        }

        String actionLabel() {
            return actionLabel;
        }
    }

    static final class Resolution {
        private final PermissionState permissionState;
        private final ResolutionKind kind;
        private final MatchedCandidate primaryMatch;
        private final List<MatchedCandidate> candidates;
        private final TriageNotice triageNotice;

        Resolution(PermissionState permissionState,
                   ResolutionKind kind,
                   MatchedCandidate primaryMatch,
                   List<MatchedCandidate> candidates,
                   TriageNotice triageNotice) {
            this.permissionState = permissionState;
            this.kind = kind;
            this.primaryMatch = primaryMatch;
            this.candidates = candidates == null
                    ? Collections.<MatchedCandidate>emptyList()
                    : Collections.unmodifiableList(new ArrayList<MatchedCandidate>(candidates));
            this.triageNotice = triageNotice;
        }

        PermissionState permissionState() {
            return permissionState;
        }

        ResolutionKind kind() {
            return kind;
        }

        MatchedCandidate primaryMatch() {
            return primaryMatch;
        }

        List<MatchedCandidate> candidates() {
            return candidates;
        }

        TriageNotice triageNotice() {
            return triageNotice;
        }
    }

    private InstallerAutoDetector() {}

    static Resolution evaluate(PermissionState permissionState,
                               List<RawBondedPeer> rawPeers,
                               boolean phoneCompanionInstalled) {
        PermissionState effectivePerm = permissionState == null
                ? PermissionState.BLUETOOTH_UNAVAILABLE
                : permissionState;
        if (effectivePerm == PermissionState.NEEDS_BLUETOOTH_CONNECT) {
            return new Resolution(
                    effectivePerm,
                    ResolutionKind.NEEDS_PERMISSION,
                    null,
                    Collections.<MatchedCandidate>emptyList(),
                    null);
        }
        if (effectivePerm != PermissionState.GRANTED || rawPeers == null || rawPeers.isEmpty()) {
            return new Resolution(
                    effectivePerm,
                    ResolutionKind.NONE,
                    null,
                    Collections.<MatchedCandidate>emptyList(),
                    null);
        }

        List<RawBondedPeer> deduped = deduplicatePeers(rawPeers);
        List<MatchedCandidate> matched = new ArrayList<MatchedCandidate>();
        List<TriageCandidate> triageCandidates = new ArrayList<TriageCandidate>();

        for (int i = 0; i < deduped.size(); i++) {
            RawBondedPeer peer = deduped.get(i);
            WearDeviceClassifier.Classification cls = WearDeviceClassifier.classify(
                    peer.name(), peer.majorDeviceClass(), peer.fullDeviceClass());
            WearDeviceClassifier.Ecosystem eco = cls.ecosystem();

            if (eco.isInstallerSupported()) {
                WearableProfile profile = WearableProfile.known(cls.installerProfileKey());
                if (profile != null && profile != WearableProfile.WATCH_2) {
                    matched.add(new MatchedCandidate(
                            profile,
                            peer.address(),
                            peer.name(),
                            cls.canonicalLabel(),
                            peer.connected()));
                    continue;
                }
            }

            if (eco == WearDeviceClassifier.Ecosystem.VIVO_BLUEOS) {
                triageCandidates.add(new TriageCandidate(
                        TriageKind.BLUEOS_NO_INSTALLER_NEEDED,
                        peer,
                        cls,
                        1));
                continue;
            }
            if (eco == WearDeviceClassifier.Ecosystem.HUAMI_ZEPP) {
                triageCandidates.add(new TriageCandidate(
                        TriageKind.ZEPP_USE_ZEPP_APP,
                        peer,
                        cls,
                        2));
                continue;
            }
            if (eco == WearDeviceClassifier.Ecosystem.HUAWEI_LITE) {
                triageCandidates.add(new TriageCandidate(
                        TriageKind.HUAWEI_LITE_USE_HEALTH_HAP,
                        peer,
                        cls,
                        2));
                continue;
            }
            if (eco == WearDeviceClassifier.Ecosystem.HUAWEI_STAGE) {
                triageCandidates.add(new TriageCandidate(
                        TriageKind.HUAWEI_STAGE_USE_HDC_HAP,
                        peer,
                        cls,
                        2));
                continue;
            }
            if (eco.isUnsupportedWearable()) {
                triageCandidates.add(new TriageCandidate(
                        TriageKind.UNSUPPORTED_CLOSED_RTOS,
                        peer,
                        cls,
                        3));
                continue;
            }

            // Custom-nicknamed wearable previously bound in installer SharedPreferences ("bandProfile:<MAC>")
            if (peer.rememberedProfile() != null && peer.fullDeviceClass() != WearDeviceClassifier.BT_CLASS_CAR_AUDIO) {
                matched.add(new MatchedCandidate(
                        peer.rememberedProfile(),
                        peer.address(),
                        peer.name(),
                        peer.name(),
                        peer.connected()));
            }
        }

        Collections.sort(matched, new Comparator<MatchedCandidate>() {
            @Override
            public int compare(MatchedCandidate a, MatchedCandidate b) {
                if (a.connected() != b.connected()) {
                    return a.connected() ? -1 : 1;
                }
                String la = a.displayLabel("").toLowerCase(Locale.ROOT);
                String lb = b.displayLabel("").toLowerCase(Locale.ROOT);
                int byName = la.compareTo(lb);
                if (byName != 0) return byName;
                return a.address().compareTo(b.address());
            }
        });

        if (!matched.isEmpty()) {
            List<MatchedCandidate> activeConnected = new ArrayList<MatchedCandidate>();
            for (int i = 0; i < matched.size(); i++) {
                MatchedCandidate item = matched.get(i);
                if (item.connected()) {
                    activeConnected.add(item);
                }
            }
            if (activeConnected.size() == 1) {
                return new Resolution(
                        effectivePerm,
                        ResolutionKind.SINGLE_MATCH,
                        activeConnected.get(0),
                        matched,
                        null);
            }
            if (activeConnected.isEmpty() && matched.size() == 1) {
                return new Resolution(
                        effectivePerm,
                        ResolutionKind.SINGLE_MATCH,
                        matched.get(0),
                        matched,
                        null);
            }
            return new Resolution(
                    effectivePerm,
                    ResolutionKind.MULTIPLE_MATCHES,
                    null,
                    matched,
                    null);
        }

        if (!triageCandidates.isEmpty()) {
            Collections.sort(triageCandidates, new Comparator<TriageCandidate>() {
                @Override
                public int compare(TriageCandidate a, TriageCandidate b) {
                    if (a.peer.connected() != b.peer.connected()) {
                        return a.peer.connected() ? -1 : 1;
                    }
                    return Integer.compare(a.priorityOrder, b.priorityOrder);
                }
            });
            TriageNotice notice = buildTriageNotice(triageCandidates.get(0), phoneCompanionInstalled);
            return new Resolution(
                    effectivePerm,
                    ResolutionKind.TRIAGE_ONLY,
                    null,
                    Collections.<MatchedCandidate>emptyList(),
                    notice);
        }

        return new Resolution(
                effectivePerm,
                ResolutionKind.NONE,
                null,
                Collections.<MatchedCandidate>emptyList(),
                null);
    }

    static TriageNotice describeEcosystemLookupHint(String query, boolean phoneCompanionInstalled) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        WearDeviceClassifier.Classification cls = WearDeviceClassifier.classify(trimmed);
        WearDeviceClassifier.Ecosystem eco = cls.ecosystem();
        if (eco == WearDeviceClassifier.Ecosystem.VIVO_BLUEOS) {
            return buildBlueOsTriageNotice(
                    cls.canonicalLabel().isEmpty() ? trimmed : cls.canonicalLabel(),
                    phoneCompanionInstalled);
        }
        if (eco == WearDeviceClassifier.Ecosystem.HUAMI_ZEPP) {
            return buildZeppTriageNotice(
                    cls.canonicalLabel().isEmpty() ? trimmed : cls.canonicalLabel(),
                    phoneCompanionInstalled);
        }
        if (eco == WearDeviceClassifier.Ecosystem.HUAWEI_LITE) {
            return buildHuaweiLiteTriageNotice(
                    cls.canonicalLabel().isEmpty() ? trimmed : cls.canonicalLabel(),
                    phoneCompanionInstalled);
        }
        if (eco == WearDeviceClassifier.Ecosystem.HUAWEI_STAGE) {
            return buildHuaweiStageTriageNotice(
                    cls.canonicalLabel().isEmpty() ? trimmed : cls.canonicalLabel(),
                    phoneCompanionInstalled);
        }
        if (eco.isUnsupportedWearable()) {
            return buildUnsupportedTriageNotice(trimmed, cls.canonicalLabel(), phoneCompanionInstalled);
        }
        return null;
    }

    static String formatBluetoothAutoMatchBanner(String deviceLabel) {
        String clean = cleanDeviceLabel(deviceLabel);
        return "✦ 已根据系统蓝牙自动匹配：" + clean + " · 点此重选 ›";
    }

    static String formatCompanionDeepLinkBanner(String detectedBtName, String fallbackProfileLabel) {
        String clean = (detectedBtName != null && !detectedBtName.trim().isEmpty())
                ? detectedBtName.trim()
                : cleanDeviceLabel(fallbackProfileLabel);
        return "✦ 已由口袋车控自动匹配：" + clean + " · 点此重选 ›";
    }

    private static String cleanDeviceLabel(String label) {
        if (label == null || label.trim().isEmpty()) {
            return "当前穿戴设备";
        }
        return label.trim();
    }

    private static List<RawBondedPeer> deduplicatePeers(List<RawBondedPeer> rawPeers) {
        Map<String, RawBondedPeer> byKey = new LinkedHashMap<String, RawBondedPeer>();
        int unnamedIdx = 0;
        for (int i = 0; i < rawPeers.size(); i++) {
            RawBondedPeer peer = rawPeers.get(i);
            if (peer == null) continue;
            String key;
            if (!peer.address().isEmpty()) {
                key = "mac:" + peer.address();
            } else if (!peer.name().isEmpty()) {
                key = "name:" + peer.name().toLowerCase(Locale.ROOT);
            } else {
                key = "idx:" + (unnamedIdx++);
            }
            RawBondedPeer prev = byKey.get(key);
            if (prev == null) {
                byKey.put(key, peer);
            } else if (!prev.connected() && peer.connected()) {
                byKey.put(key, peer);
            }
        }
        return new ArrayList<RawBondedPeer>(byKey.values());
    }

    private static TriageNotice buildTriageNotice(TriageCandidate candidate,
                                                  boolean phoneCompanionInstalled) {
        String display = !candidate.peer.name().isEmpty()
                ? candidate.peer.name()
                : (!candidate.classification.canonicalLabel().isEmpty()
                ? candidate.classification.canonicalLabel()
                : candidate.peer.address());
        if (candidate.kind == TriageKind.BLUEOS_NO_INSTALLER_NEEDED) {
            return buildBlueOsTriageNotice(display, phoneCompanionInstalled);
        }
        if (candidate.kind == TriageKind.ZEPP_USE_ZEPP_APP) {
            return buildZeppTriageNotice(display, phoneCompanionInstalled);
        }
        if (candidate.kind == TriageKind.HUAWEI_LITE_USE_HEALTH_HAP) {
            return buildHuaweiLiteTriageNotice(display, phoneCompanionInstalled);
        }
        if (candidate.kind == TriageKind.HUAWEI_STAGE_USE_HDC_HAP) {
            return buildHuaweiStageTriageNotice(display, phoneCompanionInstalled);
        }
        return buildUnsupportedTriageNotice(
                candidate.peer.name(),
                display,
                phoneCompanionInstalled);
    }

    private static TriageNotice buildBlueOsTriageNotice(String deviceName,
                                                        boolean phoneCompanionInstalled) {
        String action = phoneCompanionInstalled ? "打开口袋车控" : "前往安装口袋车控";
        return new TriageNotice(
                TriageKind.BLUEOS_NO_INSTALLER_NEEDED,
                deviceName,
                "检测到蓝河手表：" + deviceName,
                "vivo / iQOO 蓝河手表无需使用车控安装助手刷包。请直接在手表「应用商店」搜索下载「腕上车控」，打开手机端「口袋车控」即可通过 vivo 健康桥接或蓝牙直连通信。",
                action);
    }

    private static TriageNotice buildZeppTriageNotice(String deviceName,
                                                      boolean phoneCompanionInstalled) {
        String action = phoneCompanionInstalled ? "打开口袋车控" : "前往安装口袋车控";
        return new TriageNotice(
                TriageKind.ZEPP_USE_ZEPP_APP,
                deviceName,
                "检测到华米手表：" + deviceName,
                "Amazfit / Zepp OS 手表无需通过本助手蓝牙刷包。请在手机「Zepp」App 应用商店搜索安装「口袋车控」，再打开手机端「口袋车控」连接即可。",
                action);
    }

    private static TriageNotice buildHuaweiLiteTriageNotice(String deviceName,
                                                            boolean phoneCompanionInstalled) {
        String action = phoneCompanionInstalled ? "打开口袋车控" : "前往安装口袋车控";
        return new TriageNotice(
                TriageKind.HUAWEI_LITE_USE_HEALTH_HAP,
                deviceName,
                "检测到华为运动手表：" + deviceName,
                "华为 WATCH GT 3–7 / FIT 2–4 / Ultimate（轻鸿蒙）无需通过本助手蓝牙或 ADB 刷包。表端轻鸿蒙 .hap 当前处于限量内测阶段（需登记手表 UDID 获取调测包，经华为「运动健康 → 应用调测助手」安装），装妥后打开手机端「口袋车控」连接即可。",
                action);
    }

    private static TriageNotice buildHuaweiStageTriageNotice(String deviceName,
                                                             boolean phoneCompanionInstalled) {
        String action = phoneCompanionInstalled ? "打开口袋车控" : "前往安装口袋车控";
        return new TriageNotice(
                TriageKind.HUAWEI_STAGE_USE_HDC_HAP,
                deviceName,
                "检测到华为智能手表：" + deviceName,
                "华为 WATCH 5 / 6+ / Ultimate 2（HarmonyOS NEXT Stage）不安装安卓 APK，无需通过本助手无线 ADB 刷包。请刷入 Stage 架构表端 .hap（开启无线调试后使用电脑 hdc install 安装，或待上架后从手表华为应用市场获取），再打开手机端「口袋车控」配合华为运动健康连接即可。",
                action);
    }

    private static TriageNotice buildUnsupportedTriageNotice(String rawName,
                                                             String displayTitle,
                                                             boolean phoneCompanionInstalled) {
        WearableProfile.UnsupportedInfo details = null;
        try {
            details = WearableProfile.classifyUnsupported(rawName, "");
        } catch (Throwable ignored) {
            // Pure JVM unit tests without Android R resources still fall back cleanly if needed.
        }
        String body;
        if (details != null) {
            body = details.reason() + " " + details.alternatives();
        } else {
            body = "该机型采用封闭轻智能系统或未开放第三方跨端通信接口，无法安装腕上车控表端。仍可直接在手机端安装使用「口袋车控」座舱、控制中心磁贴与无感控车。";
        }
        String action = phoneCompanionInstalled ? "仅使用手机端口袋车控" : "前往安装口袋车控";
        return new TriageNotice(
                TriageKind.UNSUPPORTED_CLOSED_RTOS,
                displayTitle,
                "检测到暂不支持表端安装的设备：" + displayTitle,
                body,
                action);
    }

    private static final class TriageCandidate {
        final TriageKind kind;
        final RawBondedPeer peer;
        final WearDeviceClassifier.Classification classification;
        final int priorityOrder;

        TriageCandidate(TriageKind kind,
                        RawBondedPeer peer,
                        WearDeviceClassifier.Classification classification,
                        int priorityOrder) {
            this.kind = kind;
            this.peer = peer;
            this.classification = classification;
            this.priorityOrder = priorityOrder;
        }
    }

    static boolean needsBluetoothConnectPermission(Context context) {
        return needsBluetoothConnectPermission(
                Build.VERSION.SDK_INT,
                context != null && Build.VERSION.SDK_INT >= 31
                        ? context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                        : true);
    }

    static boolean needsBluetoothConnectPermission(int sdkInt, boolean bluetoothConnectGranted) {
        return sdkInt >= 31 && !bluetoothConnectGranted;
    }

    @SuppressLint("MissingPermission")
    static Resolution inspectSystemBluetooth(Context context,
                                             SharedPreferences deviceSettings,
                                             boolean phoneCompanionInstalled) {
        if (context == null) {
            return evaluate(PermissionState.BLUETOOTH_UNAVAILABLE, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
        }
        if (needsBluetoothConnectPermission(context)) {
            return evaluate(PermissionState.NEEDS_BLUETOOTH_CONNECT, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
        }
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) {
                return evaluate(PermissionState.BLUETOOTH_UNAVAILABLE, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
            }
            if (!adapter.isEnabled()) {
                return evaluate(PermissionState.BLUETOOTH_DISABLED, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
            }
            Set<String> gattConnectedAddresses = new HashSet<String>();
            try {
                List<BluetoothDevice> gattConnected = manager.getConnectedDevices(BluetoothProfile.GATT);
                if (gattConnected != null) {
                    for (BluetoothDevice dev : gattConnected) {
                        if (dev != null) {
                            String addr = WearableLog.address(dev.getAddress());
                            if (!addr.isEmpty()) {
                                gattConnectedAddresses.add(addr);
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // Ignore OEM GATT query restrictions.
            }

            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) {
                return evaluate(PermissionState.GRANTED, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
            }
            List<RawBondedPeer> peers = new ArrayList<RawBondedPeer>(bonded.size());
            for (BluetoothDevice device : bonded) {
                if (device == null) continue;
                String mac = WearableLog.address(device.getAddress());
                String name = safeDeviceName(device);
                boolean connected = gattConnectedAddresses.contains(mac) || isAclConnected(device);
                int majorClass = 0;
                int fullClass = 0;
                try {
                    BluetoothClass btClass = device.getBluetoothClass();
                    if (btClass != null) {
                        majorClass = btClass.getMajorDeviceClass();
                        fullClass = btClass.getDeviceClass();
                    }
                } catch (RuntimeException ignored) {
                    // Ignore missing class info.
                }
                WearableProfile remembered = null;
                if (deviceSettings != null && !mac.isEmpty()) {
                    remembered = WearableProfile.known(deviceSettings.getString("bandProfile:" + mac, ""));
                }
                peers.add(new RawBondedPeer(mac, name, connected, majorClass, fullClass, remembered));
            }
            return evaluate(PermissionState.GRANTED, peers, phoneCompanionInstalled);
        } catch (SecurityException denied) {
            return evaluate(PermissionState.NEEDS_BLUETOOTH_CONNECT, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
        } catch (RuntimeException failure) {
            return evaluate(PermissionState.BLUETOOTH_UNAVAILABLE, Collections.<RawBondedPeer>emptyList(), phoneCompanionInstalled);
        }
    }

    @SuppressLint("MissingPermission")
    private static String safeDeviceName(BluetoothDevice device) {
        try {
            String raw = device.getName();
            return raw == null ? "" : raw.trim();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static boolean isAclConnected(BluetoothDevice device) {
        try {
            Method m = BluetoothDevice.class.getMethod("isConnected");
            Object result = m.invoke(device);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
