package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java policies and lossless migration/synchronization rules for Layout Streamline Batch 3:
 * <ul>
 *   <li>Unified top-left {@code [品牌标 · 车名 ▾]} garage capsule (eliminating the separate right-side
 *       brand-switch capsule and duplicate inner cockpit garage button);</li>
 *   <li>Dynamic top-right keep-alive health capsule ({@code 0dp} hidden when healthy, aggregating
 *       host battery, official car-app battery, wearable foreground notification, voice notification
 *       listener, and recent system reclaim alerts);</li>
 *   <li>Per-vehicle unified {@code 车载多媒体蓝牙} ("一次绑定、双处共享") across Vehicle Garage Archive,
 *       Bluetooth Key in-cabin anti-mislock / departure assist, and Smart Departure Alerts, with
 *       lossless fallback from legacy Bluetooth Key or Smart Alerts preferences.</li>
 * </ul>
 */
final class TopHeaderAndCarAudioPolicy {

    static final String UNIFIED_CAR_AUDIO_PREFIX = "vehicleCarAudio.v1.";
    static final int HEADER_NOTIFICATION_HEIGHT_DP = 40;
    static final int HEADER_NOTIFICATION_RADIUS_DP = 20;
    static final int HEADER_NOTIFICATION_BADGE_RADIUS_DP = 9;

    enum TopCapsuleTarget {
        BRAND_CENTER,
        GARAGE_DRAWER
    }

    enum HealthIssueKind {
        HOST_BATTERY_RESTRICTED,
        OFFICIAL_APP_BATTERY_RESTRICTED,
        WEAR_NOTIFICATION_BLOCKED,
        VOICE_NOTIFICATION_ACCESS_MISSING,
        RECENT_SYSTEM_RECLAIM
    }

    record HealthIssue(
            HealthIssueKind kind,
            String title,
            String subtitle,
            String actionLabel) {}

    record HealthSummary(
            boolean visible,
            String capsuleLabel,
            List<HealthIssue> issues) {

        int issueCount() {
            return issues == null ? 0 : issues.size();
        }

        String notificationTitle() {
            return visible && issueCount() > 0 ? "保活" : "";
        }

        String notificationBadgeText() {
            int count = issueCount();
            return visible && count > 0 ? String.valueOf(count) : "";
        }

        String notificationAccessibilityLabel() {
            int count = issueCount();
            if (!visible || count <= 0) return "";
            return "保活通知提醒：" + count + " 项待优化，点击查看一键设置";
        }
    }

    record CarAudioBinding(String address, String name) {
        static final CarAudioBinding EMPTY = new CarAudioBinding("", "");

        CarAudioBinding {
            address = GenericKeyProfile.normalizeMac(address == null ? "" : address.trim().replace('-', ':'));
            name = address.isEmpty() || name == null ? "" : sanitizeAudioName(name);
        }

        boolean isBound() {
            return !address.isEmpty();
        }

        String tailLabel() {
            if (address.isEmpty()) return "";
            return address.length() >= 5 ? address.substring(address.length() - 5) : address;
        }

        String shortDisplayTitle() {
            if (!isBound()) return "";
            return name.isEmpty() ? ("尾号 " + tailLabel()) : (name + "（尾号 " + tailLabel() + "）");
        }

        String garageRowSubtitle() {
            if (!isBound()) {
                return "未关联 · 一次绑定供防车内误锁与离车守护共用";
            }
            return "已关联：" + shortDisplayTitle() + " · 防误锁与离车守护共用";
        }

        String smartAlertsSummaryLabel() {
            if (!isBound()) {
                return "自动识别车载蓝牙音频（也可指定并与蓝牙钥匙防误锁共用）";
            }
            return shortDisplayTitle() + " · 与车库档案及蓝牙钥匙共用";
        }
    }

