package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;
import java.util.Set;

/**
 * Three-tier same-brand dual-vehicle anti-crossover identity model ({@code VehicleIdentityAnchor}).
 *
 * <p>Captures the bound vehicle's official model/plate text plus {@code px_} fixed-spec car image
 * pixel fingerprint (PR #251) at authorization time, and classifies runtime widget updates across
 * three protection tiers (applies uniformly to four-wheel cars and two-wheel electric vehicles):
 * <ol>
 *   <li>{@link Tier#INDEPENDENT_WIDGET}: {@code info.configure != null} (e.g. BYD per-widget car
 *       picker) — independent {@code appWidgetId}s remain live simultaneously with zero extra gate.</li>
 *   <li>{@link Tier#GLOBAL_FOLLOWER_DISTINCT}: {@code info.configure == null} and live model text
 *       or {@code px_} fingerprint differs from the bound anchor — freezes cache writes on the
 *       current vehicle (preserving its last authentic car artwork &amp; range) and circuit-breaks
 *       remote control buttons with an actionable switch prompt until the official App returns to
 *       the matching vehicle.</li>
 *   <li>{@link Tier#GLOBAL_FOLLOWER_IDENTICAL}: {@code info.configure == null} and multiple vehicles
 *       of the same brand share an identical anchor (same model &amp; color without distinct plate
 *       text) — marks as shared-focus twin vehicle, Withholds unconfirmed cache cross-writes and
 *       prompts a one-time post-switch confirmation guard ("确认已在官方 App 切换至该车 / 一键打开官方 App")
 *       before the first remote control dispatch after switching vehicles.</li>
 * </ol>
 */
