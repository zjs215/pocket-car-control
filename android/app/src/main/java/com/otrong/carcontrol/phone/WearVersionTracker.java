package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Persists and resolves the last handshake-reported wearable app version ({@code hello.bandApp})
 * and physical screen form factor ({@code hello.screen}) across Vela, Android Watch SPP, vivo
 * BlueOS BLE, and Huami Zepp OS channels, alongside pending installer-flashed versions awaiting
 * their first wrist open so update prompts never false-alarm right after installation.
 */
final class WearVersionTracker {
    static final String KEY_VERSION_VELA = "wearHelloVersion_VELA";
    static final String KEY_VELA_LITE = "wearHelloLite_VELA";
    static final String VELA_EXPLICIT_LITE_MIN_VERSION = "0.8.0";
    static final String KEY_HELLO_AT_VELA = "wearHelloAt_VELA";
    static final String KEY_SCREEN_VELA = "wearHelloScreen_VELA";
    static final String KEY_VERSION_SPP = "wearHelloVersion_SPP";
    static final String KEY_HELLO_AT_SPP = "wearHelloAt_SPP";
    static final String KEY_SCREEN_SPP = "wearHelloScreen_SPP";
    static final String KEY_CODE_SPP = "wearHelloCode_SPP";
    static final String KEY_SELF_UPDATE_V1_SPP = "wearHelloSelfUpdateV1_SPP";
    static final String KEY_CAN_INSTALL_SPP = "wearHelloCanInstall_SPP";
    static final String KEY_VERSION_BLUEOS = "wearHelloVersion_BLUEOS_BLE";
    static final String KEY_BLUEOS_LITE = "wearHelloLite_BLUEOS_BLE";
    static final String KEY_BLUEOS_CAR_FETCH = "wearHelloCarFetch_BLUEOS_BLE";
    static final String KEY_HELLO_AT_BLUEOS = "wearHelloAt_BLUEOS_BLE";
    static final String KEY_SCREEN_BLUEOS = "wearHelloScreen_BLUEOS_BLE";
    static final String KEY_VERSION_ZEPP = "wearHelloVersion_ZEPP_LOOPBACK";
    static final String KEY_VERSION_HUAWEI = "wearHelloVersion_HUAWEI_WEAR_ENGINE";
    static final String KEY_HELLO_AT_HUAWEI = "wearHelloAt_HUAWEI_WEAR_ENGINE";
    static final String KEY_SCREEN_HUAWEI = "wearHelloScreen_HUAWEI_WEAR_ENGINE";
    static final String KEY_HELLO_AT_ZEPP = "wearHelloAt_ZEPP_LOOPBACK";
    static final String KEY_SCREEN_ZEPP = "wearHelloScreen_ZEPP_LOOPBACK";
    static final String KEY_LAST_TRANSPORT = "wearHelloLastTransport";
    static final String KEY_BLUEOS_LEGACY_SEEN = "wearBlueOsLegacyHelloSeen";

    static final String KEY_PENDING_VERSION_VELA = "wearPendingInstallVersion_VELA";
    static final String KEY_PENDING_AT_VELA = "wearPendingInstallAt_VELA";
    static final String KEY_PENDING_DEVICE_VELA = "wearPendingInstallDevice_VELA";
    static final String KEY_AUTO_LAUNCH_AT_VELA = "wearPendingAutoLaunchAt_VELA";
    static final String KEY_PENDING_VERSION_SPP = "wearPendingInstallVersion_SPP";
    static final String KEY_PENDING_AT_SPP = "wearPendingInstallAt_SPP";
    static final String KEY_PENDING_DEVICE_SPP = "wearPendingInstallDevice_SPP";
    static final String KEY_LAST_PENDING_TRANSPORT = "wearPendingLastTransport";

    static final String LABEL_BLUEOS = "vivo / iQOO 蓝河手表";
    static final String LABEL_ZEPP = "华米 Amazfit / Zepp 手表";
    static final String LABEL_HUAWEI = "华为运动手表";
    static final String LABEL_VELA = "小米手环 / Vela 穿戴端";
    static final String LABEL_ANDROID_WATCH = "安卓手表端";
    static final String LABEL_GENERIC = "穿戴端";

    interface Store {
        String get(String key);
        void put(String key, String value);
    }