    private static String sanitizeAudioName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
        return cleaned.length() > 48 ? cleaned.substring(0, 48).trim() : cleaned;
    }

    private TopHeaderAndCarAudioPolicy() {}

    // --- 1. Top Header Unified Garage Capsule Rules ---

    static TopCapsuleTarget resolveTopCapsuleTarget(boolean needsBrandSelection) {
        return needsBrandSelection ? TopCapsuleTarget.BRAND_CENTER : TopCapsuleTarget.GARAGE_DRAWER;
    }

    static String formatTopGarageCapsuleTitle(boolean needsBrandSelection, String resolvedVehicleTitle) {
        if (needsBrandSelection) {
            return "选择车辆品牌";
        }
        String trimmed = resolvedVehicleTitle == null ? "" : resolvedVehicleTitle.trim();
        return trimmed.isEmpty() ? GarageApp.DEFAULT_VEHICLE_NAME : trimmed;
    }

    static String formatTopGarageCapsuleAccessibilityLabel(
            boolean needsBrandSelection,
            String brandName,
            String resolvedVehicleTitle,
            int totalVehicles) {
        if (needsBrandSelection) {
            return "尚未选择车辆品牌，点击打开品牌中心添加爱车";
        }
        String safeTitle = formatTopGarageCapsuleTitle(false, resolvedVehicleTitle);
        String safeBrand = (brandName == null || brandName.trim().isEmpty()) ? "" : ("（" + brandName.trim() + "）");
        String countNote = totalVehicles >= 2 ? ("，车库共 " + totalVehicles + " 辆") : "";
        return "当前车辆：" + safeTitle + safeBrand + countNote + "，点击打开我的车库切车或管理档案";
    }

    static boolean shouldShowSeparateRightBrandCapsule() {
        return false;
    }

    static boolean shouldShowInnerCockpitGarageButton() {
        return false;
    }

    // --- 2. Top-Right Dynamic Keep-Alive Health Capsule Rules (0dp when healthy) ---

    static boolean shouldSuppressCardLevelDuplicateBatteryBanners() {
        return true;
    }

    static int notificationBadgeFillColor(boolean dayHeader) {
        return dayHeader ? 0xFFE5484D : 0xFFF05D5E;
    }

    static int notificationBadgeTextColor() {
        return 0xFFFFFFFF;
    }

    static HealthSummary evaluateKeepAliveHealth(
            boolean hasActiveVehicle,
            boolean pocketBatteryExempt,
            boolean officialAppBatteryRestricted,
            String officialAppName,
            boolean wearNotificationBlocked,
            boolean voiceNotificationMissing,
            boolean hasRecentReclaim) {
        List<HealthIssue> issues = new ArrayList<HealthIssue>(5);
        if (hasActiveVehicle && !pocketBatteryExempt) {
            issues.add(new HealthIssue(
                    HealthIssueKind.HOST_BATTERY_RESTRICTED,
                    "口袋车控省电策略受限",
                    "锁屏后易冻结后台车控、蓝牙钥匙与穿戴通信",
                    "设为无限制"));
        }
        if (hasActiveVehicle && officialAppBatteryRestricted) {
            String safeApp = (officialAppName == null || officialAppName.trim().isEmpty())
                    ? "官方车主 App"
                    : officialAppName.trim();
            issues.add(new HealthIssue(
                    HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED,
                    "「" + safeApp + "」省电受限",
                    "官方宿主后台被系统冻结会导致锁屏静默控车失败",
                    "去设置"));
        }
        if (wearNotificationBlocked) {
            issues.add(new HealthIssue(
                    HealthIssueKind.WEAR_NOTIFICATION_BLOCKED,
                    "穿戴常驻通知未开启",
                    "关闭常驻通知会导致手表 / 手环后台断连",
                    "开启通知"));
        }
        if (voiceNotificationMissing) {
            issues.add(new HealthIssue(
                    HealthIssueKind.VOICE_NOTIFICATION_ACCESS_MISSING,
                    "语音通知使用权未开启",
                    "米家 / 小布语音控车依赖通知监听权限",
                    "去授权"));
        }
        if (hasActiveVehicle && pocketBatteryExempt && hasRecentReclaim) {
            issues.add(new HealthIssue(
                    HealthIssueKind.RECENT_SYSTEM_RECLAIM,
                    "近期曾被系统后台回收",
                    "建议核对自启动与多任务卡片锁定",
                    "查看指引"));
        }
        if (issues.isEmpty()) {
            return new HealthSummary(false, "", Collections.<HealthIssue>emptyList());
        }
        String label = issues.size() == 1 ? "保活待优化" : ("保活 · " + issues.size());
        return new HealthSummary(true, label, Collections.unmodifiableList(issues));
    }

    // --- 3. Unified Per-Vehicle Car Audio Bluetooth ("一次绑定、双处共享" + Lossless Legacy Migration) ---

    static String unifiedAddressKey(String vehicleId) {
        return UNIFIED_CAR_AUDIO_PREFIX + vehicleId.trim() + ".address";
    }

    static String unifiedNameKey(String vehicleId) {
        return UNIFIED_CAR_AUDIO_PREFIX + vehicleId.trim() + ".name";
    }

    /**
     * Resolves the unified Car Audio Bluetooth binding for {@code vehicleId}, seamlessly migrating
     * legacy bindings saved in either Bluetooth Key or Smart Departure Alerts without requiring the
     * owner to re-pair.
     */
    static CarAudioBinding resolveForVehicle(
            SharedPreferences prefs,
            String vehicleId,
            BrandConfig brand,
            boolean isActiveVehicle) {
        if (prefs == null) return CarAudioBinding.EMPTY;
        String cleanVehicleId = vehicleId == null ? "" : vehicleId.trim();

        // 1. Explicit unified per-vehicle record (supports explicit empty "" clear via contains())
        if (!cleanVehicleId.isEmpty()) {
            String addrKey = unifiedAddressKey(cleanVehicleId);
            if (prefs.contains(addrKey)) {
                return new CarAudioBinding(
                        prefs.getString(addrKey, ""),
                        prefs.getString(unifiedNameKey(cleanVehicleId), ""));
            }
        }

        // 2. Legacy Bluetooth Key binding (live prefs if active vehicle, archived brandKeys if inactive)
        CarAudioBinding fromKey = isActiveVehicle
                ? readLiveBrandKeyCarAudio(prefs, brand)
                : readArchivedVehicleBrandKeyCarAudio(prefs, cleanVehicleId, brand);
        if (fromKey.isBound()) {
            return fromKey;
        }

        // 3. Legacy Smart Departure Alerts binding (vehicle-scoped first, then brand-scoped)
        if (!cleanVehicleId.isEmpty()) {
            String scope = SmartVehicleAlerts.scope(cleanVehicleId);
            String alertAddr = prefs.getString("smartAlerts." + scope + ".carAudioAddress", "");
            String alertName = prefs.getString("smartAlerts." + scope + ".carAudioName", "");
            CarAudioBinding fromVehicleAlert = new CarAudioBinding(alertAddr, alertName);
            if (fromVehicleAlert.isBound()) {
                return fromVehicleAlert;
            }
        }
        if (brand != null) {
            String brandAlertAddr = prefs.getString("smartAlerts." + brand.id + ".carAudioAddress", "");
            String brandAlertName = prefs.getString("smartAlerts." + brand.id + ".carAudioName", "");
            CarAudioBinding fromBrandAlert = new CarAudioBinding(brandAlertAddr, brandAlertName);
            if (fromBrandAlert.isBound()) {
                return fromBrandAlert;
            }
        }
        return CarAudioBinding.EMPTY;
    }

    /**
     * Resolves the inherited unified Car Audio Bluetooth binding for the currently active vehicle
     * when a live Bluetooth Key preference slot is empty.
     */
    static CarAudioBinding resolveInheritedForActiveVehicle(SharedPreferences prefs, BrandConfig brand) {
        if (prefs == null) return CarAudioBinding.EMPTY;
        String activeId = prefs.getString(VehicleProfileStore.ACTIVE_VEHICLE_KEY, "").trim();
        BrandConfig effectiveBrand = brand != null ? brand : BrandConfig.fromId(prefs.getString("brand", ""));
        return resolveForVehicle(prefs, activeId, effectiveBrand, true);
    }

    /**
     * Persists a unified Car Audio Bluetooth binding for {@code vehicleId} and synchronizes it
     * across Unified Archive, Smart Departure Alerts, live Bluetooth Key preferences (when active),
     * and the vehicle's archived {@code vehicleProfile.v2.<vehicleId>} snapshot.
     */
    static CarAudioBinding writeForVehicle(
            SharedPreferences prefs,
            String vehicleId,
            BrandConfig brand,
            boolean isActiveVehicle,
            String rawAddress,
            String rawName) {
        if (prefs == null) return CarAudioBinding.EMPTY;
        CarAudioBinding clean = new CarAudioBinding(rawAddress, rawName);
        String cleanVehicleId = vehicleId == null ? "" : vehicleId.trim();
        SharedPreferences.Editor editor = prefs.edit();

        if (!cleanVehicleId.isEmpty()) {
            editor.putString(unifiedAddressKey(cleanVehicleId), clean.address())
                    .putString(unifiedNameKey(cleanVehicleId), clean.name());
            String scope = SmartVehicleAlerts.scope(cleanVehicleId);
            editor.putString("smartAlerts." + scope + ".carAudioAddress", clean.address())
                    .putString("smartAlerts." + scope + ".carAudioName", clean.name());
            patchArchivedVehicleEnvelopeCarAudio(prefs, editor, cleanVehicleId, brand, clean);
        }

        if (isActiveVehicle && brand != null) {
            putBrandKeyCarAudio(editor, brand, clean);
        }
        editor.apply();
        return clean;
    }

    /**
     * Synchronizes unified vehicle archive and Smart Departure Alerts whenever any Bluetooth Key
     * binding wizard or dialog saves a Car Audio MAC/Name for the active vehicle.
     */
    static void syncFromBrandKeySave(
            SharedPreferences prefs,
            String activeVehicleId,
            BrandConfig brand,
            String rawAddress,
            String rawName) {
        if (prefs == null) return;
        String resolvedId = (activeVehicleId == null || activeVehicleId.trim().isEmpty())
                ? prefs.getString(VehicleProfileStore.ACTIVE_VEHICLE_KEY, "").trim()
                : activeVehicleId.trim();
        if (resolvedId.isEmpty()) return;
        writeForVehicle(prefs, resolvedId, brand, true, rawAddress, rawName);
    }

    private static CarAudioBinding readLiveBrandKeyCarAudio(SharedPreferences prefs, BrandConfig brand) {
        if (prefs == null) return CarAudioBinding.EMPTY;
        if (brand == BrandConfig.GALAXY) {
            return new CarAudioBinding(
                    prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""),
                    prefs.getString(GalaxyProximity.CAR_AUDIO_NAME, ""));
        }
        if (brand == BrandConfig.LYNKCO) {
            return new CarAudioBinding(
                    prefs.getString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""),
                    prefs.getString(LynkKeyAutomation.CAR_AUDIO_NAME, ""));
        }
        return new CarAudioBinding(
                prefs.getString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, ""),
                prefs.getString(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, ""));
    }

    private static CarAudioBinding readArchivedVehicleBrandKeyCarAudio(
            SharedPreferences prefs,
            String vehicleId,
            BrandConfig brand) {
        if (prefs == null || vehicleId.isEmpty()) return CarAudioBinding.EMPTY;
        String rawEnvelope = prefs.getString(VehicleProfileStore.PROFILE_PREFIX + vehicleId, "");
        if (rawEnvelope == null || rawEnvelope.isEmpty()) return CarAudioBinding.EMPTY;
        try {
            JSONObject envelope = new JSONObject(rawEnvelope);
            JSONObject brandKeys = envelope.optJSONObject("brandKeys");
            if (brandKeys == null) return CarAudioBinding.EMPTY;
            if (brand == BrandConfig.GALAXY) {
                return new CarAudioBinding(
                        brandKeys.optString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""),
                        brandKeys.optString(GalaxyProximity.CAR_AUDIO_NAME, ""));
            }
            if (brand == BrandConfig.LYNKCO) {
                return new CarAudioBinding(
                        brandKeys.optString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""),
                        brandKeys.optString(LynkKeyAutomation.CAR_AUDIO_NAME, ""));
            }
            return new CarAudioBinding(
                    brandKeys.optString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, ""),
                    brandKeys.optString(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, ""));
        } catch (JSONException ignored) {
            return CarAudioBinding.EMPTY;
        }
    }

    private static void putBrandKeyCarAudio(
            SharedPreferences.Editor editor,
            BrandConfig brand,
            CarAudioBinding binding) {
        if (brand == BrandConfig.GALAXY) {
            editor.putString(GalaxyProximity.CAR_AUDIO_ADDRESS, binding.address())
                    .putString(GalaxyProximity.CAR_AUDIO_NAME, binding.name());
        } else if (brand == BrandConfig.LYNKCO) {
            editor.putString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, binding.address())
                    .putString(LynkKeyAutomation.CAR_AUDIO_NAME, binding.name());
        } else {
            editor.putString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, binding.address())
                    .putString(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, binding.name());
        }
    }

    private static void patchArchivedVehicleEnvelopeCarAudio(
            SharedPreferences prefs,
            SharedPreferences.Editor editor,
            String vehicleId,
            BrandConfig brand,
            CarAudioBinding binding) {
        String key = VehicleProfileStore.PROFILE_PREFIX + vehicleId;
        String rawEnvelope = prefs.getString(key, "");
        if (rawEnvelope == null || rawEnvelope.isEmpty()) return;
        try {
            JSONObject envelope = new JSONObject(rawEnvelope);
            JSONObject brandKeys = envelope.optJSONObject("brandKeys");
            if (brandKeys == null) {
                brandKeys = new JSONObject();
                envelope.put("brandKeys", brandKeys);
            }
            BrandConfig resolvedBrand = brand;
            if (resolvedBrand == null) {
                JSONObject meta = envelope.optJSONObject("meta");
                if (meta != null) {
                    resolvedBrand = BrandConfig.fromId(meta.optString("brandId", ""));
                }
            }
            if (resolvedBrand == BrandConfig.GALAXY) {
                brandKeys.put(GalaxyProximity.CAR_AUDIO_ADDRESS, binding.address());
                brandKeys.put(GalaxyProximity.CAR_AUDIO_NAME, binding.name());
            } else if (resolvedBrand == BrandConfig.LYNKCO) {
                brandKeys.put(LynkKeyAutomation.CAR_AUDIO_ADDRESS, binding.address());
                brandKeys.put(LynkKeyAutomation.CAR_AUDIO_NAME, binding.name());
            } else {
                brandKeys.put(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, binding.address());
                brandKeys.put(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, binding.name());
            }
            editor.putString(key, envelope.toString());
        } catch (JSONException ignored) {
        }
    }
}
