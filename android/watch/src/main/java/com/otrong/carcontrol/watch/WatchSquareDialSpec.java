package com.otrong.carcontrol.watch;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Pure JVM specification, wire-payload parser, cached-vehicle fallback, and Wear OS Always-On
 * Display (AOD) low-burn-in policy for non-round (square / rectangular) watchfaces.
 */
final class WatchSquareDialSpec {
    static final int MAX_HUD_DOCK_BUTTONS = 4;
    static final float AOD_STROKE_DP = 1.5f;
    static final float CORNER_RADIUS_DP = 28f;

    enum SquareStyle {
        NONE("none"),
        SQUIRCLE_HALO("squircle_halo"),
        DUAL_RAIL("dual_rail");

        final String id;

        SquareStyle(String id) {
            this.id = id;
        }

        boolean isEnabled() {
            return this != NONE;
        }

        static SquareStyle fromId(String raw) {
            if (raw == null) return NONE;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (SquareStyle item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return NONE;
        }
    }

    enum SquareLayout {
        CLASSIC("classic"),
        BENTO_2X2("bento_2x2"),
        HUD_DOCK("hud_dock");

        final String id;

        SquareLayout(String id) {
            this.id = id;
        }

        static SquareLayout fromId(String raw) {
            if (raw == null) return CLASSIC;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (SquareLayout item : values()) {
                if (item.id.equals(clean)) return item;
            }
            return CLASSIC;
        }
    }

    record Spec(
            boolean enabled,
            boolean perimeterEnabled,
            SquareStyle style,
            SquareLayout squareLayout,
            WatchCircularRingSpec.RingChannel channel,
            int primaryPct,
            int secondaryPct,
            WatchCircularRingSpec.RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            String badgeText) {

        static final Spec DISABLED = new Spec(
                false, false, SquareStyle.NONE, SquareLayout.CLASSIC,
                WatchCircularRingSpec.RingChannel.EV, 0, -1,
                WatchCircularRingSpec.RingState.NORMAL, false, false, "");

        boolean hasSecondary() {
            return channel == WatchCircularRingSpec.RingChannel.DUAL && secondaryPct >= 0;
        }

        boolean isBentoLayout() {
            return squareLayout == SquareLayout.BENTO_2X2;
        }

        boolean isHudDock() {
            return squareLayout == SquareLayout.HUD_DOCK;
        }

        WatchCircularRingSpec.CachedPercentages toCachedPercentages() {
            return new WatchCircularRingSpec.CachedPercentages(
                    channel, primaryPct, secondaryPct, state, primaryLow, secondaryLow);
        }
    }

    record FrameColors(
            int primaryColor,
            int secondaryColor,
            int trackColor,
            float strokeWidthPx,
            float cornerRadiusPx,
            boolean showGlowAndBadge) {}

    private WatchSquareDialSpec() {}

