package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Tracks the active Wi-Fi SSID, signal strength, and internet validation while a key monitor runs. */
final class NetworkSuppressionGate {
    static final int MIN_SUPPRESSION_RSSI_DBM = -75;
    static final int MIN_THRESHOLD_DBM = -85;
    static final int MAX_THRESHOLD_DBM = -65;
    static final int UNKNOWN_RSSI = Integer.MIN_VALUE;

    record WifiSnapshot(String ssid, int rssiDbm, boolean validated) {
        static final WifiSnapshot EMPTY = new WifiSnapshot("", UNKNOWN_RSSI, false);

        boolean hasSsid() {
            return !ssid.isEmpty();
        }

        boolean weakSignal() {
            return weakSignal(MIN_SUPPRESSION_RSSI_DBM);
        }

        boolean weakSignal(int minRssiDbm) {
            return rssiDbm != UNKNOWN_RSSI && rssiDbm < clampThresholdDbm(minRssiDbm);
        }

        boolean healthyForSuppression() {
            return healthyForSuppression(MIN_SUPPRESSION_RSSI_DBM);
        }

        boolean healthyForSuppression(int minRssiDbm) {
            return hasSsid() && validated && !weakSignal(minRssiDbm);
        }
    }

    static final int ACTIVE_DECISION_MIN_DBM = MIN_THRESHOLD_DBM - 1;
    static final int ACTIVE_DECISION_MAX_DBM = MAX_THRESHOLD_DBM + 11;
    static final int STRONG_SIGNAL_STEP_DBM = 6;

    private volatile WifiSnapshot snapshot = WifiSnapshot.EMPTY;
    private volatile WifiSnapshot lastNotifiedSnapshot = WifiSnapshot.EMPTY;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private BroadcastReceiver rssiReceiver;

