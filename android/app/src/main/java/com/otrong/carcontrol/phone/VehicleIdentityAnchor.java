package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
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
 *       text) — marks as shared-focus twin vehicle, withholds unconfirmed cache cross-writes and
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

    enum ProtectionMode {
        /** Single brand vehicle or cross-brand mixed fleet (isolated AppWidgetHost & brandpack). */
        CROSS_BRAND_ISOLATED,
        /** Tier 1: Same-brand multi-vehicle with per-widget system configuration (info.configure != null). */
        TIER1_INDEPENDENT_WIDGET,
        /** Tier 2: Same-brand global card with distinct model/image anchor currently matched. */
        TIER2_FOLLOWER_ANCHORED,
        /** Tier 2 triggered: Live widget shows another vehicle; cache frozen & remote controls circuit-broken. */
        TIER2_FOLLOWER_FUSED,
        /** Tier 3 unconfirmed: Same-brand twin/unanchored vehicle awaiting post-switch session confirmation. */
        TIER3_TWIN_UNCONFIRMED,
        /** Tier 3 confirmed: Same-brand twin/unanchored vehicle confirmed for the active session. */
        TIER3_TWIN_CONFIRMED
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

        String wearPrompt(String officialAppName) {
            if (!isBlocked()) return "";
            String appLabel = (officialAppName == null || officialAppName.isBlank())
                    ? "官方 App"
                    : officialAppName.trim();
            if (verdict == VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
                return "请在手机确认" + appLabel + "已切至当前车";
            }
            return appLabel + "已切车或改车名，请在手机口袋车控确认";
        }
    }

    record ProtectionDescriptor(
            ProtectionMode mode,
            String shortBadge,
            String statusTitle,
            String guidanceText,
            boolean warning,
            boolean requiresAction) {}

    VehicleIdentityAnchor {
        modelText = normalizeModelText(modelText);
        pixelFingerprint = normalizePixelFingerprint(pixelFingerprint);
    }

    boolean isEmpty() {
        return modelText.isEmpty() && pixelFingerprint.isEmpty();
    }

    String anchorSummary() {
        if (systemConfigurable) {
            return modelText.isEmpty()
                    ? "支持单卡独立选车配置"
                    : ("独立选车 · 车型「" + modelText + "」");
        }
        List<String> parts = new ArrayList<>(2);
        if (!modelText.isEmpty()) {
            parts.add("车型「" + modelText + "」");
        }
        if (!pixelFingerprint.isEmpty()) {
            String shortFp = pixelFingerprint.length() > 11
                    ? pixelFingerprint.substring(0, 11)
                    : pixelFingerprint;
            parts.add("车图特征 " + shortFp);
        }
        return parts.isEmpty() ? "待首次授权自动采集特征锚点" : String.join(" + ", parts);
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
        // Accept full signature ("ver:ts:px_xxxx" or "ver:px_xxxx") or raw token ("px_xxxx" / hash),
        // while rejecting non-image generic-key fallback tokens ("card_<id>" / "veh_<name>").
        int colon = trimmed.lastIndexOf(':');
        String token = colon >= 0 ? trimmed.substring(colon + 1).trim() : trimmed;
        if (token.startsWith("card_") || token.startsWith("veh_")) {
            return "";
        }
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
        return evaluate(
                sameBrandVehicleCount,
                hasIdenticalSiblingOnSameBrand,
                liveOfficialVehicleText,
                livePixelFingerprint,
                liveCompatibleFingerprints,
                hasSystemConfigure,
                switchConfirmedForSession,
                officialAppName,
                false);
    }

    Evaluation evaluate(
            int sameBrandVehicleCount,
            boolean hasIdenticalSiblingOnSameBrand,
            String liveOfficialVehicleText,
            String livePixelFingerprint,
            Set<String> liveCompatibleFingerprints,
            boolean hasSystemConfigure,
            boolean switchConfirmedForSession,
            String officialAppName,
            boolean singleVehicleGarage) {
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

        boolean singleCarGarage = singleVehicleGarage && sameBrandVehicleCount < 2;
        boolean sameCarArtworkVerified = singleCarGarage
                && !this.pixelFingerprint.isEmpty()
                && !livePx.isEmpty()
                && matchesFingerprint(this.pixelFingerprint, livePx, liveCompatibleFingerprints);
        // When a 1-vehicle garage owner renames their car in the official App (e.g. Arcfox tv_vehicle_model)
        // while the extracted px_ car image fingerprint still matches the exact same vehicle, treat it as an
        // in-place rename so VehicleProfileStore auto-heals modelText instead of false-freezing controls.
        boolean modelMismatch = !sameCarArtworkVerified
                && !this.modelText.isEmpty()
                && !liveModel.isEmpty()
                && !this.modelText.equals(liveModel);
        // In a 1-vehicle garage (totalVehicles <= 1, sameBrandVehicleCount <= 1), official App upgrades
        // (e.g. Geely Galaxy 2.0.0 new 3D car artwork), door/trunk/charging state renders, or v1->v2
        // migrated Bluetooth-key signatures can shift px_ without any multi-vehicle crossover risk.
        // Only trigger Tier 2 circuit-breaking on pxMismatch when >= 2 vehicles exist in the garage.
        boolean enforcePxMismatch = !singleCarGarage;
        boolean pxMismatch = enforcePxMismatch
                && !this.pixelFingerprint.isEmpty()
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

    /**
     * Produces structured UI badges and guidance text for same-brand dual-vehicle and mixed-fleet
     * garages across Cockpit capsules, standalone multi-car strips, and Settings archive cards.
     */
    static ProtectionDescriptor describeProtection(
            VehicleProfile vehicle,
            int totalVehicles,
            int sameBrandVehicleCount,
            boolean hasIdenticalSibling,
            boolean hasSystemConfigure,
            Evaluation activeEvaluation,
            String officialAppName) {
        String appLabel = (officialAppName == null || officialAppName.isBlank()) ? "官方 App" : officialAppName.trim();
        VehicleIdentityAnchor anchor = vehicle == null ? EMPTY : vehicle.identityAnchor();
        boolean sysCfg = hasSystemConfigure || anchor.systemConfigurable();

        if (activeEvaluation != null && activeEvaluation.verdict() == VerdictKind.FREEZE_MISMATCHED_VEHICLE) {
            return new ProtectionDescriptor(
                    ProtectionMode.TIER2_FOLLOWER_FUSED,
                    "异车熔断",
                    "Tier 2 防串车异车熔断保护中",
                    appLabel + "小组件当前停留在另一辆车，已自动冻结本车缓存写入并熔断远控按键；前往"
                            + appLabel + "切回本车后自动恢复。",
                    true,
                    true);
        }

        if (activeEvaluation != null && activeEvaluation.verdict() == VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
            return new ProtectionDescriptor(
                    ProtectionMode.TIER3_TWIN_UNCONFIRMED,
                    "待确认",
                    "Tier 3 同品牌双车切换待确认",
                    "同品牌多车共用全局跟随小组件且特征一致，首次远控与车况写入前请确认已在" + appLabel + "切换至本车。",
                    true,
                    true);
        }

        if (sameBrandVehicleCount < 2) {
            String badge = totalVehicles >= 2 ? "" : "";
            String guidance = totalVehicles >= 2
                    ? "跨品牌独立宿主与适配包隔离，切车不撤防、车图与车况互不干扰。"
                    : "单车独立绑定；后续添加第二辆汽车或两轮电动车将自动开启隔离保护。";
            return new ProtectionDescriptor(
                    ProtectionMode.CROSS_BRAND_ISOLATED,
                    badge,
                    "独立品牌宿主隔离",
                    guidance,
                    false,
                    false);
        }

        if (sysCfg) {
            return new ProtectionDescriptor(
                    ProtectionMode.TIER1_INDEPENDENT_WIDGET,
                    "独立多卡",
                    "Tier 1 独立选车多卡直控",
                    "官方小组件支持单卡独立绑定车辆，同品牌多卡并存秒切直控，无需切换" + appLabel + "焦点。",
                    false,
                    false);
        }

        if (hasIdenticalSibling || anchor.isEmpty()) {
            return new ProtectionDescriptor(
                    ProtectionMode.TIER3_TWIN_CONFIRMED,
                    "同款护栏",
                    "Tier 3 同款全局卡护栏已确认",
                    "本次会话已确认" + appLabel + "停留在当前车辆；切换到同品牌另一辆同款车时将再次开启确认护栏。",
                    false,
                    false);
        }

        return new ProtectionDescriptor(
                ProtectionMode.TIER2_FOLLOWER_ANCHORED,
                "防串车",
                "Tier 2 全局跟随特征锚定",
                "已锚定" + anchor.anchorSummary() + "；若" + appLabel + "停留在另一辆车将自动冻结缓存并熔断远控。",
                false,
                false);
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
