package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.location.LocationListener;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Event-driven location resolver for place sensitivity profiles and exclusion zones.
 *
 * <p>Combines a zero-power {@link LocationManager#PASSIVE_PROVIDER} piggyback listener (to capture
 * pre-garage driving anchors and out-of-zone travel shifts from other apps at zero radio cost) with
 * an on-demand single-shot {@code FUSED/NETWORK} fix that avoids GPS satellite spin-up whenever
 * network accuracy is already sufficient.
 */
final class GalaxyUnlockLocation {
    private static final long MAX_AGE_MS = 5 * 60_000L;
    private static final long CAPTURE_MAX_AGE_MS = 30_000L;
    private static final long WARM_CACHE_MAX_AGE_MS = 2 * 60_000L;
    private static final double WARM_CACHE_MAX_ACCURACY_M = 200.0;
    private static final double GOOD_NETWORK_FIX_ACCURACY_M = 250.0;
    private static final long CAPTURE_TIMEOUT_MS = 10_000L;
    private static final long GPS_FALLBACK_DELAY_MS = 4_000L;
    private static final long RETRY_COOLDOWN_MS = 45_000L;
    private static final long PASSIVE_MIN_TIME_MS = 45_000L;
    private static final float PASSIVE_MIN_DISTANCE_M = 120f;

    enum Failure { PERMISSION, LOCATION_DISABLED, NO_PROVIDER, NO_FIX }

    record Reading(GalaxyUnlockProfiles.Point point, long observedAt) {
        boolean freshAt(long now) { return now >= observedAt && now - observedAt <= MAX_AGE_MS; }
    }

    record CaptureResult(Reading reading, Failure failure) {
        CaptureResult(Reading reading) { this(reading, null); }
        CaptureResult(Failure failure) { this(null, failure); }
    }

    private final Context context;
    private final LocationManager manager;
    private Reading latest;
    private CancellationSignal inFlight;
    private long nextStartAt;
    private LocationListener passiveListener;

    GalaxyUnlockLocation(Context context) {
        this.context = context;
        manager = context.getSystemService(LocationManager.class);
    }

    static boolean allowed(Context context) {
        return preciseAllowed(context)
                || context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean preciseAllowed(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    boolean locating() { return inFlight != null; }

    @SuppressLint("MissingPermission")
    void syncPassiveTracking(boolean shouldListen, Consumer<Reading> onPassiveReading) {
        if (!shouldListen || manager == null || !allowed(context)) {
            stopPassiveTracking();
            return;
        }
        if (passiveListener != null) return;
        if (!manager.getAllProviders().contains(LocationManager.PASSIVE_PROVIDER)) return;
        LocationListener listener = location -> {
            Reading reading = usableReadingWithMaxAge(location, WARM_CACHE_MAX_AGE_MS);
            if (reading == null) return;
            latest = reading;
            if (onPassiveReading != null) {
                onPassiveReading.accept(reading);
            }
        };
        try {
            manager.requestLocationUpdates(
                    LocationManager.PASSIVE_PROVIDER,
                    PASSIVE_MIN_TIME_MS,
                    PASSIVE_MIN_DISTANCE_M,
                    listener,
                    Looper.getMainLooper());
            passiveListener = listener;
            Reading passiveCached = usableReadingWithMaxAge(
                    manager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER),
                    PlaceAnchorLatch.DRIVING_ANCHOR_MAX_AGE_MS);
            if (passiveCached != null && onPassiveReading != null) {
                onPassiveReading.accept(passiveCached);
            }
        } catch (SecurityException | IllegalArgumentException | IllegalStateException ignored) {
            passiveListener = null;
        }
    }

    void stopPassiveTracking() {
        LocationListener listener = passiveListener;
        passiveListener = null;
        if (listener != null && manager != null) {
            try {
                manager.removeUpdates(listener);
            } catch (RuntimeException ignored) {
            }
        }
    }

    void startIfAvailable() {
        requestSingleFix(null);
    }

    void requestSingleFix(Consumer<Reading> onResolved) {
        long now = SystemClock.elapsedRealtime();
        if (inFlight != null || now < nextStartAt || !allowed(context)) return;
        nextStartAt = now + RETRY_COOLDOWN_MS;
        KeyRuntimeHistory.INSTANCE.locationRequested(now);
        CancellationSignal signal = new CancellationSignal();
        inFlight = signal;
        capture(context, signal, WARM_CACHE_MAX_AGE_MS, result -> {
            if (inFlight != signal) return;
            inFlight = null;
            if (result.reading() != null) {
                latest = result.reading();
                if (onResolved != null) onResolved.accept(result.reading());
            } else if (result.failure() == Failure.LOCATION_DISABLED || result.failure() == Failure.PERMISSION) {
                latest = null;
            }
        });
    }

    void cancelInFlight() {
        CancellationSignal signal = inFlight;
        inFlight = null;
        if (signal != null) signal.cancel();
    }

    void stop() {
        cancelInFlight();
        stopPassiveTracking();
        latest = null;
        nextStartAt = 0;
    }

    GalaxyUnlockProfiles.Point current() {
        return latest != null && latest.freshAt(SystemClock.elapsedRealtime()) && allowed(context)
                && manager != null && manager.isLocationEnabled() ? latest.point() : null;
    }

    static void capture(Context context, CancellationSignal signal, Consumer<CaptureResult> result) {
        capture(context, signal, CAPTURE_MAX_AGE_MS, result);
    }

    @SuppressLint("MissingPermission")
    private static void capture(Context context, CancellationSignal signal, long cacheMaxAgeMs,
                                Consumer<CaptureResult> result) {
        if (signal.isCanceled()) return;
        if (!allowed(context)) {
            result.accept(new CaptureResult(Failure.PERMISSION));
            return;
        }
        LocationManager manager = context.getSystemService(LocationManager.class);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager == null) {
            result.accept(new CaptureResult(Failure.NO_PROVIDER));
            return;
        }
        if (!manager.isLocationEnabled()) {
            result.accept(new CaptureResult(Failure.LOCATION_DISABLED));
            return;
        }
        List<String> enabled = manager.getProviders(true);
        List<String> providers = new ArrayList<>();
        for (String provider : List.of(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER)) {
            if (enabled.contains(provider) && (!LocationManager.GPS_PROVIDER.equals(provider) || preciseAllowed(context))) {
                providers.add(provider);
            }
        }
        if (providers.isEmpty()) {
            result.accept(new CaptureResult(Failure.NO_PROVIDER));
            return;
        }

        Reading cached = null;
        List<String> cacheSources = new ArrayList<>(providers);
        if (manager.getAllProviders().contains(LocationManager.PASSIVE_PROVIDER)
                && !cacheSources.contains(LocationManager.PASSIVE_PROVIDER)) {
            cacheSources.add(LocationManager.PASSIVE_PROVIDER);
        }
        for (String provider : cacheSources) {
            try {
                Reading candidate = usableReadingWithMaxAge(manager.getLastKnownLocation(provider), cacheMaxAgeMs);
                if (candidate != null
                        && (cacheMaxAgeMs <= CAPTURE_MAX_AGE_MS || candidate.point().accuracy() <= WARM_CACHE_MAX_ACCURACY_M)
                        && (cached == null || candidate.point().accuracy() < cached.point().accuracy())) {
                    cached = candidate;
                }
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                // A provider may stop serving requests after enumeration.
            }
        }
        if (cached != null) result.accept(new CaptureResult(cached));
        else new Capture(manager, signal, providers, result).start();
    }

