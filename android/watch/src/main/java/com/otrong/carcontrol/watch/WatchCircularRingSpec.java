package com.otrong.carcontrol.watch;

import android.view.Display;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure JVM specification, wire-payload parser, cached-vehicle fallback, and Wear OS Always-On
 * Display (AOD) low-burn-in policy for circular outer-ring battery/fuel watchfaces.
 */
final class WatchCircularRingSpec {
    static final int LOW_ELECTRIC_PERCENT_THRESHOLD = 20;
    static final int LOW_FUEL_PERCENT_THRESHOLD = 15;
    static final int LOW_COMBINED_RANGE_KM_THRESHOLD = 80;
    static final int LOW_TWO_WHEEL_RANGE_KM_THRESHOLD = 15;
    static final int MAX_ORBITAL_DOCK_BUTTONS = 4;

    static final float ARC_270_START_DEG = 135f;
    static final float ARC_270_SWEEP_DEG = 270f;
    static final float DUAL_LEFT_START_DEG = 114f;
    static final float DUAL_LEFT_SWEEP_DEG = 132f;
    static final float DUAL_RIGHT_START_DEG = 66f;
    static final float DUAL_RIGHT_SWEEP_DEG = -132f;
    static final int TICKS_360_COUNT = 36;
    static final float AOD_STROKE_DP = 1.5f;

    private static final Pattern NON_CHARGING_DONE = Pattern.compile(
            "未充电|未插枪|已充满|充电完成|充电结束|补能完成");
    private static final Pattern CHARGING_ACTIVE = Pattern.compile(
            "充电中|快充|慢充|超充|正在充电|补能中|充电|已插枪");

    enum RingStyle {
        NONE("none"),
        ARC_270("arc_270"),
        DUAL_SPLIT("dual_split"),
        TICKS_360("ticks_360");

        final String id;

        RingStyle(String id) {
            this.id = id;
        }

        boolean isEnabled() {
            return this != NONE;
        }

        static RingStyle fromId(String raw) {
            if (raw == null) return NONE;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (RingStyle item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return NONE;
        }
    }

    enum RoundLayout {
        CLASSIC_STACK("classic_stack"),
        COCKPIT_CARD("cockpit_card"),
        CHRONO_NUMERAL("chrono_numeral"),
        ORBITAL_DOCK("orbital_dock");

        final String id;

        RoundLayout(String id) {
            this.id = id;
        }

        static RoundLayout fromId(String raw) {
            if (raw == null) return CLASSIC_STACK;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (RoundLayout item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return CLASSIC_STACK;
        }
    }

    enum RingChannel {
        EV("ev"),
        FUEL("fuel"),
        DUAL("dual");

        final String id;

        RingChannel(String id) {
            this.id = id;
        }

        static RingChannel fromId(String raw) {
            if (raw == null) return EV;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (RingChannel item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return EV;
        }
    }

    enum RingState {
        NORMAL("normal"),
        CHARGING("charging"),
        LOW("low");

        final String id;

        RingState(String id) {
            this.id = id;
        }

        static RingState fromId(String raw) {
            if (raw == null) return NORMAL;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (RingState item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return NORMAL;
        }
    }

    record CachedPercentages(
            RingChannel channel,
            int primaryPct,
            int secondaryPct,
            RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            boolean primaryEstimated,
            boolean secondaryEstimated) {
        CachedPercentages(
                RingChannel channel,
                int primaryPct,
                int secondaryPct,
                RingState state,
                boolean primaryLow,
                boolean secondaryLow) {
            this(channel, primaryPct, secondaryPct, state, primaryLow, secondaryLow, false, false);
        }
    }