    static Spec resolve(
            boolean roundScreen,
            boolean narrowScreen,
            JSONObject dial,
            JSONObject vehicle,
            boolean twoWheel,
            WatchCircularRingSpec.CachedPercentages cachedFallback) {
        if (roundScreen || narrowScreen || dial == null) {
            return Spec.DISABLED;
        }
        SquareStyle style = SquareStyle.fromId(dial.optString("sqStyle", "none"));
        SquareLayout layout = SquareLayout.fromId(dial.optString("sqLayout", "classic"));
        boolean perimeterOn = style.isEnabled();
        boolean anyEnabled = perimeterOn || layout != SquareLayout.CLASSIC;
        if (!anyEnabled) {
            return Spec.DISABLED;
        }

        if (perimeterOn && dial.has("ringPct") && !dial.isNull("ringPct")) {
            WatchCircularRingSpec.RingChannel ch = twoWheel
                    ? WatchCircularRingSpec.RingChannel.EV
                    : WatchCircularRingSpec.RingChannel.fromId(dial.optString("ringCh", "ev"));
            int pPct = clampPercent(dial.optInt("ringPct", 0));
            int sPct = (!twoWheel && ch == WatchCircularRingSpec.RingChannel.DUAL
                    && dial.has("ringSubPct") && !dial.isNull("ringSubPct"))
                    ? clampPercent(dial.optInt("ringSubPct", -1))
                    : -1;
            if (ch == WatchCircularRingSpec.RingChannel.DUAL && sPct < 0) {
                ch = WatchCircularRingSpec.RingChannel.EV;
            }
            WatchCircularRingSpec.RingState st = WatchCircularRingSpec.RingState.fromId(
                    dial.optString("ringState", "normal"));
            int lowFloor = ch == WatchCircularRingSpec.RingChannel.FUEL
                    ? WatchCircularRingSpec.LOW_FUEL_PERCENT_THRESHOLD
                    : WatchCircularRingSpec.LOW_ELECTRIC_PERCENT_THRESHOLD;
            boolean pLow = dial.optBoolean("ringLow", st == WatchCircularRingSpec.RingState.LOW || pPct < lowFloor);
            boolean sLow = ch == WatchCircularRingSpec.RingChannel.DUAL
                    && dial.optBoolean("ringSubLow", sPct >= 0 && sPct < WatchCircularRingSpec.LOW_FUEL_PERCENT_THRESHOLD);
            boolean pEst = dial.optBoolean("ringEst", false);
            boolean sEst = ch == WatchCircularRingSpec.RingChannel.DUAL && dial.optBoolean("ringSubEst", false);
            String badge = buildBadge(style, ch, pPct, sPct, st, pLow, sLow, layout, twoWheel, pEst, sEst);
            return new Spec(true, true, style, layout, ch, pPct, sPct, st, pLow, sLow, badge);
        }

        String rawMetric = dial.optString("ringMetric", "auto").trim().toLowerCase(Locale.ROOT);
        boolean explicitSingleMetric = "elec_pct".equals(rawMetric) || "fuel_pct".equals(rawMetric);
        WatchCircularRingSpec.RingStyle equivStyle = perimeterOn
                ? (explicitSingleMetric
                        ? WatchCircularRingSpec.RingStyle.ARC_270
                        : WatchCircularRingSpec.RingStyle.DUAL_SPLIT)
                : WatchCircularRingSpec.RingStyle.NONE;

        boolean hasExplicitVehicleEnergy = vehicle != null && (
                hasValidPercent(vehicle, "electricPercent")
                || (!twoWheel && hasValidPercent(vehicle, "fuelPercent"))
                || hasNonNegativeInt(vehicle, "electricKm")
                || (!twoWheel && hasNonNegativeInt(vehicle, "fuelKm")));
        WatchCircularRingSpec.CachedPercentages derived = (cachedFallback != null && !hasExplicitVehicleEnergy)
                ? cachedFallback
                : WatchCircularRingSpec.deriveFromVehicleJson(dial, equivStyle, vehicle, twoWheel);
        if (derived == null) {
            derived = cachedFallback;
        }
        if (derived == null) {
            return new Spec(true, perimeterOn, style, layout, WatchCircularRingSpec.RingChannel.EV,
                    0, -1, WatchCircularRingSpec.RingState.NORMAL, false, false, "");
        }

        WatchCircularRingSpec.RingChannel ch = derived.channel();
        int pPct = clampPercent(derived.primaryPct());
        int sPct = derived.secondaryPct() >= 0 ? clampPercent(derived.secondaryPct()) : -1;
        if (!twoWheel && perimeterOn && !explicitSingleMetric && sPct >= 0) {
            ch = WatchCircularRingSpec.RingChannel.DUAL;
        } else if (twoWheel || (ch == WatchCircularRingSpec.RingChannel.DUAL && explicitSingleMetric)) {
            ch = "fuel_pct".equals(rawMetric)
                    ? WatchCircularRingSpec.RingChannel.FUEL
                    : WatchCircularRingSpec.RingChannel.EV;
            sPct = -1;
        }
        boolean pEst = derived.primaryEstimated();
        boolean sEst = ch == WatchCircularRingSpec.RingChannel.DUAL && derived.secondaryEstimated();
        if (ch != derived.channel() && ch == WatchCircularRingSpec.RingChannel.FUEL && derived.channel() == WatchCircularRingSpec.RingChannel.DUAL) {
            pEst = derived.secondaryEstimated();
        }
        String badge = perimeterOn
                ? buildBadge(style, ch, pPct, sPct, derived.state(), derived.primaryLow(),
                        derived.secondaryLow(), layout, twoWheel, pEst, sEst)
                : "";
        return new Spec(true, perimeterOn, style, layout, ch, pPct, sPct,
                derived.state(), derived.primaryLow(), derived.secondaryLow(), badge);
    }

