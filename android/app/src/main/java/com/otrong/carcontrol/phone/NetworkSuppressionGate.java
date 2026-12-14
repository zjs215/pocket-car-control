package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.Context;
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

/** Tracks the active Wi-Fi SSID while a Bluetooth key monitor is running. */
final class NetworkSuppressionGate {
    private volatile String connectedSsid = "";
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    void start(Context context, Runnable changed) {
        stop(context);
        updateSsid(readCurrentSsid(context));
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return;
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

    void stop(Context context) {
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                // Ignore if already unregistered by the system.
            }
        }
        connectivityManager = null;
        networkCallback = null;
        connectedSsid = "";
    }

    private ConnectivityManager.NetworkCallback createCallback(Context context, Runnable changed) {
        if (Build.VERSION.SDK_INT >= 31) {
            return new ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                @Override public void onAvailable(Network network) {
                    if (updateSsid(readCurrentSsid(context))) changed.run();
                }

                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    String ssid = ssidFromCapabilities(capabilities);
                    if (ssid.isEmpty()) ssid = readCurrentSsid(context);
                    if (updateSsid(ssid)) changed.run();
                }

                @Override public void onLost(Network network) {
                    if (updateSsid(readCurrentSsid(context))) changed.run();
                }

                @Override public void onUnavailable() {
                    if (updateSsid(readCurrentSsid(context))) changed.run();
                }
            };
        }
        return new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                if (updateSsid(readCurrentSsid(context))) changed.run();
            }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                String ssid = ssidFromCapabilities(capabilities);
                if (ssid.isEmpty()) ssid = readCurrentSsid(context);
                if (updateSsid(ssid)) changed.run();
            }

            @Override public void onLost(Network network) {
                if (updateSsid(readCurrentSsid(context))) changed.run();
            }

            @Override public void onUnavailable() {
                if (updateSsid(readCurrentSsid(context))) changed.run();
            }
        };
    }

    boolean updateSsid(String rawSsid) {
        String next = normalizeSsid(rawSsid);
        if (Objects.equals(next, connectedSsid)) return false;
        connectedSsid = next;
        return true;
    }

    String connectedSsid() {
        return connectedSsid;
    }

    boolean blocksAutomation(boolean enabled, List<String> configuredNetworks) {
        return enabled && matchesNetwork(connectedSsid, configuredNetworks);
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

    static String statusSummary(boolean enabled, List<String> configuredNetworks, String connectedSsid) {
        if (!enabled) return "当前：已关闭";
        List<String> list = configuredNetworks == null ? List.of() : configuredNetworks;
        if (list.isEmpty()) return "当前：已开启 · 暂未指定网络";
        String current = normalizeSsid(connectedSsid);
        if (matchesNetwork(current, list)) {
            return "当前：已连接「" + current + "」· 已抑制自动解闭锁";
        }
        if (!current.isEmpty()) {
            return "当前：已开启（" + list.size() + " 个网络 · 当前为「" + current + "」）";
        }
        return "当前：已开启（" + list.size() + " 个网络 · 未连接 Wi-Fi）";
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    static String readCurrentSsid(Context context) {
        if (context == null) return "";
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        if (connectivity != null) {
            Network active = connectivity.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(active);
                if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    String fromCaps = ssidFromCapabilities(capabilities);
                    if (!fromCaps.isEmpty()) return fromCaps;
                }
            }
        }
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null) return "";
        try {
            WifiInfo info = wifi.getConnectionInfo();
            return info == null ? "" : normalizeSsid(info.getSSID());
        } catch (SecurityException | RuntimeException ignored) {
            return "";
        }
    }

    private static String ssidFromCapabilities(NetworkCapabilities capabilities) {
        if (capabilities == null || Build.VERSION.SDK_INT < 29) return "";
        if (capabilities.getTransportInfo() instanceof WifiInfo info) {
            return normalizeSsid(info.getSSID());
        }
        return "";
    }
}