    record Spec(
            boolean enabled,
            RingStyle style,
            RoundLayout roundLayout,
            RingChannel channel,
            int primaryPct,
            int secondaryPct,
            RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            String bottomBadgeText) {

        static final Spec DISABLED = new Spec(
                false, RingStyle.NONE, RoundLayout.CLASSIC_STACK, RingChannel.EV,
                0, -1, RingState.NORMAL, false, false, "");

        boolean hasSecondary() {
            return channel == RingChannel.DUAL && secondaryPct >= 0;
        }

        boolean isOrbitalDock() {
            return roundLayout == RoundLayout.ORBITAL_DOCK;
        }

        CachedPercentages toCachedPercentages() {
            return new CachedPercentages(channel, primaryPct, secondaryPct, state, primaryLow, secondaryLow);
        }
    }

    record RingColors(
            int primaryColor,
            int secondaryColor,
            int trackColor,
            float strokeWidthPx,
            boolean showGlowAndBadge) {}

    private WatchCircularRingSpec() {}

    static boolean isAmbientDisplayState(int displayState) {
        return displayState == Display.STATE_DOZE
                || displayState == Display.STATE_DOZE_SUSPEND
                || displayState == Display.STATE_OFF;
    }

    static Spec resolve(
            boolean roundScreen,
            JSONObject dial,
            JSONObject vehicle,
            boolean twoWheel,
            CachedPercentages cachedFallback) {
        if (!roundScreen || dial == null) {
            return Spec.DISABLED;
        }
        RingStyle style = RingStyle.fromId(dial.optString("ring", "none"));
        RoundLayout roundLayout = RoundLayout.fromId(dial.optString("roundLayout", "classic_stack"));
        if (!style.isEnabled() && roundLayout == RoundLayout.CLASSIC_STACK) {
            return Spec.DISABLED;
        }

        // 1. Prefer pre-computed wire ring telemetry emitted by phone WearDialConfig (PR #570)
        if (style.isEnabled() && dial.has("ringPct") && !dial.isNull("ringPct")) {
            RingChannel ch = twoWheel
                    ? RingChannel.EV
                    : RingChannel.fromId(dial.optString("ringCh", "ev"));
            int pPct = clampPercent(dial.optInt("ringPct", 0));
            int sPct = (!twoWheel && ch == RingChannel.DUAL && dial.has("ringSubPct") && !dial.isNull("ringSubPct"))
                    ? clampPercent(dial.optInt("ringSubPct", -1))
                    : -1;
            if (ch == RingChannel.DUAL && sPct < 0) {
                ch = RingChannel.EV;
            }
            RingState st = RingState.fromId(dial.optString("ringState", "normal"));
            boolean pLow = dial.optBoolean("ringLow", st == RingState.LOW || pPct < LOW_ELECTRIC_PERCENT_THRESHOLD);
            boolean sLow = ch == RingChannel.DUAL && dial.optBoolean("ringSubLow", sPct >= 0 && sPct < LOW_FUEL_PERCENT_THRESHOLD);
            boolean pEst = dial.optBoolean("ringEst", false);
            boolean sEst = ch == RingChannel.DUAL && dial.optBoolean("ringSubEst", false);
            String badge = buildBottomBadge(style, ch, pPct, sPct, st, pLow, sLow, roundLayout, twoWheel, pEst, sEst);
            return new Spec(true, style, roundLayout, ch, pPct, sPct, st, pLow, sLow, badge);
        }

        // 2. Fallback for live config push (where dial omits ringPct):
        // Prefer cached exact percentages over a stripped vehicle JSON that only retained totalKm (bars=false).
        boolean hasExplicitVehicleEnergy = vehicle != null && (readValidPercent(vehicle, "electricPercent") != null
                || (!twoWheel && readValidPercent(vehicle, "fuelPercent") != null)
                || readNonNegativeInt(vehicle, "electricKm") != null
                || (!twoWheel && readNonNegativeInt(vehicle, "fuelKm") != null));
        CachedPercentages derived = (cachedFallback != null && !hasExplicitVehicleEnergy)
                ? cachedFallback
                : deriveFromVehicleJson(dial, style, vehicle, twoWheel);
        if (derived == null) {
            derived = cachedFallback;
        }
        if (derived == null) {
            return new Spec(style.isEnabled(), style, roundLayout, RingChannel.EV,
                    0, -1, RingState.NORMAL, false, false, "");
        }

        RingChannel ch = derived.channel();
        int pPct = clampPercent(derived.primaryPct());
        int sPct = derived.secondaryPct() >= 0 ? clampPercent(derived.secondaryPct()) : -1;
        boolean pEst = derived.primaryEstimated();
        boolean sEst = derived.secondaryEstimated();
        if (!twoWheel && style == RingStyle.DUAL_SPLIT && sPct >= 0) {
            ch = RingChannel.DUAL;
        } else if (twoWheel || ch == RingChannel.DUAL && style != RingStyle.DUAL_SPLIT
                && !"dual_energy".equalsIgnoreCase(dial.optString("ringMetric", "auto"))) {
            ch = RingChannel.EV;
            sPct = -1;
            sEst = false;
        }
        String badge = style.isEnabled()
                ? buildBottomBadge(style, ch, pPct, sPct, derived.state(), derived.primaryLow(),
                        derived.secondaryLow(), roundLayout, twoWheel, pEst, sEst)
                : "";
        return new Spec(style.isEnabled(), style, roundLayout, ch, pPct, sPct,
                derived.state(), derived.primaryLow(), derived.secondaryLow(), badge);
    }