record VehicleIdentityAnchor(
        String modelText,
        String pixelFingerprint,
        boolean systemConfigurable) {

    static final VehicleIdentityAnchor EMPTY = new VehicleIdentityAnchor("", "", false);

    enum Tier {
        /** Tier 1: Widget supports per-card vehicle configuration (info.configure != null). */
        INDEPENDENT_WIDGET,
        /** Tier 2: Global follower card (configure == null) with distinct model text or px_ fingerprint. */
        GLOBAL_FOLLOWER_DISTINCT,
        /** Tier 3: Global follower card (configure == null) with identical anchor across same-brand vehicles. */
        GLOBAL_FOLLOWER_IDENTICAL
    }

    enum VerdictKind {
        /** Reading & remote control match this vehicle and may proceed normally. */
        ALLOW,
        /** Tier 2 mismatch: official App is currently focused on another vehicle; freeze cache & fuse controls. */
        FREEZE_MISMATCHED_VEHICLE,
        /** Tier 3 unconfirmed switch: same-model/same-color global card requires one-time confirmation after switch. */
        REQUIRE_SWITCH_CONFIRMATION
    }

    record Evaluation(
            Tier tier,
            VerdictKind verdict,
            boolean allowCacheWrite,
            boolean allowRemoteControl,
            String userPrompt) {

        boolean isBlocked() {
            return verdict != VerdictKind.ALLOW;
        }
    }

    VehicleIdentityAnchor {
        modelText = normalizeModelText(modelText);
        pixelFingerprint = normalizePixelFingerprint(pixelFingerprint);
    }

    boolean isEmpty() {
        return modelText.isEmpty() && pixelFingerprint.isEmpty();
    }

    static String normalizeModelText(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (!PhoneCockpitCard.isUsableOfficialVehicleName(trimmed)) {
            return "";
        }
        return trimmed;
    }

    static String normalizePixelFingerprint(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        // Accept full signature ("ver:ts:px_xxxx" or "ver:px_xxxx") or raw token ("px_xxxx" / hash).
        int colon = trimmed.lastIndexOf(':');
        String token = colon >= 0 ? trimmed.substring(colon + 1).trim() : trimmed;
        return token;
    }

    static VehicleIdentityAnchor capture(
            String liveOfficialVehicleText,
            String livePixelFingerprint,
            boolean hasSystemConfigure) {
        return new VehicleIdentityAnchor(
                normalizeModelText(liveOfficialVehicleText),
                normalizePixelFingerprint(livePixelFingerprint),
                hasSystemConfigure);
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject()
                .put("modelText", modelText)
                .put("pixelFingerprint", pixelFingerprint)
                .put("systemConfigurable", systemConfigurable);
    }

    static VehicleIdentityAnchor fromJson(JSONObject json) {
        if (json == null) return EMPTY;
        return new VehicleIdentityAnchor(
                json.optString("modelText", ""),
                json.optString("pixelFingerprint", ""),
                json.optBoolean("systemConfigurable", false));
    }

    /**
     * Determines whether two anchors on the same brand without {@code configure} are indistinguishable
     * (Tier 3 same-model &amp; same-color global follower cards).
     */
    boolean sharesIdenticalFollowerIdentityWith(VehicleIdentityAnchor other) {
        if (other == null || this.systemConfigurable || other.systemConfigurable) {
            return false;
        }
        return Objects.equals(this.modelText, other.modelText)
                && Objects.equals(this.pixelFingerprint, other.pixelFingerprint);
    }

    /**
     * Evaluates the live widget observation against this vehicle's saved anchor.
     *
     * @param sameBrandVehicleCount          number of vehicles bound under the same {@code brandId}
     * @param hasIdenticalSiblingOnSameBrand true if another vehicle of the same brand has an identical follower anchor
     * @param liveOfficialVehicleText        currently scraped official vehicle model/plate text from the widget
     * @param livePixelFingerprint           currently extracted canonical {@code px_} car image fingerprint
     * @param liveCompatibleFingerprints     compatible pixel hashes for the current car image (if any)
     * @param hasSystemConfigure             whether the widget provider declares {@code info.configure != null}
     * @param switchConfirmedForSession      whether the user has confirmed official-App focus after switching to this Tier-3 vehicle
     * @param officialAppName                display name of the official App for actionable prompts
     */
    Evaluation evaluate(
            int sameBrandVehicleCount,
            boolean hasIdenticalSiblingOnSameBrand,
            String liveOfficialVehicleText,
            String livePixelFingerprint,
            Set<String> liveCompatibleFingerprints,
            boolean hasSystemConfigure,
            boolean switchConfirmedForSession,
            String officialAppName) {
        String appLabel = (officialAppName == null || officialAppName.isBlank()) ? "官方 App" : officialAppName.trim();

        // Tier 1: Per-widget independent car selection (info.configure != null).
        if (hasSystemConfigure || this.systemConfigurable) {
            return new Evaluation(
                    Tier.INDEPENDENT_WIDGET,
                    VerdictKind.ALLOW,
                    true,
                    true,
                    "");
        }

        String liveModel = normalizeModelText(liveOfficialVehicleText);
        String livePx = normalizePixelFingerprint(livePixelFingerprint);

        boolean modelMismatch = !this.modelText.isEmpty()
                && !liveModel.isEmpty()
                && !this.modelText.equals(liveModel);
        boolean pxMismatch = !this.pixelFingerprint.isEmpty()
                && !livePx.isEmpty()
                && !matchesFingerprint(this.pixelFingerprint, livePx, liveCompatibleFingerprints);

        // Tier 2: Global follower card where live widget telemetry clearly belongs to another vehicle
        // (different model/plate text or different px_ car artwork).
        if (modelMismatch || pxMismatch) {
            return new Evaluation(
                    Tier.GLOBAL_FOLLOWER_DISTINCT,
                    VerdictKind.FREEZE_MISMATCHED_VEHICLE,
                    false,
                    false,
                    appLabel + "当前停留在另一辆车，点击前往切换");
        }

        // Tier 3: Global follower card with >= 2 same-brand vehicles sharing an identical anchor (same model & color).
        if (sameBrandVehicleCount >= 2 && (hasIdenticalSiblingOnSameBrand || this.isEmpty())) {
            if (!switchConfirmedForSession) {
                return new Evaluation(
                        Tier.GLOBAL_FOLLOWER_IDENTICAL,
                        VerdictKind.REQUIRE_SWITCH_CONFIRMATION,
                        false,
                        false,
                        "确认已在" + appLabel + "切换至该车 / 一键打开" + appLabel);
            }
            return new Evaluation(
                    Tier.GLOBAL_FOLLOWER_IDENTICAL,
                    VerdictKind.ALLOW,
                    true,
                    true,
                    "");
        }

        return new Evaluation(
                Tier.GLOBAL_FOLLOWER_DISTINCT,
                VerdictKind.ALLOW,
                true,
                true,
                "");
    }

    private static boolean matchesFingerprint(
            String expectedPx,
            String livePx,
            Set<String> compatibleSet) {
        if (expectedPx.equals(livePx)) return true;
        return compatibleSet != null
                && compatibleSet.contains(expectedPx)
                && compatibleSet.contains(livePx);
    }
}