    void start(Context context, Runnable changed) {
        stop(context);
        updateAndResetNotified(readCurrentSnapshot(context));
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager != null) {
            ConnectivityManager.NetworkCallback callback = createCallback(context, changed);
            try {
                NetworkRequest request = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .build();
                manager.registerNetworkCallback(request, callback);
                connectivityManager = manager;
                networkCallback = callback;
            } catch (RuntimeException ignored) {
                connectivityManager = null;
                networkCallback = null;
            }
        }
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                WifiSnapshot current = readCurrentSnapshot(context);
                int intentRssi = normalizeRssi(intent.getIntExtra(WifiManager.EXTRA_NEW_RSSI, UNKNOWN_RSSI));
                if (current.hasSsid() && intentRssi != UNKNOWN_RSSI) {
                    current = new WifiSnapshot(current.ssid(), intentRssi, current.validated());
                }
                if (updateSnapshotForCallback(current)) changed.run();
            }
        };
        IntentFilter filter = new IntentFilter(WifiManager.RSSI_CHANGED_ACTION);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            rssiReceiver = receiver;
        } catch (SecurityException unavailable) {
            // Keep the network callback on devices that restrict Wi-Fi broadcasts.
        }
    }

    void stop(Context context) {
        if (rssiReceiver != null) {
            try {
                context.unregisterReceiver(rssiReceiver);
            } catch (RuntimeException ignored) {
                // Ignore if already unregistered.
            }
            rssiReceiver = null;
        }
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                // Ignore if already unregistered by the system.
            }
        }
        connectivityManager = null;
        networkCallback = null;
        snapshot = WifiSnapshot.EMPTY;
        lastNotifiedSnapshot = WifiSnapshot.EMPTY;
    }

    private ConnectivityManager.NetworkCallback createCallback(Context context, Runnable changed) {
        if (Build.VERSION.SDK_INT >= 31) {
            return new ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                @Override public void onAvailable(Network network) {
                    if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
                }

                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    WifiSnapshot next = snapshotFromCapabilities(context, capabilities);
                    if (updateSnapshotForCallback(next)) changed.run();
                }

                @Override public void onLost(Network network) {
                    if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
                }

                @Override public void onUnavailable() {
                    if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
                }
            };
        }
        return new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
            }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                WifiSnapshot next = snapshotFromCapabilities(context, capabilities);
                if (updateSnapshotForCallback(next)) changed.run();
            }

            @Override public void onLost(Network network) {
                if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
            }

            @Override public void onUnavailable() {
                if (updateSnapshotForCallback(readCurrentSnapshot(context))) changed.run();
            }
        };
    }

    boolean updateSsid(String rawSsid) {
        return updateSnapshot(new WifiSnapshot(normalizeSsid(rawSsid), UNKNOWN_RSSI, true));
    }

    private void updateAndResetNotified(WifiSnapshot raw) {
        updateSnapshot(raw);
        lastNotifiedSnapshot = snapshot;
    }

    private boolean updateSnapshotForCallback(WifiSnapshot raw) {
        WifiSnapshot next = raw == null ? WifiSnapshot.EMPTY
                : new WifiSnapshot(normalizeSsid(raw.ssid()), normalizeRssi(raw.rssiDbm()), raw.validated());
        if (Objects.equals(next, snapshot)) return false;
        snapshot = next;
        if (!shouldNotifyChange(lastNotifiedSnapshot, next)) return false;
        lastNotifiedSnapshot = next;
        return true;
    }

    static boolean shouldNotifyChange(WifiSnapshot baseline, WifiSnapshot next) {
        if (Objects.equals(baseline, next)) return false;
        if (baseline == null || next == null) return true;
        if (!Objects.equals(baseline.ssid(), next.ssid()) || baseline.validated() != next.validated()) {
            return true;
        }
        if (!next.hasSsid()) return false;
        int prevRssi = baseline.rssiDbm();
        int nextRssi = next.rssiDbm();
        if (prevRssi == UNKNOWN_RSSI || nextRssi == UNKNOWN_RSSI) return true;
        if ((prevRssi >= ACTIVE_DECISION_MIN_DBM && prevRssi <= ACTIVE_DECISION_MAX_DBM)
                || (nextRssi >= ACTIVE_DECISION_MIN_DBM && nextRssi <= ACTIVE_DECISION_MAX_DBM)) {
            return true;
        }
        return Math.abs(prevRssi - nextRssi) >= STRONG_SIGNAL_STEP_DBM;
    }

    boolean updateSnapshot(WifiSnapshot raw) {
        WifiSnapshot next = raw == null ? WifiSnapshot.EMPTY
                : new WifiSnapshot(normalizeSsid(raw.ssid()), normalizeRssi(raw.rssiDbm()), raw.validated());
        if (Objects.equals(next, snapshot)) return false;
        snapshot = next;
        return true;
    }

    String connectedSsid() {
        return snapshot.ssid();
    }

    WifiSnapshot snapshot() {
        return snapshot;
    }

    boolean blocksAutomation(boolean enabled, List<String> configuredNetworks) {
        return blocksAutomation(enabled, configuredNetworks, MIN_SUPPRESSION_RSSI_DBM);
    }

    boolean blocksAutomation(boolean enabled, List<String> configuredNetworks, int minRssiDbm) {
        return enabled && snapshot.healthyForSuppression(minRssiDbm)
                && matchesNetwork(snapshot.ssid(), configuredNetworks);
    }

    static int clampThresholdDbm(int dbm) {
        return Math.max(MIN_THRESHOLD_DBM, Math.min(MAX_THRESHOLD_DBM, dbm));
    }

    static String normalizeSsid(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1).trim();
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (value.isEmpty() || "<unknown ssid>".equals(lower) || "0x".equals(lower)) {
            return "";
        }
        return value;
    }

    static int normalizeRssi(int rssiDbm) {
        if (rssiDbm <= -127 || rssiDbm >= 0) return UNKNOWN_RSSI;
        return rssiDbm;
    }

    static List<String> choices(String current, List<String> saved, List<String> visible) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add(normalizeSsid(current));
        for (String name : saved) names.add(normalizeSsid(name));
        for (String name : visible) names.add(normalizeSsid(name));
        names.remove("");
        return List.copyOf(names);
    }

    static List<String> parseNetworks(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        LinkedHashSet<String> items = new LinkedHashSet<>();
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            try {
                JSONArray array = new JSONArray(trimmed);
                for (int i = 0; i < array.length(); i++) {
                    String normalized = normalizeSsid(array.optString(i, ""));
                    if (!normalized.isEmpty()) items.add(normalized);
                }
                return List.copyOf(items);
            } catch (JSONException ignored) {
                // Fall back to line-based parsing.
            }
        }
        for (String line : trimmed.split("\\R")) {
            String normalized = normalizeSsid(line);
            if (!normalized.isEmpty()) items.add(normalized);
        }
        return List.copyOf(items);
    }

    static String encodeNetworks(List<String> networks) {
        if (networks == null || networks.isEmpty()) return "";
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String item : networks) {
            String normalized = normalizeSsid(item);
            if (!normalized.isEmpty()) unique.add(normalized);
        }
        if (unique.isEmpty()) return "";
        JSONArray array = new JSONArray();
        for (String item : unique) array.put(item);
        return array.toString();
    }

    static boolean matchesNetwork(String connectedSsid, List<String> configuredNetworks) {
        String current = normalizeSsid(connectedSsid);
        if (current.isEmpty() || configuredNetworks == null || configuredNetworks.isEmpty()) return false;
        for (String item : configuredNetworks) {
            if (current.equals(normalizeSsid(item))) return true;
        }
        return false;
    }

    static String statusSummary(boolean enabled, List<String> configuredNetworks, WifiSnapshot snapshot) {
        return statusSummary(enabled, configuredNetworks, snapshot, MIN_SUPPRESSION_RSSI_DBM);
    }

    static String statusSummary(boolean enabled, List<String> configuredNetworks, WifiSnapshot snapshot, int minRssiDbm) {
        if (!enabled) return "当前：已关闭";
        List<String> list = configuredNetworks == null ? List.of() : configuredNetworks;
        if (list.isEmpty()) return "当前：已开启 · 暂未指定网络";
        WifiSnapshot current = snapshot == null ? WifiSnapshot.EMPTY : snapshot;
        if (matchesNetwork(current.ssid(), list)) {
            if (!current.validated()) {
                return "当前：已连「" + current.ssid() + "」但无有效网络 · 未抑制";
            }
            if (current.weakSignal(minRssiDbm)) {
                return "当前：已连「" + current.ssid() + "」但信号弱（" + current.rssiDbm() + " dBm）· 未抑制";
            }
            return "当前：已连接「" + current.ssid() + "」· 已抑制自动解闭锁";
        }
        if (current.hasSsid()) {
            return "当前：已开启（" + list.size() + " 个网络 · 当前为「" + current.ssid() + "」）";
        }
        return "当前：已开启（" + list.size() + " 个网络 · 未连接 Wi-Fi）";
    }

    static String statusSummary(boolean enabled, List<String> configuredNetworks, String connectedSsid) {
        return statusSummary(enabled, configuredNetworks, new WifiSnapshot(normalizeSsid(connectedSsid), UNKNOWN_RSSI, true));
    }

    @SuppressLint("MissingPermission")
    static String weakWifiHint(Context context) {
        return weakWifiHint(context, MIN_SUPPRESSION_RSSI_DBM);
    }

    @SuppressLint("MissingPermission")
    static String weakWifiHint(Context context, int minRssiDbm) {
        if (context == null) return "";
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        if (connectivity == null) return "";
        Network active = connectivity.getActiveNetwork();
        if (active == null) return "";
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(active);
        if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "";
        boolean validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        int rssi = readRssi(context, capabilities);
        if (!validated || (rssi != UNKNOWN_RSSI && rssi < clampThresholdDbm(minRssiDbm))) {
            return "当前 Wi-Fi 弱或不可用，建议关闭 Wi-Fi 改用移动数据";
        }
        return "";
    }

    @SuppressLint("MissingPermission")
    static WifiSnapshot readCurrentSnapshot(Context context) {
        if (context == null) return WifiSnapshot.EMPTY;
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        if (connectivity != null) {
            Network active = connectivity.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(active);
                if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return snapshotFromCapabilities(context, capabilities);
                }
            }
        }
        String ssid = readSsidFromWifiManager(context);
        int rssi = readRssiFromWifiManager(context);
        if (ssid.isEmpty()) return WifiSnapshot.EMPTY;
        // The SSID is still useful to the picker, but a legacy reading cannot prove connectivity.
        return new WifiSnapshot(ssid, rssi, false);
    }

    static String readCurrentSsid(Context context) {
        return readCurrentSnapshot(context).ssid();
    }

    private static WifiSnapshot snapshotFromCapabilities(Context context, NetworkCapabilities capabilities) {
        if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return WifiSnapshot.EMPTY;
        }
        boolean validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        String ssid = "";
        if (Build.VERSION.SDK_INT >= 29 && capabilities.getTransportInfo() instanceof WifiInfo info) {
            ssid = normalizeSsid(info.getSSID());
        }
        if (ssid.isEmpty()) ssid = readSsidFromWifiManager(context);
        int rssi = readRssi(context, capabilities);
        return new WifiSnapshot(ssid, rssi, validated);
    }

    private static int readRssi(Context context, NetworkCapabilities capabilities) {
        if (capabilities != null && Build.VERSION.SDK_INT >= 29) {
            if (capabilities.getTransportInfo() instanceof WifiInfo info) {
                int rssi = normalizeRssi(info.getRssi());
                if (rssi != UNKNOWN_RSSI) return rssi;
            }
            int signalStrength = normalizeRssi(capabilities.getSignalStrength());
            if (signalStrength != UNKNOWN_RSSI) return signalStrength;
        }
        return readRssiFromWifiManager(context);
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String readSsidFromWifiManager(Context context) {
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null) return "";
        try {
            WifiInfo info = wifi.getConnectionInfo();
            return info == null ? "" : normalizeSsid(info.getSSID());
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static int readRssiFromWifiManager(Context context) {
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null) return UNKNOWN_RSSI;
        try {
            WifiInfo info = wifi.getConnectionInfo();
            return info == null ? UNKNOWN_RSSI : normalizeRssi(info.getRssi());
        } catch (RuntimeException ignored) {
            return UNKNOWN_RSSI;
        }
    }
}