    record Snapshot(
            String version,
            String channelLabel,
            boolean blueOsLegacySeen,
            String pendingInstalledVersion,
            String pendingDeviceLabel,
            boolean liveConnected) {
        Snapshot(String version, String channelLabel, boolean blueOsLegacySeen) {
            this(version, channelLabel, blueOsLegacySeen, "", "", false);
        }

        boolean hasPendingInstall() {
            return AppUpdater.isVersion(pendingInstalledVersion)
                    && !WearConnectionDiagnostics.isUnsupportedRedmiWatch4(pendingDeviceLabel)
                    && (!AppUpdater.isVersion(version)
                            || AppUpdater.compareVersions(pendingInstalledVersion, version) != 0);
        }

        String effectiveVersion() {
            if (hasPendingInstall()
                    && (!AppUpdater.isVersion(version)
                            || AppUpdater.compareVersions(pendingInstalledVersion, version) > 0)) {
                return pendingInstalledVersion.trim();
            }
            return version == null ? "" : version.trim();
        }
    }

    private WearVersionTracker() {}

    static Store prefsStore(SharedPreferences prefs) {
        return new Store() {
            @Override public String get(String key) {
                return prefs == null ? "" : prefs.getString(key, "");
            }

            @Override public void put(String key, String value) {
                if (prefs == null) return;
                if (value == null || value.isEmpty()) {
                    prefs.edit().remove(key).apply();
                } else {
                    prefs.edit().putString(key, value).apply();
                }
            }
        };
    }

    static Store mapStore(Map<String, String> backing) {
        return new Store() {
            @Override public String get(String key) {
                String value = backing.get(key);
                return value == null ? "" : value;
            }

            @Override public void put(String key, String value) {
                if (value == null || value.isEmpty()) backing.remove(key);
                else backing.put(key, value);
            }
        };
    }

    static boolean recordWatchSelfUpdateHello(Store store,
                                              int bandCode,
                                              boolean selfUpdateSupported,
                                              boolean canInstall) {
        if (store == null) return false;
        boolean changed = false;
        String codeStr = bandCode > 0 ? Integer.toString(bandCode) : "";
        if (!codeStr.equals(store.get(KEY_CODE_SPP))) {
            store.put(KEY_CODE_SPP, codeStr);
            changed = true;
        }
        String supStr = selfUpdateSupported ? "1" : "";
        if (!supStr.equals(store.get(KEY_SELF_UPDATE_V1_SPP))) {
            store.put(KEY_SELF_UPDATE_V1_SPP, supStr);
            changed = true;
        }
        String instStr = (selfUpdateSupported && canInstall) ? "1" : "";
        if (!instStr.equals(store.get(KEY_CAN_INSTALL_SPP))) {
            store.put(KEY_CAN_INSTALL_SPP, instStr);
            changed = true;
        }
        return changed;
    }

    static int sppBandCode(Store store) {
        if (store == null) return 0;
        long parsed = parsePositiveLong(store.get(KEY_CODE_SPP));
        return parsed > Integer.MAX_VALUE ? 0 : (int) parsed;
    }

    static boolean sppSupportsSelfUpdate(Store store) {
        return store != null && "1".equals(store.get(KEY_SELF_UPDATE_V1_SPP));
    }

    static boolean sppCanInstallPackages(Store store) {
        return store != null && "1".equals(store.get(KEY_CAN_INSTALL_SPP));
    }

