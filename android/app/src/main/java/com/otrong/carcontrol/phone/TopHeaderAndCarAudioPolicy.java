package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java policies and lossless migration/synchronization rules for Layout Streamline Batch 3
 * and Header Notification Reminder entry:
 * <ul>
 *   <li>Unified top-left {@code [品牌标 · 车名 ▾]} garage capsule (eliminating the separate right-side
 *       brand-switch capsule and duplicate inner cockpit garage button);</li>
 *   <li>Dynamic top-right icon-only notification reminder entry ({@code [铃铛 + 数字角标]}, omitting any
 *       "保活" label, {@code 0dp} hidden when healthy or when all active reminders are ignored,
 *       supporting per-item ignore, ignore-all, and restore);</li>
 *   <li>Per-vehicle unified {@code 车载多媒体蓝牙} ("一次绑定、双处共享") across Vehicle Garage Archive,
 *       Bluetooth Key in-cabin anti-mislock / departure assist, and Smart Departure Alerts, with
 *       lossless fallback from legacy Bluetooth Key or Smart Alerts preferences.</li>
 * </ul>
 */
final class TopHeaderAndCarAudioPolicy {

    static final String UNIFIED_CAR_AUDIO_PREFIX = "vehicleCarAudio.v1.";
    static final String IGNORED_HEALTH_REMINDERS_KEY = "keepAliveHealth.ignored.v1";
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
            String ignoreKey,
            String title,
            String subtitle,
            String actionLabel) {

        HealthIssue(
                HealthIssueKind kind,
                String title,
                String subtitle,
                String actionLabel) {
            this(kind, ignoreKeyForIssue(kind, ""), title, subtitle, actionLabel);
        }
    }

    record HealthSummary(
            boolean visible,
            String capsuleLabel,
            List<HealthIssue> issues,
            List<HealthIssue> ignoredIssues) {

        HealthSummary(
                boolean visible,
                String capsuleLabel,
                List<HealthIssue> issues) {
            this(visible, capsuleLabel, issues, Collections.<HealthIssue>emptyList());
        }

        int issueCount() {
            return issues == null ? 0 : issues.size();
        }

        int ignoredCount() {
            return ignoredIssues == null ? 0 : ignoredIssues.size();
        }

        boolean hasAnyDetectedIssues() {
            return issueCount() > 0 || ignoredCount() > 0;
        }

        String notificationTitle() {
            return "";
        }

        String notificationBadgeText() {
            int count = issueCount();
            return visible && count > 0 ? String.valueOf(count) : "";
        }

        String notificationAccessibilityLabel() {
            int count = issueCount();
            if (!visible || count <= 0) return "";
            return "运行提醒：" + count + " 项待处理，点击查看或忽略";
        }

        String formatSettingsReminderSubtitle(int totalSavedIgnoreRules) {
            int active = issueCount();
            int ignored = ignoredCount();
            if (active > 0 && ignored > 0) {
                return active + " 项待处理 · 已忽略 " + ignored + " 项（点击管理）";
            }
            if (active > 0) {
                return active + " 项待处理 · 点击查看或忽略";
            }
            if (ignored > 0) {
                return "已忽略 " + ignored + " 项提醒 · 点击查看或恢复";
            }
            if (totalSavedIgnoreRules > 0) {
                return "当前状态正常 · 含 " + totalSavedIgnoreRules + " 项历史忽略规则";
            }
            return "当前后台运行与权限状态正常";
        }
    }

    record CarAudioBinding(String address, String name,
                           GenericKeyCarAudioMonitor.DepartureMode departureMode, int fixedDelaySec) {
        static final CarAudioBinding EMPTY = new CarAudioBinding("", "");

        CarAudioBinding(String address, String name) {
            this(address, name, GenericKeyCarAudioMonitor.DepartureMode.SMART_WALK_AWAY, 30);
        }

        CarAudioBinding {
            address = GenericKeyProfile.normalizeMac(address == null ? "" : address.trim().replace('-', ':'));
            name = address.isEmpty() || name == null ? "" : sanitizeAudioName(name);
            if (departureMode == null) departureMode = GenericKeyCarAudioMonitor.DepartureMode.SMART_WALK_AWAY;
            fixedDelaySec = GenericKeyCarAudioMonitor.fixedDelaySec(fixedDelaySec);
        }

        CarAudioBinding withDepartureSettings(String json) {
            if (json == null || json.trim().isEmpty()) return this;
            try {
                JSONObject value = new JSONObject(json);
                return new CarAudioBinding(address, name,
                        GenericKeyCarAudioMonitor.DepartureMode.parse(value.optString("departureMode")),
                        value.optInt("fixedDelaySec", 30));
            } catch (JSONException malformed) {
                return this;
            }
        }

        String departureSettingsJson() {
            try {
                return new JSONObject().put("departureMode", departureMode.id)
                        .put("fixedDelaySec", fixedDelaySec).toString();
            } catch (JSONException invalid) {
                throw new IllegalStateException(invalid);
            }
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
                return "自动识别车载蓝牙音频（也可指定并与无感钥匙防误锁共用）";
            }
            return shortDisplayTitle() + " · 与车库档案及无感钥匙共用";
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

    // --- 2. Top-Right Dynamic Notification Reminder Entry & Ignore Rules (0dp when healthy/ignored) ---

    static boolean shouldSuppressCardLevelDuplicateBatteryBanners() {
        return true;
    }

    static int notificationBadgeFillColor(boolean dayHeader) {
        return dayHeader ? 0xFFE5484D : 0xFFF05D5E;
    }

    static int notificationBadgeTextColor() {
        return 0xFFFFFFFF;
    }

    static boolean isCombinedHeaderBellVisible(HealthSummary summary, int unreadNoticeBadgeCount) {
        return (summary != null && summary.visible()) || unreadNoticeBadgeCount > 0;
    }

    static String combinedHeaderBadgeText(HealthSummary summary, int unreadNoticeBadgeCount) {
        int healthCount = (summary != null && summary.visible()) ? summary.issueCount() : 0;
        int total = healthCount + Math.max(0, unreadNoticeBadgeCount);
        return total > 0 ? String.valueOf(total) : "";
    }

    static String combinedHeaderAccessibilityLabel(HealthSummary summary, int unreadNoticeBadgeCount) {
        int healthCount = (summary != null && summary.visible()) ? summary.issueCount() : 0;
        int notices = Math.max(0, unreadNoticeBadgeCount);
        if (notices > 0 && healthCount > 0) {
            return "消息与运行提醒：" + notices + " 条未读公告、" + healthCount + " 项运行提醒待处理，点击查看";
        }
        if (notices > 0) {
            return "官方公告：" + notices + " 条未读，点击查看";
        }
        return summary == null ? "" : summary.notificationAccessibilityLabel();
    }

    static String ignoreKeyForIssue(HealthIssueKind kind, String officialBrandScope) {
        if (kind == null) return "";
        if (kind == HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED) {
            String cleanScope = normalizeScopeToken(officialBrandScope);
            return cleanScope.isEmpty()
                    ? kind.name()
                    : (kind.name() + ":" + cleanScope);
        }
        return kind.name();
    }

    private static String normalizeScopeToken(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s,|]+", "_");
        return cleaned;
    }

    static boolean isIssueIgnored(Set<String> ignoredKeys, HealthIssue issue) {
        if (ignoredKeys == null || ignoredKeys.isEmpty() || issue == null) {
            return false;
        }
        return ignoredKeys.contains(issue.ignoreKey())
                || (issue.kind() != null && ignoredKeys.contains(issue.kind().name()));
    }

    static Set<String> loadIgnoredReminderKeys(SharedPreferences prefs) {
        if (prefs == null) return Collections.<String>emptySet();
        String raw = prefs.getString(IGNORED_HEALTH_REMINDERS_KEY, "");
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.<String>emptySet();
        }
        Set<String> out = new LinkedHashSet<String>();
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) {
            String token = parts[i] == null ? "" : parts[i].trim();
            if (!token.isEmpty()) {
                out.add(token);
            }
        }
        return out.isEmpty() ? Collections.<String>emptySet() : Collections.unmodifiableSet(out);
    }

    static void setReminderIgnored(SharedPreferences prefs, String ignoreKey, boolean ignored) {
        if (prefs == null || ignoreKey == null) return;
        String cleanKey = ignoreKey.trim();
        if (cleanKey.isEmpty()) return;
        Set<String> updated = new LinkedHashSet<String>(loadIgnoredReminderKeys(prefs));
        if (ignored) {
            updated.add(cleanKey);
        } else {
            updated.remove(cleanKey);
            int colon = cleanKey.indexOf(':');
            if (colon > 0) {
                updated.remove(cleanKey.substring(0, colon));
            }
        }
        persistIgnoredReminderKeys(prefs, updated);
    }

    static void ignoreAllReminders(SharedPreferences prefs, List<HealthIssue> issues) {
        if (prefs == null || issues == null || issues.isEmpty()) return;
        Set<String> updated = new LinkedHashSet<String>(loadIgnoredReminderKeys(prefs));
        for (int i = 0; i < issues.size(); i++) {
            HealthIssue issue = issues.get(i);
            if (issue != null && issue.ignoreKey() != null && !issue.ignoreKey().trim().isEmpty()) {
                updated.add(issue.ignoreKey().trim());
            }
        }
        persistIgnoredReminderKeys(prefs, updated);
    }

    static void clearAllIgnoredReminders(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit().remove(IGNORED_HEALTH_REMINDERS_KEY).apply();
    }

    private static void persistIgnoredReminderKeys(SharedPreferences prefs, Set<String> keys) {
        if (keys == null || keys.isEmpty()) {
            prefs.edit().remove(IGNORED_HEALTH_REMINDERS_KEY).apply();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (key == null || key.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(key.trim());
        }
        if (sb.length() == 0) {
            prefs.edit().remove(IGNORED_HEALTH_REMINDERS_KEY).apply();
        } else {
            prefs.edit().putString(IGNORED_HEALTH_REMINDERS_KEY, sb.toString()).apply();
        }
    }

    static HealthSummary evaluateKeepAliveHealth(
            boolean hasActiveVehicle,
            boolean pocketBatteryExempt,
            boolean officialAppBatteryRestricted,
            String officialAppName,
            boolean wearNotificationBlocked,
            boolean voiceNotificationMissing,
            boolean hasRecentReclaim) {
        return evaluateKeepAliveHealth(
                hasActiveVehicle,
                pocketBatteryExempt,
                officialAppBatteryRestricted,
                officialAppName,
                officialAppName,
                wearNotificationBlocked,
                voiceNotificationMissing,
                hasRecentReclaim,
                Collections.<String>emptySet());
    }

    static HealthSummary evaluateKeepAliveHealth(
            boolean hasActiveVehicle,
            boolean pocketBatteryExempt,
            boolean officialAppBatteryRestricted,
            String officialAppName,
            String officialBrandScope,
            boolean wearNotificationBlocked,
            boolean voiceNotificationMissing,
            boolean hasRecentReclaim,
            Set<String> ignoredKeys) {
        List<HealthIssue> detected = new ArrayList<HealthIssue>(5);
        if (hasActiveVehicle && !pocketBatteryExempt) {
            detected.add(new HealthIssue(
                    HealthIssueKind.HOST_BATTERY_RESTRICTED,
                    ignoreKeyForIssue(HealthIssueKind.HOST_BATTERY_RESTRICTED, ""),
                    "口袋车控省电策略受限",
                    "锁屏后易冻结后台车控、无感钥匙与穿戴通信",
                    "设为无限制"));
        }
        if (hasActiveVehicle && officialAppBatteryRestricted) {
            String safeApp = (officialAppName == null || officialAppName.trim().isEmpty())
                    ? "官方车主 App"
                    : officialAppName.trim();
            String scope = (officialBrandScope == null || officialBrandScope.trim().isEmpty())
                    ? safeApp
                    : officialBrandScope.trim();
            detected.add(new HealthIssue(
                    HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED,
                    ignoreKeyForIssue(HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED, scope),
                    "「" + safeApp + "」省电受限",
                    "官方宿主后台被系统冻结会导致锁屏静默控车失败",
                    "去设置"));
        }
        if (wearNotificationBlocked) {
            detected.add(new HealthIssue(
                    HealthIssueKind.WEAR_NOTIFICATION_BLOCKED,
                    ignoreKeyForIssue(HealthIssueKind.WEAR_NOTIFICATION_BLOCKED, ""),
                    "穿戴常驻通知未开启",
                    "关闭常驻通知会导致手表 / 手环后台断连",
                    "开启通知"));
        }
        if (voiceNotificationMissing) {
            detected.add(new HealthIssue(
                    HealthIssueKind.VOICE_NOTIFICATION_ACCESS_MISSING,
                    ignoreKeyForIssue(HealthIssueKind.VOICE_NOTIFICATION_ACCESS_MISSING, ""),
                    "语音通知使用权未开启",
                    "米家 / 小布语音控车依赖通知监听权限",
                    "去授权"));
        }
        if (hasActiveVehicle && pocketBatteryExempt && hasRecentReclaim) {
            detected.add(new HealthIssue(
                    HealthIssueKind.RECENT_SYSTEM_RECLAIM,
                    ignoreKeyForIssue(HealthIssueKind.RECENT_SYSTEM_RECLAIM, ""),
                    "近期曾被系统后台回收",
                    "建议核对自启动与多任务卡片锁定",
                    "查看指引"));
        }

        if (detected.isEmpty()) {
            return new HealthSummary(
                    false,
                    "",
                    Collections.<HealthIssue>emptyList(),
                    Collections.<HealthIssue>emptyList());
        }

        List<HealthIssue> activeIssues = new ArrayList<HealthIssue>(detected.size());
        List<HealthIssue> ignoredIssues = new ArrayList<HealthIssue>(detected.size());
        for (int i = 0; i < detected.size(); i++) {
            HealthIssue issue = detected.get(i);
            if (isIssueIgnored(ignoredKeys, issue)) {
                ignoredIssues.add(issue);
            } else {
                activeIssues.add(issue);
            }
        }

        if (activeIssues.isEmpty()) {
            return new HealthSummary(
                    false,
                    "",
                    Collections.<HealthIssue>emptyList(),
                    Collections.unmodifiableList(ignoredIssues));
        }
        String label = String.valueOf(activeIssues.size());
        return new HealthSummary(
                true,
                label,
                Collections.unmodifiableList(activeIssues),
                Collections.unmodifiableList(ignoredIssues));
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
        CarAudioBinding binding = resolveDevice(prefs, vehicleId, brand, isActiveVehicle);
        if (prefs == null || vehicleId == null || vehicleId.trim().isEmpty()) return binding;
        return binding.withDepartureSettings(prefs.getString(UNIFIED_CAR_AUDIO_PREFIX + vehicleId.trim(), ""));
    }

    static void saveDepartureSettings(SharedPreferences prefs, String vehicleId,
                                      GenericKeyCarAudioMonitor.DepartureMode mode, int delaySec) {
        if (prefs == null || vehicleId == null || vehicleId.trim().isEmpty()) return;
        CarAudioBinding settings = new CarAudioBinding("", "", mode, delaySec);
        prefs.edit().putString(UNIFIED_CAR_AUDIO_PREFIX + vehicleId.trim(), settings.departureSettingsJson()).apply();
    }

    private static CarAudioBinding resolveDevice(SharedPreferences prefs, String vehicleId,
                                                 BrandConfig brand, boolean isActiveVehicle) {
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
        return cleanVehicleId.isEmpty() ? clean
                : clean.withDepartureSettings(prefs.getString(UNIFIED_CAR_AUDIO_PREFIX + cleanVehicleId, ""));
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