    static FrameColors resolveColors(
            Spec spec,
            boolean daylightTheme,
            boolean ambientMode,
            float density) {
        float safeDensity = density > 0f ? density : 2.0f;
        float cornerPx = CORNER_RADIUS_DP * safeDensity;
        if (ambientMode) {
            boolean low = spec != null && (spec.state() == WatchCircularRingSpec.RingState.LOW || spec.primaryLow());
            int monoPrimary = low ? 0xB8F59E0B : 0xB8C8D8E6;
            int monoSecondary = (spec != null && spec.secondaryLow()) ? 0xB8F59E0B : 0x999FB4C9;
            float aodStrokePx = Math.max(1.5f, AOD_STROKE_DP * safeDensity);
            return new FrameColors(monoPrimary, monoSecondary, 0x20FFFFFF, aodStrokePx, cornerPx, false);
        }

        boolean charging = spec != null && spec.state() == WatchCircularRingSpec.RingState.CHARGING;
        boolean pLow = spec != null && (spec.primaryLow() || spec.state() == WatchCircularRingSpec.RingState.LOW);
        boolean sLow = spec != null && spec.secondaryLow();
        boolean isFuel = spec != null && spec.channel() == WatchCircularRingSpec.RingChannel.FUEL;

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
        float activeStrokePx = Math.max(3f * safeDensity, 3.3f * safeDensity);
        return new FrameColors(primary, secondary, track, activeStrokePx, cornerPx, true);
    }

    private static String buildBadge(
            SquareStyle style,
            WatchCircularRingSpec.RingChannel channel,
            int primaryPct,
            int secondaryPct,
            WatchCircularRingSpec.RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            SquareLayout layout,
            boolean twoWheel,
            boolean primaryEstimated,
            boolean secondaryEstimated) {
        if (layout == SquareLayout.HUD_DOCK) {
            return "";
        }
        String prefix = state == WatchCircularRingSpec.RingState.CHARGING
                ? "⚡ "
                : (primaryLow ? "⚠ " : "");
        if (style.isEnabled()
                && channel == WatchCircularRingSpec.RingChannel.DUAL
                && secondaryPct >= 0) {
            if (!primaryEstimated && !secondaryEstimated) {
                return prefix + "电" + primaryPct + "% · 油" + secondaryPct + "%";
            }
            if (!primaryEstimated) {
                return prefix + "电" + primaryPct + "%";
            }
            if (!secondaryEstimated) {
                return (secondaryLow ? "⚠ " : "") + "油" + secondaryPct + "%";
            }
            return "";
        }
        if (primaryEstimated) {
            return "";
        }
        if (!twoWheel && channel == WatchCircularRingSpec.RingChannel.FUEL) {
            return prefix + "油" + primaryPct + "%";
        }
        return prefix + primaryPct + "%";
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private static boolean hasNonNegativeInt(JSONObject obj, String key) {
        return obj != null && obj.has(key) && !obj.isNull(key) && obj.optInt(key, -1) >= 0;
    }

    private static boolean hasValidPercent(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return false;
        int val = obj.optInt(key, -1);
        return val >= 0 && val <= 100;
    }
}