    static boolean isAndroidWatchContext(WearDeviceMode mode, Snapshot snap) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.ANDROID_WATCH) return true;
        if (effective != WearDeviceMode.AUTO) return false;
        return snap != null && LABEL_ANDROID_WATCH.equals(snap.channelLabel());
    }

    static boolean recordHello(Store store, ModuleRegistry.Wear transport, String rawBandApp) {
        return recordHello(store, transport, rawBandApp, false);
    }

    static boolean recordHello(Store store, ModuleRegistry.Wear transport, String rawBandApp, boolean lite) {
        return recordHello(store, transport, rawBandApp, lite, System.currentTimeMillis());
    }

    static boolean recordHello(Store store,
                               ModuleRegistry.Wear transport,
                               String rawBandApp,
                               boolean lite,
                               long nowMs) {
        return recordHello(store, transport, rawBandApp, lite, "", nowMs);
    }

    static boolean recordHello(Store store,
                               ModuleRegistry.Wear transport,
                               String rawBandApp,
                               boolean lite,
                               String rawScreenForm,
                               long nowMs) {
        return recordHello(store, transport, rawBandApp, lite, rawScreenForm, false, nowMs);
    }

    static boolean recordHello(Store store,
                               ModuleRegistry.Wear transport,
                               String rawBandApp,
                               boolean lite,
                               String rawScreenForm,
                               boolean carFetch,
                               long nowMs) {
        if (store == null || transport == null) return false;
        String key = versionKey(transport);
        if (key.isEmpty()) return false;

        boolean changed = false;
        String transportName = transport.name();
        if (!transportName.equals(store.get(KEY_LAST_TRANSPORT))) {
            store.put(KEY_LAST_TRANSPORT, transportName);
            changed = true;
        }

        String validScreen = WearDeviceClassifier.ScreenFormFactor.fromWireToken(rawScreenForm).wireToken;
        String screenKey = screenFormKey(transport);
        if (!validScreen.isEmpty() && !screenKey.isEmpty() && !validScreen.equals(store.get(screenKey))) {
            store.put(screenKey, validScreen);
            changed = true;
        }

        String normalized = validOrEmpty(rawBandApp);
        if (transport == ModuleRegistry.Wear.VELA) {
            if (lite) {
                if (!"1".equals(store.get(KEY_VELA_LITE))) {
                    store.put(KEY_VELA_LITE, "1");
                    changed = true;
                }
            } else if (!normalized.isEmpty()
                    && AppUpdater.compareVersions(normalized, VELA_EXPLICIT_LITE_MIN_VERSION) >= 0
                    && !store.get(KEY_VELA_LITE).isEmpty()) {
                store.put(KEY_VELA_LITE, "");
                changed = true;
            }
        } else if (transport == ModuleRegistry.Wear.BLUEOS_BLE) {
            String desiredBlueOsLite = lite ? "1" : "";
            if (!desiredBlueOsLite.equals(store.get(KEY_BLUEOS_LITE))) {
                store.put(KEY_BLUEOS_LITE, desiredBlueOsLite);
                changed = true;
            }
            String desiredCarFetch = (!lite && carFetch) ? "1" : "";
            if (!desiredCarFetch.equals(store.get(KEY_BLUEOS_CAR_FETCH))) {
                store.put(KEY_BLUEOS_CAR_FETCH, desiredCarFetch);
                changed = true;
            }
        }
        if (!normalized.isEmpty()) {
            if (!normalized.equals(store.get(key))) {
                store.put(key, normalized);
                changed = true;
            }
            String helloAtKey = helloAtKey(transport);
            if (!helloAtKey.isEmpty() && nowMs > 0) {
                store.put(helloAtKey, Long.toString(nowMs));
            }
            if (clearPendingForTransport(store, transport)) {
                changed = true;
            }
            if (transport == ModuleRegistry.Wear.BLUEOS_BLE
                    && !store.get(KEY_BLUEOS_LEGACY_SEEN).isEmpty()) {
                store.put(KEY_BLUEOS_LEGACY_SEEN, "");
                changed = true;
            }
        } else if (transport == ModuleRegistry.Wear.BLUEOS_BLE) {
            if (nowMs > 0) {
                store.put(KEY_HELLO_AT_BLUEOS, Long.toString(nowMs));
            }
            if (!store.get(KEY_VERSION_BLUEOS).isEmpty()) {
                store.put(KEY_VERSION_BLUEOS, "");
                changed = true;
            }
            if (!"1".equals(store.get(KEY_BLUEOS_LEGACY_SEEN))) {
                store.put(KEY_BLUEOS_LEGACY_SEEN, "1");
                changed = true;
            }
        }
        return changed;
    }

    static String resolveRememberedScreenForm(Store store,
                                              WearDeviceMode mode,
                                              Set<ModuleRegistry.Wear> liveTransports,
                                              boolean hasBlueOsTarget,
                                              boolean hasZeppTarget) {
        if (store == null) return "";
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.BLUEOS) {
            return hasBlueOsTarget ? store.get(KEY_SCREEN_BLUEOS) : "";
        }
        if (effective == WearDeviceMode.ZEPP_OS) {
            return hasZeppTarget ? store.get(KEY_SCREEN_ZEPP) : "";
        }
        if (effective == WearDeviceMode.HUAWEI) {
            return store.get(KEY_SCREEN_HUAWEI);
        }
        if (effective == WearDeviceMode.XIAOMI_VELA) {
            return store.get(KEY_SCREEN_VELA);
        }
        if (effective == WearDeviceMode.ANDROID_WATCH) {
            return store.get(KEY_SCREEN_SPP);
        }
        if (liveTransports != null) {
            if (liveTransports.contains(ModuleRegistry.Wear.SPP) && !store.get(KEY_SCREEN_SPP).isEmpty()) {
                return store.get(KEY_SCREEN_SPP);
            }
            if (liveTransports.contains(ModuleRegistry.Wear.VELA) && !store.get(KEY_SCREEN_VELA).isEmpty()) {
                return store.get(KEY_SCREEN_VELA);
            }
            if (liveTransports.contains(ModuleRegistry.Wear.BLUEOS_BLE) && !store.get(KEY_SCREEN_BLUEOS).isEmpty()) {
                return store.get(KEY_SCREEN_BLUEOS);
            }
            if (liveTransports.contains(ModuleRegistry.Wear.ZEPP_LOOPBACK) && !store.get(KEY_SCREEN_ZEPP).isEmpty()) {
                return store.get(KEY_SCREEN_ZEPP);
            }
            if (liveTransports.contains(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE) && !store.get(KEY_SCREEN_HUAWEI).isEmpty()) {
                return store.get(KEY_SCREEN_HUAWEI);
            }
        }
        ModuleRegistry.Wear last = parseTransport(store.get(KEY_LAST_TRANSPORT));
        if (last != null) {
            String key = screenFormKey(last);
            if (!key.isEmpty()) return store.get(key);
        }
        return "";
    }

    static ModuleRegistry.Wear lastHelloTransport(Store store) {
        if (store == null) return null;
        return parseTransport(store.get(KEY_LAST_TRANSPORT));
    }

    static long lastHelloTimestampMs(Store store, ModuleRegistry.Wear transport) {
        if (store == null || transport == null) return 0L;
        String key = helloAtKey(transport);
        return key.isEmpty() ? 0L : parsePositiveLong(store.get(key));
    }

    static ModuleRegistry.Wear freshPendingInstallTransport(Store store) {
        if (store == null) return null;
        String velaPending = validOrEmpty(store.get(KEY_PENDING_VERSION_VELA));
        String velaDev = store.get(KEY_PENDING_DEVICE_VELA);
        if (WearConnectionDiagnostics.isUnsupportedRedmiWatch4(velaDev)) {
            velaPending = "";
        }
        String sppPending = validOrEmpty(store.get(KEY_PENDING_VERSION_SPP));
        long velaAt = velaPending.isEmpty() ? 0L : parsePositiveLong(store.get(KEY_PENDING_AT_VELA));
        long sppAt = sppPending.isEmpty() ? 0L : parsePositiveLong(store.get(KEY_PENDING_AT_SPP));
        long velaHelloAt = parsePositiveLong(store.get(KEY_HELLO_AT_VELA));
        long sppHelloAt = parsePositiveLong(store.get(KEY_HELLO_AT_SPP));
        boolean freshVela = !velaPending.isEmpty() && velaAt > Math.max(velaHelloAt, sppHelloAt);
        boolean freshSpp = !sppPending.isEmpty() && sppAt > Math.max(velaHelloAt, sppHelloAt);
        if (freshVela && freshSpp) {
            return sppAt >= velaAt ? ModuleRegistry.Wear.SPP : ModuleRegistry.Wear.VELA;
        }
        if (freshSpp) return ModuleRegistry.Wear.SPP;
        if (freshVela) return ModuleRegistry.Wear.VELA;
        return null;
    }

    static String pendingInstallDeviceFor(Store store, ModuleRegistry.Wear transport) {
        if (store == null || transport == null) return "";
        String key = pendingDeviceKey(transport);
        return key.isEmpty() ? "" : store.get(key);
    }

    static boolean recordPendingInstall(Store store,
                                        ModuleRegistry.Wear transport,
                                        String rawVersion,
                                        boolean lite,
                                        String deviceLabel,
                                        long installedAtMs) {
        if (store == null || (transport != ModuleRegistry.Wear.VELA && transport != ModuleRegistry.Wear.SPP)) {
            return false;
        }
        if (transport == ModuleRegistry.Wear.VELA
                && WearConnectionDiagnostics.isUnsupportedRedmiWatch4(deviceLabel)) {
            return clearPendingForTransport(store, transport);
        }
        String normalized = validOrEmpty(rawVersion);
        if (normalized.isEmpty()) return false;

        long ts = installedAtMs > 0 ? installedAtMs : System.currentTimeMillis();
        long lastHelloAt = parsePositiveLong(store.get(helloAtKey(transport)));
        if (lastHelloAt > 0 && ts <= lastHelloAt) {
            return false;
        }

        boolean changed = false;
        if (transport == ModuleRegistry.Wear.VELA) {
            changed |= markVelaLite(store, lite);
        }

        String confirmed = validOrEmpty(store.get(versionKey(transport)));
        if (transport == ModuleRegistry.Wear.SPP && !normalized.equals(confirmed) && !store.get(KEY_CODE_SPP).isEmpty()) {
            store.put(KEY_CODE_SPP, "");
            changed = true;
        }
        if (normalized.equals(confirmed)) {
            changed |= clearPendingForTransport(store, transport);
            return changed;
        }

        String pVerKey = pendingVersionKey(transport);
        String pAtKey = pendingAtKey(transport);
        String pDevKey = pendingDeviceKey(transport);
        String cleanDev = deviceLabel == null ? "" : deviceLabel.trim();
        String tsStr = Long.toString(ts);

        if (!normalized.equals(store.get(pVerKey))) {
            store.put(pVerKey, normalized);
            changed = true;
        }
        if (!tsStr.equals(store.get(pAtKey))) {
            store.put(pAtKey, tsStr);
            changed = true;
        }
        if (!cleanDev.equals(store.get(pDevKey))) {
            store.put(pDevKey, cleanDev);
            changed = true;
        }
        if (!transport.name().equals(store.get(KEY_LAST_PENDING_TRANSPORT))) {
            store.put(KEY_LAST_PENDING_TRANSPORT, transport.name());
            changed = true;
        }
        return changed;
    }

    static boolean consumeAutoLaunchPendingVela(Store store) {
        if (store == null) return false;
        String pendingVer = validOrEmpty(store.get(KEY_PENDING_VERSION_VELA));
        if (pendingVer.isEmpty()) return false;
        if (WearConnectionDiagnostics.isUnsupportedRedmiWatch4(store.get(KEY_PENDING_DEVICE_VELA))) {
            return false;
        }
        long pendingAt = parsePositiveLong(store.get(KEY_PENDING_AT_VELA));
        if (pendingAt <= 0) return false;
        long attemptedAt = parsePositiveLong(store.get(KEY_AUTO_LAUNCH_AT_VELA));
        if (attemptedAt >= pendingAt) return false;
        store.put(KEY_AUTO_LAUNCH_AT_VELA, Long.toString(pendingAt));
        return true;
    }

    private static boolean clearPendingForTransport(Store store, ModuleRegistry.Wear transport) {
        String pVerKey = pendingVersionKey(transport);
        if (pVerKey.isEmpty()) return false;
        boolean changed = false;
        if (!store.get(pVerKey).isEmpty()) {
            store.put(pVerKey, "");
            changed = true;
        }
        String pAtKey = pendingAtKey(transport);
        if (!pAtKey.isEmpty() && !store.get(pAtKey).isEmpty()) {
            store.put(pAtKey, "");
        }
        String pDevKey = pendingDeviceKey(transport);
        if (!pDevKey.isEmpty() && !store.get(pDevKey).isEmpty()) {
            store.put(pDevKey, "");
        }
        if (transport.name().equals(store.get(KEY_LAST_PENDING_TRANSPORT))) {
            store.put(KEY_LAST_PENDING_TRANSPORT, "");
        }
        return changed;
    }

    static boolean markVelaLite(Store store, boolean lite) {
        if (store == null) return false;
        String desired = lite ? "1" : "";
        if (desired.equals(store.get(KEY_VELA_LITE))) return false;
        store.put(KEY_VELA_LITE, desired);
        return true;
    }

    static boolean isVelaLiteActive(
            Store store,
            WearDeviceMode mode,
            Set<ModuleRegistry.Wear> liveTransports,
            boolean watchOnlyDetected) {
        if (store == null || !"1".equals(store.get(KEY_VELA_LITE))) return false;
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.XIAOMI_VELA) return true;
        if (effective != WearDeviceMode.AUTO) return false;
        if (liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.SPP)) return false;
        if (liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.VELA)) return true;
        if (ModuleRegistry.Wear.SPP.name().equals(store.get(KEY_LAST_TRANSPORT))) return false;
        return !watchOnlyDetected;
    }

    static boolean isBlueOsLiteActive(
            Store store,
            WearDeviceMode mode,
            boolean hasBlueOsTarget) {
        if (store == null || !hasBlueOsTarget || !"1".equals(store.get(KEY_BLUEOS_LITE))) return false;
        return mode == WearDeviceMode.BLUEOS;
    }

    static boolean isBlueOsCarFetchSupported(
            Store store,
            WearDeviceMode mode,
            boolean hasBlueOsTarget) {
        if (store == null || !hasBlueOsTarget) return false;
        if (mode != WearDeviceMode.BLUEOS) return false;
        if ("1".equals(store.get(KEY_BLUEOS_LITE))) return false;
        return "1".equals(store.get(KEY_BLUEOS_CAR_FETCH));
    }

    static boolean clearBlueOsIfTargetChanged(Store store, String previousAddress, String nextAddress) {
        if (store == null) return false;
        String prev = normalizeAddress(previousAddress);
        String next = normalizeAddress(nextAddress);
        if (Objects.equals(prev, next)) return false;

        boolean changed = false;
        if (!store.get(KEY_VERSION_BLUEOS).isEmpty()) {
            store.put(KEY_VERSION_BLUEOS, "");
            changed = true;
        }
        if (!store.get(KEY_BLUEOS_LITE).isEmpty()) {
            store.put(KEY_BLUEOS_LITE, "");
            changed = true;
        }
        if (!store.get(KEY_BLUEOS_CAR_FETCH).isEmpty()) {
            store.put(KEY_BLUEOS_CAR_FETCH, "");
            changed = true;
        }
        if (!store.get(KEY_BLUEOS_LEGACY_SEEN).isEmpty()) {
            store.put(KEY_BLUEOS_LEGACY_SEEN, "");
            changed = true;
        }
        if (!store.get(KEY_SCREEN_BLUEOS).isEmpty()) {
            store.put(KEY_SCREEN_BLUEOS, "");
            changed = true;
        }
        if (!store.get(KEY_HELLO_AT_BLUEOS).isEmpty()) {
            store.put(KEY_HELLO_AT_BLUEOS, "");
        }
        if (ModuleRegistry.Wear.BLUEOS_BLE.name().equals(store.get(KEY_LAST_TRANSPORT))) {
            store.put(KEY_LAST_TRANSPORT, "");
            changed = true;
        }
        return changed;
    }

    static boolean clearZeppVersion(Store store) {
        if (store == null) return false;
        boolean changed = false;
        if (!store.get(KEY_VERSION_ZEPP).isEmpty()) {
            store.put(KEY_VERSION_ZEPP, "");
            changed = true;
        }
        if (!store.get(KEY_SCREEN_ZEPP).isEmpty()) {
            store.put(KEY_SCREEN_ZEPP, "");
            changed = true;
        }
        if (!store.get(KEY_HELLO_AT_ZEPP).isEmpty()) {
            store.put(KEY_HELLO_AT_ZEPP, "");
        }
        if (ModuleRegistry.Wear.ZEPP_LOOPBACK.name().equals(store.get(KEY_LAST_TRANSPORT))) {
            store.put(KEY_LAST_TRANSPORT, "");
            changed = true;
        }
        return changed;
    }

    static boolean clearHuaweiVersion(Store store) {
        if (store == null) return false;
        boolean changed = false;
        if (!store.get(KEY_VERSION_HUAWEI).isEmpty()) {
            store.put(KEY_VERSION_HUAWEI, "");
            changed = true;
        }
        if (!store.get(KEY_SCREEN_HUAWEI).isEmpty()) {
            store.put(KEY_SCREEN_HUAWEI, "");
            changed = true;
        }
        if (!store.get(KEY_HELLO_AT_HUAWEI).isEmpty()) {
            store.put(KEY_HELLO_AT_HUAWEI, "");
            changed = true;
        }
        if (ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE.name().equals(store.get(KEY_LAST_TRANSPORT))) {
            store.put(KEY_LAST_TRANSPORT, "");
            changed = true;
        }
        return changed;
    }

    static Snapshot resolve(Store store,
                            WearDeviceMode mode,
                            Set<ModuleRegistry.Wear> liveTransports,
                            boolean hasBlueOsTarget,
                            boolean watchOnlyDetected) {
        return resolve(store, mode, liveTransports, hasBlueOsTarget, true, watchOnlyDetected);
    }

    static Snapshot resolve(Store store,
                            WearDeviceMode mode,
                            Set<ModuleRegistry.Wear> liveTransports,
                            boolean hasBlueOsTarget,
                            boolean hasZeppTarget,
                            boolean watchOnlyDetected) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        boolean sppLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.SPP);
        boolean velaLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.VELA);
        boolean blueLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.BLUEOS_BLE);
        boolean zeppLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.ZEPP_LOOPBACK);
        boolean huaweiLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE);

        if (effective == WearDeviceMode.BLUEOS) {
            if (!hasBlueOsTarget || store == null) {
                return new Snapshot("", LABEL_BLUEOS, false, "", "", false);
            }
            String version = validOrEmpty(store.get(KEY_VERSION_BLUEOS));
            boolean legacy = version.isEmpty() && "1".equals(store.get(KEY_BLUEOS_LEGACY_SEEN));
            return new Snapshot(version, LABEL_BLUEOS, legacy, "", "", blueLive);
        }
        if (effective == WearDeviceMode.ZEPP_OS) {
            if (!hasZeppTarget || store == null) {
                return new Snapshot("", LABEL_ZEPP, false, "", "", false);
            }
            String version = validOrEmpty(store.get(KEY_VERSION_ZEPP));
            return new Snapshot(version, LABEL_ZEPP, false, "", "", zeppLive);
        }
        if (effective == WearDeviceMode.HUAWEI) {
            String version = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_HUAWEI));
            return new Snapshot(version, LABEL_HUAWEI, false, "", "", huaweiLive);
        }
        if (effective == WearDeviceMode.XIAOMI_VELA) {
            String version = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_VELA));
            String pending = (store == null || (velaLive && !version.isEmpty()))
                    ? "" : validOrEmpty(store.get(KEY_PENDING_VERSION_VELA));
            String pendingDev = pending.isEmpty() || store == null ? "" : store.get(KEY_PENDING_DEVICE_VELA);
            return new Snapshot(version, LABEL_VELA, false, pending, pendingDev, velaLive);
        }
        if (effective == WearDeviceMode.ANDROID_WATCH) {
            String version = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_SPP));
            String pending = (store == null || (sppLive && !version.isEmpty()))
                    ? "" : validOrEmpty(store.get(KEY_PENDING_VERSION_SPP));
            String pendingDev = pending.isEmpty() || store == null ? "" : store.get(KEY_PENDING_DEVICE_SPP);
            return new Snapshot(version, LABEL_ANDROID_WATCH, false, pending, pendingDev, sppLive);
        }

        // AUTO mode: prioritize live session transport, then fresh pending installer flash,
        // then most recent hello transport, then saved history.
        String velaVer = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_VELA));
        String sppVer = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_SPP));
        String velaPending = store == null ? "" : validOrEmpty(store.get(KEY_PENDING_VERSION_VELA));
        String sppPending = store == null ? "" : validOrEmpty(store.get(KEY_PENDING_VERSION_SPP));
        String velaPendingDev = (store == null || velaPending.isEmpty()) ? "" : store.get(KEY_PENDING_DEVICE_VELA);
        String sppPendingDev = (store == null || sppPending.isEmpty()) ? "" : store.get(KEY_PENDING_DEVICE_SPP);
        String lastTransport = store == null ? "" : store.get(KEY_LAST_TRANSPORT);
        String lastPendingTransport = store == null ? "" : store.get(KEY_LAST_PENDING_TRANSPORT);

        if (sppLive && !sppVer.isEmpty()) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false, "", "", true);
        }
        if (velaLive && !velaVer.isEmpty()) {
            return new Snapshot(velaVer, LABEL_VELA, false, "", "", true);
        }

        long velaHelloAt = store == null ? 0L : parsePositiveLong(store.get(KEY_HELLO_AT_VELA));
        long sppHelloAt = store == null ? 0L : parsePositiveLong(store.get(KEY_HELLO_AT_SPP));
        long velaPendingAt = store == null ? 0L : parsePositiveLong(store.get(KEY_PENDING_AT_VELA));
        long sppPendingAt = store == null ? 0L : parsePositiveLong(store.get(KEY_PENDING_AT_SPP));

        if (ModuleRegistry.Wear.SPP.name().equals(lastPendingTransport)
                && !sppPending.isEmpty()
                && sppPendingAt > velaHelloAt) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false, sppPending, sppPendingDev, false);
        }
        if (ModuleRegistry.Wear.VELA.name().equals(lastPendingTransport)
                && !velaPending.isEmpty()
                && velaPendingAt > sppHelloAt) {
            return new Snapshot(velaVer, LABEL_VELA, false, velaPending, velaPendingDev, false);
        }

        if (ModuleRegistry.Wear.SPP.name().equals(lastTransport) && (!sppVer.isEmpty() || !sppPending.isEmpty())) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false, sppPending, sppPendingDev, false);
        }
        if (ModuleRegistry.Wear.VELA.name().equals(lastTransport) && (!velaVer.isEmpty() || !velaPending.isEmpty())) {
            return new Snapshot(velaVer, LABEL_VELA, false, velaPending, velaPendingDev, false);
        }
        if (watchOnlyDetected && (!sppVer.isEmpty() || !sppPending.isEmpty())) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false, sppPending, sppPendingDev, false);
        }
        if (!velaVer.isEmpty() || !velaPending.isEmpty()) {
            return new Snapshot(velaVer, LABEL_VELA, false, velaPending, velaPendingDev, false);
        }
        if (!sppVer.isEmpty() || !sppPending.isEmpty()) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false, sppPending, sppPendingDev, false);
        }
        return new Snapshot("", watchOnlyDetected ? LABEL_ANDROID_WATCH : LABEL_GENERIC, false, "", "", false);
    }

    private static ModuleRegistry.Wear parseTransport(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        for (ModuleRegistry.Wear candidate : ModuleRegistry.Wear.values()) {
            if (candidate.name().equals(raw)) return candidate;
        }
        return null;
    }

    private static String versionKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_VERSION_VELA;
            case SPP -> KEY_VERSION_SPP;
            case BLUEOS_BLE -> KEY_VERSION_BLUEOS;
            case ZEPP_LOOPBACK -> KEY_VERSION_ZEPP;
            case HUAWEI_WEAR_ENGINE -> KEY_VERSION_HUAWEI;
        };
    }

    private static String helloAtKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_HELLO_AT_VELA;
            case SPP -> KEY_HELLO_AT_SPP;
            case BLUEOS_BLE -> KEY_HELLO_AT_BLUEOS;
            case ZEPP_LOOPBACK -> KEY_HELLO_AT_ZEPP;
            case HUAWEI_WEAR_ENGINE -> KEY_HELLO_AT_HUAWEI;
        };
    }

    private static String screenFormKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_SCREEN_VELA;
            case SPP -> KEY_SCREEN_SPP;
            case BLUEOS_BLE -> KEY_SCREEN_BLUEOS;
            case ZEPP_LOOPBACK -> KEY_SCREEN_ZEPP;
            case HUAWEI_WEAR_ENGINE -> KEY_SCREEN_HUAWEI;
        };
    }

    private static String pendingVersionKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_PENDING_VERSION_VELA;
            case SPP -> KEY_PENDING_VERSION_SPP;
            default -> "";
        };
    }

    private static String pendingAtKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_PENDING_AT_VELA;
            case SPP -> KEY_PENDING_AT_SPP;
            default -> "";
        };
    }

    private static String pendingDeviceKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_PENDING_DEVICE_VELA;
            case SPP -> KEY_PENDING_DEVICE_SPP;
            default -> "";
        };
    }

    private static String validOrEmpty(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return AppUpdater.isVersion(trimmed) ? trimmed : "";
    }

    private static long parsePositiveLong(String raw) {
        if (raw == null || raw.isBlank()) return 0L;
        try {
            long parsed = Long.parseLong(raw.trim());
            return Math.max(0L, parsed);
        } catch (NumberFormatException malformed) {
            return 0L;
        }
    }

    private static String normalizeAddress(String address) {
        return address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
    }
}