    @TargetApi(Build.VERSION_CODES.S)
    private static final class Capture {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final LocationManager manager;
        private final CancellationSignal signal;
        private final List<String> providers;
        private final Consumer<CaptureResult> result;
        private final List<CancellationSignal> requests = new ArrayList<>();
        private final Runnable timeout = this::noFix;
        private final Runnable startGps = () -> request(LocationManager.GPS_PROVIDER);
        private Reading bestCoarse;
        private int remaining;
        private boolean finished;

        Capture(LocationManager manager, CancellationSignal signal, List<String> providers,
                Consumer<CaptureResult> result) {
            this.manager = manager;
            this.signal = signal;
            this.providers = providers;
            this.result = result;
            remaining = providers.size();
        }

        void start() {
            signal.setOnCancelListener(() -> main.post(() -> finish(null)));
            main.postDelayed(timeout, CAPTURE_TIMEOUT_MS);
            for (String provider : providers) {
                if (LocationManager.GPS_PROVIDER.equals(provider) && providers.size() > 1) {
                    main.postDelayed(startGps, GPS_FALLBACK_DELAY_MS);
                } else {
                    request(provider);
                }
            }
        }

        @SuppressLint("MissingPermission")
        private void request(String provider) {
            if (finished || signal.isCanceled()) return;
            CancellationSignal request = new CancellationSignal();
            requests.add(request);
            try {
                manager.getCurrentLocation(provider, request, command -> main.post(command), this::onLocation);
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                onLocation(null);
            }
        }

        private void onLocation(Location location) {
            if (finished || signal.isCanceled()) return;
            Reading reading = usableReading(location);
            if (reading != null) {
                if (reading.point().accuracy() <= GOOD_NETWORK_FIX_ACCURACY_M
                        || !providers.contains(LocationManager.GPS_PROVIDER)) {
                    finish(new CaptureResult(reading));
                    return;
                }
                if (bestCoarse == null || reading.point().accuracy() < bestCoarse.point().accuracy()) {
                    bestCoarse = reading;
                }
            }
            if (--remaining == 0) {
                if (bestCoarse != null) finish(new CaptureResult(bestCoarse));
                else noFix();
            }
        }

        private void noFix() {
            if (bestCoarse != null) {
                finish(new CaptureResult(bestCoarse));
                return;
            }
            Failure failure = manager.isLocationEnabled() ? Failure.NO_FIX : Failure.LOCATION_DISABLED;
            finish(new CaptureResult(failure));
        }

        private void finish(CaptureResult outcome) {
            if (finished) return;
            finished = true;
            main.removeCallbacks(timeout);
            main.removeCallbacks(startGps);
            signal.setOnCancelListener(null);
            for (CancellationSignal request : requests) request.cancel();
            if (outcome != null && !signal.isCanceled()) result.accept(outcome);
        }
    }

    private static Reading usableReading(Location location) {
        return usableReadingWithMaxAge(location, CAPTURE_MAX_AGE_MS);
    }

    private static Reading usableReadingWithMaxAge(Location location, long maxAgeMs) {
        if (location == null || !location.hasAccuracy()) return null;
        long observedAt = location.getElapsedRealtimeNanos() / 1_000_000L;
        long age = SystemClock.elapsedRealtime() - observedAt;
        if (age < 0 || age > maxAgeMs) return null;
        GalaxyUnlockProfiles.Point point = new GalaxyUnlockProfiles.Point(location.getLatitude(),
                location.getLongitude(), location.getAccuracy());
        return point.usable() ? new Reading(point, observedAt) : null;
    }
}