    static CachedPercentages deriveFromVehicleJson(
            JSONObject dial,
            RingStyle style,
            JSONObject vehicle,
            boolean twoWheel) {
        if (vehicle == null) return null;
        Integer totalKm = readNonNegativeInt(vehicle, "totalKm");
        Integer electricKm = readNonNegativeInt(vehicle, "electricKm");
        Integer fuelKm = twoWheel ? null : readNonNegativeInt(vehicle, "fuelKm");
        Integer electricPct = readValidPercent(vehicle, "electricPercent");
        Integer fuelPct = twoWheel ? null : readValidPercent(vehicle, "fuelPercent");
        String hero = dial == null ? "auto" : dial.optString("hero", "auto");
        String ringMetric = dial == null ? "auto" : dial.optString("ringMetric", "auto");

        if (!twoWheel && "fuel_km".equalsIgnoreCase(hero) && fuelKm == null && fuelPct == null) {
            fuelKm = totalKm != null ? totalKm : electricKm;
            fuelPct = electricPct;
            electricKm = null;
            electricPct = null;
        }
        if (electricPct == null && electricKm != null) {
            float ref = twoWheel ? 100f : 500f;
            electricPct = clampPercent(Math.round(electricKm * 100f / Math.max(electricKm, ref)));
        }
        if (!twoWheel && fuelPct == null && fuelKm != null) {
            fuelPct = clampPercent(Math.round(fuelKm * 100f / Math.max(fuelKm, 800f)));
        }
        if (electricPct == null && fuelPct == null && totalKm != null) {
            boolean asFuel = !twoWheel && ("fuel_km".equalsIgnoreCase(hero) || "fuel_pct".equalsIgnoreCase(ringMetric));
            float ref = twoWheel ? 100f : (asFuel ? 800f : 500f);
            int est = clampPercent(Math.round(totalKm * 100f / Math.max(totalKm, ref)));
            if (asFuel) fuelPct = est;
            else electricPct = est;
        }
        if (electricPct == null && fuelPct == null) {
            return null;
        }

        String motion = vehicle.optString("motion", "").trim();
        boolean charging = isChargingMotion(motion);
        boolean wantsDual = !twoWheel
                && (style == RingStyle.DUAL_SPLIT || "dual_energy".equalsIgnoreCase(ringMetric))
                && electricPct != null
                && fuelPct != null;
        Integer rawEvPct = readValidPercent(vehicle, "electricPercent");
        Integer rawFuelPct = twoWheel ? null : readValidPercent(vehicle, "fuelPercent");
        Integer rawFuelKm = twoWheel ? null : readNonNegativeInt(vehicle, "fuelKm");
        if (!twoWheel && "fuel_km".equalsIgnoreCase(hero) && rawFuelKm == null && rawFuelPct == null) {
            rawFuelPct = rawEvPct;
            rawEvPct = null;
        }
        if (wantsDual) {
            boolean evLow = electricPct < LOW_ELECTRIC_PERCENT_THRESHOLD;
            boolean fuelLow = fuelPct < LOW_FUEL_PERCENT_THRESHOLD;
            Integer combined = totalKm != null ? totalKm : (electricKm != null && fuelKm != null ? electricKm + fuelKm : null);
            boolean low = !charging && ((evLow && fuelLow)
                    || (combined != null && combined < LOW_COMBINED_RANGE_KM_THRESHOLD));
            return new CachedPercentages(
                    RingChannel.DUAL,
                    electricPct,
                    fuelPct,
                    charging ? RingState.CHARGING : (low ? RingState.LOW : RingState.NORMAL),
                    evLow,
                    fuelLow,
                    rawEvPct == null,
                    rawFuelPct == null);
        }

        boolean useFuel = !twoWheel && (("fuel_pct".equalsIgnoreCase(ringMetric) && fuelPct != null)
                || (electricPct == null && fuelPct != null)
                || ("auto".equalsIgnoreCase(ringMetric) && "fuel_km".equalsIgnoreCase(hero) && fuelPct != null));
        if (useFuel) {
            boolean low = fuelPct < LOW_FUEL_PERCENT_THRESHOLD;
            return new CachedPercentages(
                    RingChannel.FUEL,
                    fuelPct,
                    -1,
                    charging ? RingState.CHARGING : (low ? RingState.LOW : RingState.NORMAL),
                    low,
                    false,
                    rawFuelPct == null,
                    false);
        }

        int evVal = electricPct != null ? electricPct : fuelPct;
        int kmFloor = twoWheel ? LOW_TWO_WHEEL_RANGE_KM_THRESHOLD : 60;
        boolean evLow = evVal < LOW_ELECTRIC_PERCENT_THRESHOLD
                || (fuelPct == null && electricKm != null && electricKm < kmFloor);
        boolean evEst = rawEvPct == null && !(readNonNegativeInt(vehicle, "electricKm") == null && rawFuelPct != null);
        return new CachedPercentages(
                RingChannel.EV,
                evVal,
                -1,
                charging ? RingState.CHARGING : (evLow ? RingState.LOW : RingState.NORMAL),
                evLow,
                false,
                evEst,
                false);
    }

