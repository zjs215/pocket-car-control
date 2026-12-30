package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.media.AudioManager;
import android.media.MediaRouter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.SystemClock;

import java.util.EnumSet;
import java.util.Objects;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Bounded observation window. A NetworkRequest keeps an eligible cellular network up,
 * it does not bind the host process or change the system's default network. */
final class TripNetwork {
    private final GarageApp app;
    private final Handler main;
    private final TripBridge bridge;
    private final ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private final Runnable evaluate = this::evaluate;
    private final Runnable stop = this::stop;
    private long firstWeak, expires;
    private Network seen;
    private boolean applied, forceAllowed;
    private EnumSet<TripPolicy.Feature> options;
    private String recorder, approvedWifi;
    private ControlAuthorizationPrompt.Target identity;

    TripNetwork(GarageApp app, Handler main, TripBridge bridge) {
        this.app = app;
        this.main = main;
        this.bridge = bridge;
        cm = app.getSystemService(ConnectivityManager.class);
    }

    static boolean usable(NetworkCapabilities caps) {
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
    }

    void begin(EnumSet<TripPolicy.Feature> selection, String recorder, String wifi, boolean allowForce) {
        if (cm == null || bridge.pending() || !selection.contains(PREFER) && !selection.contains(DISCONNECT)
                && !selection.contains(RECORDER)) return;
        if (expires == 0) {
            options = selection.clone();
            this.recorder = recorder;
            approvedWifi = wifi;
            identity = app.authorizationTarget();
            expires = SystemClock.elapsedRealtime() + TripPolicy.LEASE_MS;
            main.postDelayed(stop, TripPolicy.LEASE_MS);
        }
        forceAllowed |= allowForce;
        evaluate();
    }

    @SuppressWarnings("deprecation")
    private boolean canDisconnect(String ssid) {
        if (!forceAllowed || ssid.isEmpty() || !ssid.equals(approvedWifi)
                || bridge.hotspotOwned() || app.trip.driving()
                || NetworkSuppressionGate.matchesNetwork(ssid, app.networkSuppressionSsids())) return false;
        AudioManager audio = app.getSystemService(AudioManager.class);
        if (audio == null || audio.getMode() != AudioManager.MODE_NORMAL || audio.isMusicActive()) return false;
        MediaRouter router = app.getSystemService(MediaRouter.class);
        if (router == null) return false;
        MediaRouter.RouteInfo projection = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO);
        return projection == null || projection == router.getDefaultRoute();
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void evaluate() {
        main.removeCallbacks(evaluate);
        if (expires == 0 || applied || bridge.pending()) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= expires || !Objects.equals(identity, app.authorizationTarget())
                || app.washMode.blocked() || !app.evaluateActiveAntiCrossover().allowCacheWrite()) { stop(); return; }
        try {
            Network active = cm.getActiveNetwork();
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    || cm.getRestrictBackgroundStatus() == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
                stop();
                return;
            }
            var wifi = NetworkSuppressionGate.readCurrentSnapshot(app);
            boolean local = !recorder.isEmpty() && recorder.equals(wifi.ssid());
            if (local && !options.contains(RECORDER)) { stop(); return; }
            if (!local && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    && !wifi.weakSignal(app.networkSuppressionMinDbm())) {
                firstWeak = 0;
                return;
            }
            if (!active.equals(seen) || firstWeak == 0) {
                seen = active;
                firstWeak = now;
            }
            if (callback == null) {
                callback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
                        if (callback == this) evaluate();
                    }
                };
                cm.requestNetwork(new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
                        .build(), callback, main);
            }
            boolean cell = false;
            for (Network network : cm.getAllNetworks()) {
                NetworkCapabilities c = cm.getNetworkCapabilities(network);
                if (c == null) continue;
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { stop(); return; }
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && usable(c)) cell = true;
            }
            if (now - firstWeak < TripPolicy.WEAK_MS) {
                main.postDelayed(evaluate, TripPolicy.WEAK_MS - (now - firstWeak));
                return;
            }
            TripPolicy.Route route = TripPolicy.route(new TripPolicy.Network(true, cell, false,
                    true, local, wifi.hasSsid(), options.contains(DISCONNECT) && canDisconnect(wifi.ssid())),
                    options.contains(PREFER), options.contains(DISCONNECT), options.contains(RECORDER));
            if (route == TripPolicy.Route.KEEP) return;
            applied = true;
            bridge.request(app.brand.packageName, route, false, false,
                    route == TripPolicy.Route.WIFI_OFF ? approvedWifi : "");
        } catch (RuntimeException unavailable) { stop(); }
    }

    void stop() {
        if (callback != null) {
            try { cm.unregisterNetworkCallback(callback); } catch (RuntimeException ignored) {}
            callback = null;
        }
        main.removeCallbacks(evaluate);
        main.removeCallbacks(stop);
        identity = null;
        expires = firstWeak = 0;
        applied = forceAllowed = false;
        seen = null;
    }
}
