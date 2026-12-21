package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Persists and resolves the last handshake-reported wearable app version ({@code hello.bandApp})
 * across Vela, Android Watch SPP, vivo BlueOS BLE, and Huami Zepp OS channels so update checks
 * work even when the wearable screen is off or disconnected.
 */
final class WearVersionTracker {
    static final String KEY_VERSION_VELA = "wearHelloVersion_VELA";
    static final String KEY_VERSION_SPP = "wearHelloVersion_SPP";
    static final String KEY_VERSION_BLUEOS = "wearHelloVersion_BLUEOS_BLE";
    static final String KEY_VERSION_ZEPP = "wearHelloVersion_ZEPP_LOOPBACK";
    static final String KEY_LAST_TRANSPORT = "wearHelloLastTransport";
    static final String KEY_BLUEOS_LEGACY_SEEN = "wearBlueOsLegacyHelloSeen";

    static final String LABEL_BLUEOS = "vivo / iQOO 蓝河手表";
    static final String LABEL_ZEPP = "华米 Amazfit / Zepp 手表";
    static final String LABEL_VELA = "小米手环 / Vela 穿戴端";
    static final String LABEL_ANDROID_WATCH = "安卓手表端";
    static final String LABEL_GENERIC = "穿戴端";

    interface Store {
        String get(String key);
        void put(String key, String value);
    }

    record Snapshot(String version, String channelLabel, boolean blueOsLegacySeen) {}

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

    static boolean recordHello(Store store, ModuleRegistry.Wear transport, String rawBandApp) {
        if (store == null || transport == null) return false;
        String key = versionKey(transport);
        if (key.isEmpty()) return false;

        boolean changed = false;
        String transportName = transport.name();
        if (!transportName.equals(store.get(KEY_LAST_TRANSPORT))) {
            store.put(KEY_LAST_TRANSPORT, transportName);
            changed = true;
        }

        String normalized = validOrEmpty(rawBandApp);
        if (!normalized.isEmpty()) {
            if (!normalized.equals(store.get(key))) {
                store.put(key, normalized);
                changed = true;
            }
            if (transport == ModuleRegistry.Wear.BLUEOS_BLE
                    && !store.get(KEY_BLUEOS_LEGACY_SEEN).isEmpty()) {
                store.put(KEY_BLUEOS_LEGACY_SEEN, "");
                changed = true;
            }
        } else if (transport == ModuleRegistry.Wear.BLUEOS_BLE) {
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
        if (!store.get(KEY_BLUEOS_LEGACY_SEEN).isEmpty()) {
            store.put(KEY_BLUEOS_LEGACY_SEEN, "");
            changed = true;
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
        if (ModuleRegistry.Wear.ZEPP_LOOPBACK.name().equals(store.get(KEY_LAST_TRANSPORT))) {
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
        if (effective == WearDeviceMode.BLUEOS) {
            if (!hasBlueOsTarget || store == null) {
                return new Snapshot("", LABEL_BLUEOS, false);
            }
            String version = validOrEmpty(store.get(KEY_VERSION_BLUEOS));
            boolean legacy = version.isEmpty() && "1".equals(store.get(KEY_BLUEOS_LEGACY_SEEN));
            return new Snapshot(version, LABEL_BLUEOS, legacy);
        }
        if (effective == WearDeviceMode.ZEPP_OS) {
            if (!hasZeppTarget || store == null) {
                return new Snapshot("", LABEL_ZEPP, false);
            }
            String version = validOrEmpty(store.get(KEY_VERSION_ZEPP));
            return new Snapshot(version, LABEL_ZEPP, false);
        }
        if (effective == WearDeviceMode.XIAOMI_VELA) {
            String version = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_VELA));
            return new Snapshot(version, LABEL_VELA, false);
        }
        if (effective == WearDeviceMode.ANDROID_WATCH) {
            String version = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_SPP));
            return new Snapshot(version, LABEL_ANDROID_WATCH, false);
        }

        // AUTO mode: prioritize live session transport, then most recent hello transport, then saved history.
        String velaVer = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_VELA));
        String sppVer = store == null ? "" : validOrEmpty(store.get(KEY_VERSION_SPP));
        boolean sppLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.SPP);
        boolean velaLive = liveTransports != null && liveTransports.contains(ModuleRegistry.Wear.VELA);
        String lastTransport = store == null ? "" : store.get(KEY_LAST_TRANSPORT);

        if (sppLive && !sppVer.isEmpty()) return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false);
        if (velaLive && !velaVer.isEmpty()) return new Snapshot(velaVer, LABEL_VELA, false);
        if (ModuleRegistry.Wear.SPP.name().equals(lastTransport) && !sppVer.isEmpty()) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false);
        }
        if (ModuleRegistry.Wear.VELA.name().equals(lastTransport) && !velaVer.isEmpty()) {
            return new Snapshot(velaVer, LABEL_VELA, false);
        }
        if (watchOnlyDetected && !sppVer.isEmpty()) {
            return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false);
        }
        if (!velaVer.isEmpty()) return new Snapshot(velaVer, LABEL_VELA, false);
        if (!sppVer.isEmpty()) return new Snapshot(sppVer, LABEL_ANDROID_WATCH, false);
        return new Snapshot("", watchOnlyDetected ? LABEL_ANDROID_WATCH : LABEL_GENERIC, false);
    }

    private static String versionKey(ModuleRegistry.Wear transport) {
        return switch (transport) {
            case VELA -> KEY_VERSION_VELA;
            case SPP -> KEY_VERSION_SPP;
            case BLUEOS_BLE -> KEY_VERSION_BLUEOS;
            case ZEPP_LOOPBACK -> KEY_VERSION_ZEPP;
        };
    }

    private static String validOrEmpty(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return AppUpdater.isVersion(trimmed) ? trimmed : "";
    }

    private static String normalizeAddress(String address) {
        return address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
    }
}