    static RingColors resolveColors(
            Spec spec,
            boolean daylightTheme,
            boolean ambientMode,
            float density,
            int diameterPx) {
        float safeDensity = density > 0f ? density : 2.0f;
        if (ambientMode) {
            boolean low = spec != null && (spec.state() == RingState.LOW || spec.primaryLow());
            int monoPrimary = low ? 0xB8F59E0B : 0xB8C8D8E6;
            int monoSecondary = (spec != null && spec.secondaryLow()) ? 0xB8F59E0B : 0x999FB4C9;
            float aodStrokePx = Math.max(1.5f, AOD_STROKE_DP * safeDensity);
            return new RingColors(monoPrimary, monoSecondary, 0x20FFFFFF, aodStrokePx, false);
        }

        boolean charging = spec != null && spec.state() == RingState.CHARGING;
        boolean pLow = spec != null && (spec.primaryLow() || spec.state() == RingState.LOW);
        boolean sLow = spec != null && spec.secondaryLow();
        boolean isFuel = spec != null && spec.channel() == RingChannel.FUEL;

        int primary;
        if (charging) {
            primary = daylightTheme ? 0xFF059669 : 0xFF10B981;
        } else if (pLow) {
            primary = (spec != null && spec.primaryPct() <= 8) ? 0xFFF97066 : 0xFFF59E0B;
        } else if (isFuel) {
            primary = daylightTheme ? 0xFF2563EB : 0xFF60A5FA;
        } else {
            primary = daylightTheme ? 0xFF0D9488 : 0xFF34D399;
        }

        int secondary;
        if (charging) {
            secondary = daylightTheme ? 0xFF0284C7 : 0xFF38BDF8;
        } else if (sLow) {
            secondary = 0xFFF59E0B;
        } else if (spec != null && spec.hasSecondary()) {
            secondary = daylightTheme ? 0xFF2563EB : 0xFF60A5FA;
        } else {
            secondary = primary;
        }

        int track = daylightTheme ? 0x331E293B : 0x4238506B;
        int safeDiam = diameterPx > 0 ? diameterPx : Math.round(233f * safeDensity);
        float activeStrokePx = Math.max(3f * safeDensity, safeDiam * 0.030f);
        return new RingColors(primary, secondary, track, activeStrokePx, true);
    }

