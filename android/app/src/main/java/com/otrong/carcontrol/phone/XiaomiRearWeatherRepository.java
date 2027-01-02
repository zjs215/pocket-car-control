package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.icu.util.ChineseCalendar;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Handler;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Zero-permission-popup weather &amp; ICU Chinese lunar calendar repository for Xiaomi 17 Pro /
 * 18 Pro rear-screen cards.
 *
 * <p>Data acquisition tiers:
 * <ol>
 *   <li><b>Tier 1 (Zero-network local provider)</b>: Queries Xiaomi's official system weather
 *       provider ({@code content://weather/actualWeatherData/1} exposed by {@code com.miui.weather2});</li>
 *   <li><b>Tier 2 (Zero-popup passive fallback)</b>: When Xiaomi Weather has no active city row and
 *       the user has already granted coarse/fine location to Pocket Car Control, reads passive
 *       {@link LocationManager#getLastKnownLocation(String)} (never spinning up GPS hardware and
 *       never prompting for runtime permissions), rounds coordinates to 2 decimal places (~1.1 km
 *       district granularity, never persisted), and refreshes current weather from Open-Meteo on a
 *       45-minute TTL;</li>
 *   <li><b>Tier 3 (Graceful offline cache)</b>: Retains the last valid snapshot up to 6 hours or
 *       falls back cleanly to single-line date + weekday display.</li>
 * </ol>
 */
final class XiaomiRearWeatherRepository {

    private static final int HTTP_CONNECT_TIMEOUT_MS = 3_500;
    private static final int HTTP_READ_TIMEOUT_MS = 3_500;
    private static final int MAX_JSON_RESPONSE_BYTES = 16 * 1024;
    private static final long MIUI_PROVIDER_MIN_PROBE_INTERVAL_MS = 60_000L;
    private static final String HTTP_USER_AGENT =
            "PocketCarControl/1.1 (Android; XiaomiRearCockpit)";

    private final Context appContext;
    private final SharedPreferences rearPrefs;
    private final Handler mainHandler;
    private final Runnable onEnvironmentUpdated;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pcc-rear-weather");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean refreshInFlight = new AtomicBoolean(false);

    private volatile XiaomiRearEnvironmentModel.WeatherSnapshot cachedWeather;
    private volatile long lastMiuiProbeEpochMs;
    private volatile long lastHttpAttemptEpochMs;

    private LocalDate cachedLunarGregorianDate;
    private String cachedLunarText = "";

    XiaomiRearWeatherRepository(
            Context context,
            SharedPreferences rearPrefs,
            Handler mainHandler,
            Runnable onEnvironmentUpdated) {
        this.appContext = context.getApplicationContext();
        this.rearPrefs = rearPrefs;
        this.mainHandler = mainHandler;
        this.onEnvironmentUpdated = onEnvironmentUpdated == null ? () -> {} : onEnvironmentUpdated;
        this.cachedWeather = XiaomiRearEnvironmentModel.loadCachedWeather(rearPrefs);
    }

    XiaomiRearEnvironmentModel.EnvironmentDisplaySpec currentDisplaySpec(
            XiaomiRearEnvironmentModel.EnvironmentOptions options,
            PhoneCockpitCard.Model cockpitModel) {
        XiaomiRearEnvironmentModel.EnvironmentOptions safeOpts = options == null
                ? XiaomiRearEnvironmentModel.loadOptions(rearPrefs)
                : options;
        if (!safeOpts.mode().isEnabled()) {
            return XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN;
        }
        LocalDate today = LocalDate.now();
        String lunar = safeOpts.showLunar() ? resolveLunarMonthDay(today) : "";
        long nowMs = System.currentTimeMillis();

        if (safeOpts.mode().includesWeather()) {
            maybeRefreshWeatherNonBlocking(nowMs, false);
        }

        return XiaomiRearEnvironmentModel.resolveDisplaySpec(
                safeOpts,
                today,
                lunar,
                cachedWeather,
                nowMs,
                cockpitModel);
    }

    void triggerImmediateRefreshIfEnabled() {
        XiaomiRearEnvironmentModel.EnvironmentOptions opts =
                XiaomiRearEnvironmentModel.loadOptions(rearPrefs);
        if (opts.mode().includesWeather()) {
            maybeRefreshWeatherNonBlocking(System.currentTimeMillis(), true);
        }
    }

    synchronized String resolveLunarMonthDay(LocalDate date) {
        if (date == null) return "";
        if (date.equals(cachedLunarGregorianDate)) {
            return cachedLunarText;
        }
        String resolved = computeIcuLunarMonthDay(date);
        cachedLunarGregorianDate = date;
        cachedLunarText = resolved;
        return resolved;
    }

    static String computeIcuLunarMonthDay(LocalDate date) {
        if (date == null) return "";
        try {
            GregorianCalendar greg = new GregorianCalendar(
                    date.getYear(),
                    date.getMonthValue() - 1,
                    date.getDayOfMonth(),
                    12,
                    0,
                    0);
            ChineseCalendar cc = new ChineseCalendar(greg.getTime());
            int month = cc.get(ChineseCalendar.MONTH);
            boolean leap = cc.get(ChineseCalendar.IS_LEAP_MONTH) == 1;
            int day = cc.get(Calendar.DAY_OF_MONTH);
            return XiaomiRearEnvironmentModel.formatLunarMonthDay(month, leap, day);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void maybeRefreshWeatherNonBlocking(long nowMs, boolean forceProbe) {
        XiaomiRearEnvironmentModel.WeatherSnapshot current = this.cachedWeather;
        boolean fresh = current != null && current.isFreshAt(nowMs);
        boolean shouldProbeMiui = forceProbe
                || !fresh
                || (nowMs - lastMiuiProbeEpochMs >= 10L * 60_000L);
        if (!forceProbe && !shouldProbeMiui) {
            return;
        }
        if (!forceProbe && (nowMs - lastMiuiProbeEpochMs < MIUI_PROVIDER_MIN_PROBE_INTERVAL_MS) && fresh) {
            return;
        }
        if (!refreshInFlight.compareAndSet(false, true)) {
            return;
        }
        ioExecutor.execute(() -> {
            try {
                long ts = System.currentTimeMillis();
                lastMiuiProbeEpochMs = ts;
                XiaomiRearEnvironmentModel.WeatherSnapshot miuiSnap = queryMiuiSystemWeatherProvider(ts);
                if (miuiSnap != null && miuiSnap.isValid()) {
                    applyUpdatedSnapshot(miuiSnap);
                    return;
                }

                XiaomiRearEnvironmentModel.WeatherSnapshot latest = this.cachedWeather;
                if (latest != null && latest.isFreshAt(ts)) {
                    return;
                }
                if (!forceProbe && lastHttpAttemptEpochMs > 0L
                        && (ts - lastHttpAttemptEpochMs) < XiaomiRearEnvironmentModel.WEATHER_HTTP_RETRY_COOLDOWN_MS) {
                    return;
                }
                double[] latLon = resolvePassiveCoarseCoordinates();
                if (latLon == null) {
                    return;
                }
                lastHttpAttemptEpochMs = ts;
                XiaomiRearEnvironmentModel.WeatherSnapshot meteoSnap =
                        fetchOpenMeteoSnapshot(latLon[0], latLon[1], System.currentTimeMillis());
                if (meteoSnap != null && meteoSnap.isValid()) {
                    applyUpdatedSnapshot(meteoSnap);
                }
            } finally {
                refreshInFlight.set(false);
            }
        });
    }

    private void applyUpdatedSnapshot(XiaomiRearEnvironmentModel.WeatherSnapshot next) {
        XiaomiRearEnvironmentModel.WeatherSnapshot prev = this.cachedWeather;
        this.cachedWeather = next;
        XiaomiRearEnvironmentModel.saveCachedWeather(rearPrefs, next);
        if (!XiaomiRearEnvironmentModel.isSameSubstantiveWeather(prev, next)) {
            mainHandler.post(onEnvironmentUpdated);
        }
    }

    private XiaomiRearEnvironmentModel.WeatherSnapshot queryMiuiSystemWeatherProvider(long nowMs) {
        try {
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver == null) return null;
            Uri uri = Uri.parse(XiaomiRearEnvironmentModel.MIUI_WEATHER_CONTENT_URI);
            try (Cursor cursor = resolver.query(uri, null, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) {
                    return null;
                }
                String desc = readCursorString(cursor, "description");
                String temp = readCursorString(cursor, "temperature");
                String city = readCursorString(cursor, "city_name");
                int weatherType = readCursorInt(cursor, "weather_type", -1);
                return XiaomiRearEnvironmentModel.parseMiuiWeatherRow(
                        desc, temp, weatherType, city, nowMs);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readCursorString(Cursor cursor, String columnName) {
        int idx = cursor.getColumnIndex(columnName);
        if (idx < 0 || cursor.isNull(idx)) return "";
        try {
            String v = cursor.getString(idx);
            return v == null ? "" : v.trim();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static int readCursorInt(Cursor cursor, String columnName, int fallback) {
        int idx = cursor.getColumnIndex(columnName);
        if (idx < 0 || cursor.isNull(idx)) return fallback;
        try {
            return cursor.getInt(idx);
        } catch (RuntimeException ignored) {
            try {
                String raw = cursor.getString(idx);
                return raw == null ? fallback : Integer.parseInt(raw.trim());
            } catch (RuntimeException ignoredParse) {
                return fallback;
            }
        }
    }

    @SuppressLint("MissingPermission")
    private double[] resolvePassiveCoarseCoordinates() {
        try {
            boolean hasCoarse = appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            boolean hasFine = appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            if (!hasCoarse && !hasFine) {
                return null;
            }
            LocationManager lm = appContext.getSystemService(LocationManager.class);
            if (lm == null) return null;

            Location best = null;
            String[] providers = hasFine
                    ? new String[]{LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}
                    : new String[]{LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER};
            for (String provider : providers) {
                try {
                    Location candidate = lm.getLastKnownLocation(provider);
                    if (candidate == null) continue;
                    double lat = candidate.getLatitude();
                    double lon = candidate.getLongitude();
                    if (Double.isNaN(lat) || Double.isNaN(lon)
                            || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
                        continue;
                    }
                    if (best == null || candidate.getTime() > best.getTime()) {
                        best = candidate;
                    }
                } catch (Throwable ignoredProvider) {
                }
            }
            if (best == null) return null;
            // Round to 2 decimal places (~1.1 km district granularity) for privacy minimization.
            double roundedLat = Math.round(best.getLatitude() * 100.0) / 100.0;
            double roundedLon = Math.round(best.getLongitude() * 100.0) / 100.0;
            return new double[]{roundedLat, roundedLon};
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static XiaomiRearEnvironmentModel.WeatherSnapshot fetchOpenMeteoSnapshot(
            double roundedLat,
            double roundedLon,
            long nowMs) {
        HttpURLConnection conn = null;
        try {
            String urlStr = String.format(
                    Locale.US,
                    "%s?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code&timezone=auto",
                    XiaomiRearEnvironmentModel.OPEN_METEO_FORECAST_ENDPOINT,
                    roundedLat,
                    roundedLon);
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", HTTP_USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
                byte[] buf = new byte[1024];
                int total = 0;
                int n;
                while ((n = in.read(buf)) >= 0) {
                    total += n;
                    if (total > MAX_JSON_RESPONSE_BYTES) {
                        return null;
                    }
                    out.write(buf, 0, n);
                }
                String json = new String(out.toByteArray(), StandardCharsets.UTF_8);
                return XiaomiRearEnvironmentModel.parseOpenMeteoCurrentJson(json, nowMs);
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
