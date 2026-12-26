package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Passively tracks vehicle charging-gun plug-in events per vehicle so Car Ledger can automatically
 * pre-fill the plug-in starting battery percentage (and post-charge ending percentage when available)
 * the next time the owner records a {@link LedgerEntry.Category#CHARGE} bill.
 *
 * <p>Stored in its own dedicated {@code ledger_plug_sessions} preferences file so transient runtime
 * telemetry never pollutes cross-device configuration backups ({@link AppConfigBackup}).
 */
final class LedgerChargeSessionTracker {
    static final String PREFS_NAME = "ledger_plug_sessions";
    static final long PRE_PLUG_LOOKBACK_MS = 3L * 3600_000L;
    static final long PLUG_FLICKER_RESUME_MS = 5L * 60_000L;
    static final long LIVE_POST_UNPLUG_GRACE_MS = 2L * 3600_000L;
    static final long MAX_PREFILL_AGE_MS = 48L * 3600_000L;

    private static final String KEY_STATE_PREFIX = "plugSession.v1.";
    private static final DateTimeFormatter HM_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter MD_HM_FORMAT = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.ROOT);

    record SessionSnapshot(
            int startPercent,
            Integer endPercent,
            long pluggedAtMs,
            long lastUpdatedAtMs,
            boolean currentlyPlugged,
            boolean consumed) {}

    record VehicleSessionState(
            Integer lastUnpluggedPercent,
            long lastUnpluggedAtMs,
            SessionSnapshot session, boolean disconnected) {
        VehicleSessionState(Integer pct, long at, SessionSnapshot session) { this(pct, at, session, false); }
        static final VehicleSessionState EMPTY = new VehicleSessionState(null, 0L, null);
    }

    record PrefillSuggestion(
            int startPercent,
            Integer endPercent,
            long pluggedAtMs,
            String bannerText) {}

    private LedgerChargeSessionTracker() {}

    static String resolveScope(String activeVehicleId, String brandId) {
        String veh = LedgerPricing.normalizeVehicleScope(activeVehicleId);
        if (!veh.isEmpty()) {
            return "veh_" + veh;
        }
        String brand = LedgerPricing.normalizeVehicleScope(brandId);
        if (!brand.isEmpty()) {
            return "brand_" + brand;
        }
        return "default";
    }

    static boolean indicatesPlugOrCharging(boolean widgetPlugged, String motion) {
        if (motion != null) {
            String status = motion.trim();
            if (status.contains("未插枪")
                    || status.contains("已拔枪")
                    || status.contains("充电中断")
                    || status.contains("未充电")) {
                return false;
            }
            if (VehiclePlugState.indicatesPlug(status)) {
                return true;
            }
            for (String part : status.split("\\s*·\\s*")) {
                if (part.contains("已插枪")
                        || part.contains("充电枪已")
                        || part.contains("预约充电")
                        || part.contains("定时充电")
                        || part.contains("等待充电")
                        || part.contains("待充电")
                        || part.contains("交流充电")
                        || part.contains("直流充电")
                        || part.contains("超充中")
                        || part.contains("补能中")) {
                    return true;
                }
            }
        }
        return widgetPlugged;
    }

    static VehicleSessionState evaluateObservation(
            VehicleSessionState previous,
            VehicleStatus reading,
            boolean widgetPlugged,
            long nowWallMs) {
        VehicleSessionState prev = previous == null ? VehicleSessionState.EMPTY : previous;
        if (reading == null || reading.updatedAt() <= 0L || reading.electricPercent() == null) {
            return prev;
        }
        int soc = reading.electricPercent();
        if (soc < 0 || soc > 100) {
            return prev;
        }
        long safeNow = reading.updatedAt();
        if (nowWallMs > 0 && (safeNow > nowWallMs || nowWallMs - safeNow > MAX_PREFILL_AGE_MS)) return prev;
        long latest = Math.max(prev.lastUnpluggedAtMs(), prev.session() == null ? 0L : prev.session().lastUpdatedAtMs());
        if (safeNow < latest) return prev;
        boolean plugged = indicatesPlugOrCharging(widgetPlugged, reading.motion());
        SessionSnapshot s = prev.session();

        if (plugged) {
            if (s != null && s.currentlyPlugged() && safeNow - s.lastUpdatedAtMs() <= MAX_PREFILL_AGE_MS
                    && (s.endPercent() == null || soc >= s.endPercent() - 2)) {
                if (s.consumed()) {
                    return new VehicleSessionState(prev.lastUnpluggedPercent(), prev.lastUnpluggedAtMs(),
                            new SessionSnapshot(s.startPercent(), s.endPercent(), s.pluggedAtMs(), safeNow, true, true));
                }
                int nextStart = Math.min(s.startPercent(), soc);
                Integer nextEnd = s.endPercent();
                if (soc > nextStart) {
                    nextEnd = nextEnd == null ? soc : Math.max(nextEnd, soc);
                }
                return new VehicleSessionState(
                        prev.lastUnpluggedPercent(),
                        prev.lastUnpluggedAtMs(),
                        new SessionSnapshot(nextStart, nextEnd, s.pluggedAtMs(), safeNow, true, false));
            }

            boolean resumeFlicker = s != null
                    && !prev.disconnected()
                    && (s.endPercent() == null || soc >= s.endPercent() - 2)
                    && !s.consumed()
                    && !s.currentlyPlugged()
                    && safeNow >= s.lastUpdatedAtMs()
                    && (safeNow - s.lastUpdatedAtMs()) <= PLUG_FLICKER_RESUME_MS
                    && soc >= s.startPercent();
            if (resumeFlicker) {
                Integer nextEnd = s.endPercent();
                if (soc > s.startPercent()) {
                    nextEnd = nextEnd == null ? soc : Math.max(nextEnd, soc);
                }
                return new VehicleSessionState(
                        prev.lastUnpluggedPercent(),
                        prev.lastUnpluggedAtMs(),
                        new SessionSnapshot(s.startPercent(), nextEnd, s.pluggedAtMs(), safeNow, true, false));
            }

            int startSoc = soc;
            if (prev.lastUnpluggedPercent() != null
                    && prev.lastUnpluggedAtMs() > 0L
                    && safeNow >= prev.lastUnpluggedAtMs()
                    && (safeNow - prev.lastUnpluggedAtMs()) <= PRE_PLUG_LOOKBACK_MS
                    && prev.lastUnpluggedPercent() <= soc
                    && (soc - prev.lastUnpluggedPercent()) <= 85) {
                startSoc = prev.lastUnpluggedPercent();
            }
            Integer initialEnd = soc > startSoc ? soc : null;
            return new VehicleSessionState(
                    prev.lastUnpluggedPercent(),
                    prev.lastUnpluggedAtMs(),
                    new SessionSnapshot(startSoc, initialEnd, safeNow, safeNow, true, false));
        }

        // Unplugged / normal parked or driving state
        SessionSnapshot updatedSession = s;
        if (s != null && s.currentlyPlugged()) {
            Integer finalEnd = s.endPercent();
            if (soc > s.startPercent()) {
                finalEnd = finalEnd == null ? soc : Math.max(finalEnd, soc);
            }
            updatedSession = new SessionSnapshot(
                    s.startPercent(),
                    finalEnd,
                    s.pluggedAtMs(),
                    safeNow,
                    false,
                    s.consumed());
        }
        // Only an ambiguous carousel page may resume a recent session. A definite unplug ends it.
        boolean disconnected = prev.disconnected() || !indicatesPlugOrCharging(true, reading.motion());
        return new VehicleSessionState(soc, safeNow, updatedSession, disconnected);
    }

    static PrefillSuggestion resolvePrefill(
            VehicleSessionState state,
            VehicleStatus liveReading,
            long nowWallMs,
            ZoneId zone) {
        if (state == null || state.session() == null) {
            return null;
        }
        SessionSnapshot s = state.session();
        if (s.consumed()) {
            return null;
        }
        long anchorMs = Math.max(s.pluggedAtMs(), s.lastUpdatedAtMs());
        if (anchorMs <= 0L || (nowWallMs > 0L && (anchorMs > nowWallMs || nowWallMs - anchorMs > MAX_PREFILL_AGE_MS))) {
            return null;
        }
        int startPct = s.startPercent();
        Integer endPct = s.endPercent();

        if (liveReading != null && liveReading.updatedAt() >= anchorMs && liveReading.updatedAt() <= nowWallMs
                && liveReading.electricPercent() != null) {
            int liveSoc = liveReading.electricPercent();
            if (liveSoc >= 0 && liveSoc <= 100 && liveSoc > startPct) {
                if (s.currentlyPlugged()) {
                    endPct = endPct == null ? liveSoc : Math.max(endPct, liveSoc);
                } else if (endPct == null
                        && s.lastUpdatedAtMs() > 0L
                        && nowWallMs >= s.lastUpdatedAtMs()
                        && (nowWallMs - s.lastUpdatedAtMs()) <= LIVE_POST_UNPLUG_GRACE_MS) {
                    endPct = liveSoc;
                }
            }
        }
        if (endPct != null && endPct <= startPct) {
            endPct = null;
        }

        ZoneId safeZone = zone == null ? ZoneId.systemDefault() : zone;
        String timeText = formatPlugTime(s.pluggedAtMs(), nowWallMs, safeZone);
        String banner = endPct != null
                ? ("已自动带入 " + timeText + " 插枪电量 " + startPct + "% 至 " + endPct + "%")
                : ("已自动带入 " + timeText + " 插枪起始电量 " + startPct + "%");
        return new PrefillSuggestion(startPct, endPct, s.pluggedAtMs(), banner);
    }

    private static String formatPlugTime(long pluggedAtMs, long nowWallMs, ZoneId zone) {
        if (pluggedAtMs <= 0L) {
            return "近期";
        }
        ZonedDateTime plugTime = Instant.ofEpochMilli(pluggedAtMs).atZone(zone);
        LocalDate today = nowWallMs > 0L
                ? Instant.ofEpochMilli(nowWallMs).atZone(zone).toLocalDate()
                : LocalDate.now(zone);
        LocalDate plugDate = plugTime.toLocalDate();
        if (plugDate.equals(today)) {
            return plugTime.format(HM_FORMAT);
        }
        if (plugDate.equals(today.minusDays(1))) {
            return "昨天 " + plugTime.format(HM_FORMAT);
        }
        return plugTime.format(MD_HM_FORMAT);
    }

    static String encodeState(VehicleSessionState state) {
        if (state == null) return "";
        try {
            JSONObject root = new JSONObject();
            root.put("disconnected", state.disconnected());
            if (state.lastUnpluggedPercent() != null) {
                root.put("unpluggedPct", state.lastUnpluggedPercent());
                root.put("unpluggedAt", state.lastUnpluggedAtMs());
            }
            SessionSnapshot s = state.session();
            if (s != null) {
                JSONObject sj = new JSONObject()
                        .put("startPct", s.startPercent())
                        .put("pluggedAt", s.pluggedAtMs())
                        .put("updatedAt", s.lastUpdatedAtMs())
                        .put("plugged", s.currentlyPlugged())
                        .put("consumed", s.consumed());
                if (s.endPercent() != null) {
                    sj.put("endPct", s.endPercent());
                }
                root.put("session", sj);
            }
            return root.toString();
        } catch (JSONException unexpected) {
            return "";
        }
    }

    static VehicleSessionState decodeState(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            return VehicleSessionState.EMPTY;
        }
        try {
            JSONObject root = new JSONObject(rawJson);
            Integer unpluggedPct = root.has("unpluggedPct") ? root.optInt("unpluggedPct", -1) : null;
            if (unpluggedPct != null && (unpluggedPct < 0 || unpluggedPct > 100)) {
                unpluggedPct = null;
            }
            long unpluggedAt = root.optLong("unpluggedAt", 0L);

            SessionSnapshot snap = null;
            JSONObject sj = root.optJSONObject("session");
            if (sj != null && sj.has("startPct")) {
                int startPct = sj.optInt("startPct", -1);
                if (startPct >= 0 && startPct <= 100) {
                    Integer endPct = sj.has("endPct") ? sj.optInt("endPct", -1) : null;
                    if (endPct != null && (endPct < 0 || endPct > 100)) {
                        endPct = null;
                    }
                    snap = new SessionSnapshot(
                            startPct,
                            endPct,
                            sj.optLong("pluggedAt", 0L),
                            sj.optLong("updatedAt", 0L),
                            sj.optBoolean("plugged", false),
                            sj.optBoolean("consumed", false));
                }
            }
            return new VehicleSessionState(unpluggedPct, unpluggedAt, snap, root.optBoolean("disconnected", false));
        } catch (JSONException corrupt) {
            return VehicleSessionState.EMPTY;
        }
    }

    static void observeFromApp(GarageApp app, VehicleStatus reading, boolean widgetPlugged, long nowWallMs) {
        if (app == null || reading == null || reading.updatedAt() <= 0L) {
            return;
        }
        String brandId = app.brand == null ? "" : app.brand.id;
        String scope = resolveScope(app.activeVehicleId(), brandId);
        SharedPreferences prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String key = KEY_STATE_PREFIX + scope;
        VehicleSessionState prev = decodeState(prefs.getString(key, ""));
        VehicleSessionState next = evaluateObservation(prev, reading, widgetPlugged, nowWallMs);
        if (!next.equals(prev)) {
            prefs.edit().putString(key, encodeState(next)).apply();
        }
    }

    static PrefillSuggestion readSuggestion(
            Context context,
            String scope,
            VehicleStatus liveReading,
            long nowWallMs) {
        if (context == null) return null;
        String safeScope = (scope == null || scope.isEmpty()) ? "default" : scope;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        VehicleSessionState state = decodeState(prefs.getString(KEY_STATE_PREFIX + safeScope, ""));
        return resolvePrefill(state, liveReading, nowWallMs, ZoneId.systemDefault());
    }

    static boolean matchesSuggestion(SessionSnapshot session, long expectedStart) {
        return session != null && !session.consumed() && expectedStart > 0 && session.pluggedAtMs() == expectedStart;
    }

    static void markConsumed(Context context, String scope, long expectedStart) {
        if (context == null) return;
        String safeScope = (scope == null || scope.isEmpty()) ? "default" : scope;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String key = KEY_STATE_PREFIX + safeScope;
        VehicleSessionState state = decodeState(prefs.getString(key, ""));
        SessionSnapshot s = state.session();
        if (!matchesSuggestion(s, expectedStart)) {
            return;
        }
        VehicleSessionState consumedState = new VehicleSessionState(
                state.lastUnpluggedPercent(),
                state.lastUnpluggedAtMs(),
                new SessionSnapshot(
                        s.startPercent(),
                        s.endPercent(),
                        s.pluggedAtMs(),
                        s.lastUpdatedAtMs(),
                        s.currentlyPlugged(),
                        true));
        prefs.edit().putString(key, encodeState(consumedState)).apply();
    }
}