    /**
     * Computes vertical upward arc offsets (in design-336 units) for 1..4 lower-arc orbital circular
     * buttons on Screen 1 so outer orbs curve upwards along the circular watch bezel.
     */
    static int[] orbitalButtonBottomLift336(int buttonCount) {
        return switch (Math.max(0, Math.min(MAX_ORBITAL_DOCK_BUTTONS, buttonCount))) {
            case 1 -> new int[]{0};
            case 2 -> new int[]{3, 3};
            case 3 -> new int[]{11, 0, 11};
            case 4 -> new int[]{18, 2, 2, 18};
            default -> new int[0];
        };
    }

    static int activeTickCount(int primaryPct) {
        int clamped = clampPercent(primaryPct);
        if (clamped <= 0) return 0;
        return Math.max(1, Math.round(TICKS_360_COUNT * (clamped / 100f)));
    }

    static boolean isChargingMotion(String motion) {
        if (motion == null) return false;
        String cleaned = NON_CHARGING_DONE.matcher(motion.trim()).replaceAll("");
        return !cleaned.isEmpty() && CHARGING_ACTIVE.matcher(cleaned).find();
    }

    private static String buildBottomBadge(
            RingStyle style,
            RingChannel channel,
            int primaryPct,
            int secondaryPct,
            RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            RoundLayout roundLayout,
            boolean twoWheel,
            boolean primaryEstimated,
            boolean secondaryEstimated) {
        if (roundLayout == RoundLayout.ORBITAL_DOCK || style == RingStyle.TICKS_360) {
            return "";
        }
        String prefix = state == RingState.CHARGING ? "⚡ " : (primaryLow ? "⚠ " : "");
        if (style == RingStyle.DUAL_SPLIT && channel == RingChannel.DUAL && secondaryPct >= 0) {
            if (!primaryEstimated && !secondaryEstimated) {
                return prefix + "电" + primaryPct + "% · 油" + secondaryPct + "%";
            }
            if (!primaryEstimated) {
                return prefix + "电" + primaryPct + "%";
            }
            if (!secondaryEstimated) {
                String fuelPrefix = secondaryLow ? "⚠ " : "";
                return fuelPrefix + "油" + secondaryPct + "%";
            }
            return "";
        }
        if (primaryEstimated) {
            return "";
        }
        if (!twoWheel && channel == RingChannel.FUEL) {
            return prefix + "油" + primaryPct + "%";
        }
        if (!twoWheel && style == RingStyle.DUAL_SPLIT) {
            return prefix + "电" + primaryPct + "%";
        }
        return prefix + primaryPct + "%";
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private static Integer readNonNegativeInt(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        int val = obj.optInt(key, -1);
        return val >= 0 ? val : null;
    }

    private static Integer readValidPercent(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        int val = obj.optInt(key, -1);
        return (val >= 0 && val <= 100) ? val : null;
    }
}
