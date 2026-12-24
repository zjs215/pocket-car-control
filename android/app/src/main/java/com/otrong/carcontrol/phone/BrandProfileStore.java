package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Isolates and snapshots per-brand configurations (widget bindings, Bluetooth key profiles,
 * unlock plans, confirmation settings, and vehicle preferences) by {@code brandId}, while
 * enforcing a strictly disarmed state whenever switching brands.
 */
final class BrandProfileStore {
    static final String SNAPSHOT_PREFIX = "brandProfile.v1.";

    private static final String BRAND_KEY = "brand";
    private static final String ARMED_CARD_ID = "armedCardId";
    private static final String ARMED_BRAND = "armedBrand";
    private static final String ARMED_PACK_VERSION = "armedPackVersion";
    private static final String ARMED_PACK_SHA256 = "armedPackSha256";
    private static final String MI_HOME_ENABLED = "miHomeVoiceEnabled";
    private static final String GALAXY_MONITORING = "galaxyProximity.monitoring";
    private static final String LYNK_MONITORING = "lynkKeyMonitoringEnabled";
    private static final String GENERIC_MONITORING = GenericKeyAutomation.KEY_MONITORING;
    private static final String GALAXY_WASH_UNTIL = "galaxyWash.until";

    private static final String VEHICLE_NAME = "vehicleName";
    private static final String QUICK_TILES_ENABLED = "quickTilesEnabled";
    private static final String PAUSE_WHILE_CHARGING = "bluetoothKey.pauseWhileCharging";
    private static final String SMART_NETWORK = "bluetoothKey.smartNetwork";
    private static final String NETWORK_SUPPRESSION_ENABLED = "bluetoothKey.networkSuppressionEnabled";
    private static final String NETWORK_SUPPRESSION_SSIDS = "bluetoothKey.networkSuppressionSsids";
    private static final String NETWORK_SUPPRESSION_MIN_DBM = "bluetoothKey.networkSuppressionMinDbm";
    private static final String QUICK_RELOCK = "bluetoothKey.quickRelock";

    private enum KeyType { STRING, BOOLEAN, INT }
    private record PrefKey(String name, KeyType type) {}

    private static final List<PrefKey> SHARED_BRAND_KEYS = List.of(
            new PrefKey(VEHICLE_NAME, KeyType.STRING),
            new PrefKey(QUICK_TILES_ENABLED, KeyType.BOOLEAN),
            new PrefKey(PAUSE_WHILE_CHARGING, KeyType.BOOLEAN),
            new PrefKey(SMART_NETWORK, KeyType.BOOLEAN),
            new PrefKey(NETWORK_SUPPRESSION_ENABLED, KeyType.BOOLEAN),
            new PrefKey(NETWORK_SUPPRESSION_SSIDS, KeyType.STRING),
            new PrefKey(NETWORK_SUPPRESSION_MIN_DBM, KeyType.INT),
            new PrefKey(QUICK_RELOCK, KeyType.BOOLEAN));

    private static final List<PrefKey> GALAXY_KEY_PREFS = List.of(
            new PrefKey("galaxyProximity.card", KeyType.INT),
            new PrefKey("galaxyProximity.signature", KeyType.STRING),
            new PrefKey("galaxyProximity.device", KeyType.STRING),
            new PrefKey("galaxyProximity.deviceName", KeyType.STRING),
            new PrefKey("galaxyProximity.confirmedAddresses", KeyType.STRING),
            new PrefKey("galaxyProximity.reviewedReturnPeers", KeyType.STRING),
            new PrefKey(GalaxyProximity.CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(GalaxyProximity.CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey("galaxyProximity.unlock", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.lock", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.preferNotification", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.sharedWakeOfficial", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.wakeOfficial", KeyType.BOOLEAN),
            new PrefKey(GalaxyProximity.WAKE_OFFICIAL_USER_SET, KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.pocketUnlock", KeyType.INT),
            new PrefKey("galaxyProximity.noticeDismissed", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.nearQuickNotice", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.placeProfiles", KeyType.STRING),
            new PrefKey("galaxyUnlock.defaultDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPocketUnlock", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultLockDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultLockEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPauseWhenPlugged", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPreferNotification", KeyType.BOOLEAN),
            new PrefKey("galaxyWash.minutes", KeyType.INT));

    private static final List<PrefKey> LYNK_KEY_PREFS = List.of(
            new PrefKey("lynkKeyAddress", KeyType.STRING),
            new PrefKey("lynkReviewedPeerName", KeyType.STRING),
            new PrefKey(LynkKeyAutomation.MATCH_MODE, KeyType.STRING),
            new PrefKey("lynkOwnerReviewedAddressesV2", KeyType.STRING),
            new PrefKey("lynkKeyConfirmedAddresses", KeyType.STRING),
            new PrefKey(LynkKeyAutomation.CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(LynkKeyAutomation.CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey("lynkKeyWidgetId", KeyType.INT),
            new PrefKey("lynkKeyWidgetSignature", KeyType.STRING),
            new PrefKey("lynkKeyAutoUnlock", KeyType.BOOLEAN),
            new PrefKey("lynkKeyAutoLock", KeyType.BOOLEAN),
            new PrefKey(LynkKeyAutomation.NEAR_QUICK_NOTICE, KeyType.BOOLEAN),
            new PrefKey(LynkKeyAutomation.NOTICE_DISMISSED, KeyType.BOOLEAN),
            new PrefKey("lynkKeySharedAllowWake", KeyType.BOOLEAN),
            new PrefKey("lynkReviewedKeyAllowWake", KeyType.BOOLEAN),
            new PrefKey("lynkKeyPocketUnlock", KeyType.INT));

    private static final List<PrefKey> LYNK_PLAN_PREFS = List.of(
            new PrefKey("galaxyUnlock.placeProfiles", KeyType.STRING),
            new PrefKey("galaxyUnlock.defaultDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPocketUnlock", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultLockDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultLockEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPauseWhenPlugged", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPreferNotification", KeyType.BOOLEAN));

    private static final List<PrefKey> GENERIC_KEY_PREFS = List.of(
            new PrefKey(GenericKeyAutomation.KEY_ADDRESS, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_NAME, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_MATCH_MODE, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_SERVICE_UUID, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_MANUFACTURER_ID, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_CONFIRMED_ADDRESSES, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_WIDGET_ID, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_UNLOCK, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_LOCK, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_NOTICE_DISMISSED, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_POCKET_UNLOCK, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_PROBE_SENSITIVITY, KeyType.STRING));

    record SwitchResult(boolean preservedPrevious, boolean restoredTarget) {}

    private BrandProfileStore() {}

    static String snapshotKey(String brandId) {
        return SNAPSHOT_PREFIX + brandId;
    }

    static SwitchResult switchBrand(SharedPreferences prefs,
                                    SharedPreferences lynkPlanPrefs,
                                    ModuleSettings modules,
                                    BrandConfig fromBrand,
                                    BrandConfig toBrand) {
        return switchBrand(prefs, lynkPlanPrefs, null, modules, fromBrand, toBrand);
    }

    static SwitchResult switchBrand(SharedPreferences prefs,
                                    SharedPreferences lynkPlanPrefs,
                                    SharedPreferences genericPlanPrefs,
                                    ModuleSettings modules,
                                    BrandConfig fromBrand,
                                    BrandConfig toBrand) {
        boolean preservedPrevious = false;
        if (fromBrand != null && fromBrand != toBrand) {
            saveSnapshot(prefs, lynkPlanPrefs, genericPlanPrefs, fromBrand);
        }
        modules.selectBrand(toBrand, true);
        if (fromBrand != null && fromBrand != toBrand) {
            preservedPrevious = hasSavedProfile(prefs, lynkPlanPrefs, genericPlanPrefs, fromBrand);
        }
        restoreSnapshot(prefs, lynkPlanPrefs, genericPlanPrefs, toBrand);
        boolean restoredTarget = hasSavedProfile(prefs, lynkPlanPrefs, genericPlanPrefs, toBrand);
        return new SwitchResult(preservedPrevious, restoredTarget);
    }

    static void saveSnapshot(SharedPreferences prefs,
                             SharedPreferences lynkPlanPrefs,
                             BrandConfig brand) {
        saveSnapshot(prefs, lynkPlanPrefs, null, brand);
    }

    static void saveSnapshot(SharedPreferences prefs,
                             SharedPreferences lynkPlanPrefs,
                             SharedPreferences genericPlanPrefs,
                             BrandConfig brand) {
        if (prefs == null || brand == null) return;
        try {
            JSONObject root = new JSONObject()
                    .put("schema", 1)
                    .put("brandId", brand.id)
                    .put("shared", captureKeys(prefs, SHARED_BRAND_KEYS))
                    .put("confirmations", captureConfirmations(prefs, brand.id));
            if (prefs.contains(brand.cardsKey)) {
                root.put("cards", prefs.getString(brand.cardsKey, "[]"));
            }
            String oppoKey = oppoVoiceKey(brand);
            if (prefs.contains(oppoKey)) {
                root.put("oppoVoice", prefs.getBoolean(oppoKey, false));
            }
            if (brand == BrandConfig.GALAXY) {
                root.put("brandKeys", captureKeys(prefs, GALAXY_KEY_PREFS));
            } else if (brand == BrandConfig.LYNKCO) {
                root.put("brandKeys", captureKeys(prefs, LYNK_KEY_PREFS));
                if (lynkPlanPrefs != null) {
                    root.put("lynkPlanKeys", captureKeys(lynkPlanPrefs, LYNK_PLAN_PREFS));
                }
            } else {
                root.put("brandKeys", captureKeys(prefs, GENERIC_KEY_PREFS));
                if (genericPlanPrefs != null) {
                    root.put("genericPlanKeys", captureKeys(genericPlanPrefs, LYNK_PLAN_PREFS));
                }
            }
            SharedPreferences.Editor editor = prefs.edit().putString(snapshotKey(brand.id), root.toString());
            applyDisarmedEditor(prefs, editor);
            editor.apply();
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to serialize brand profile snapshot", unexpected);
        }
    }

    static void restoreSnapshot(SharedPreferences prefs,
                                SharedPreferences lynkPlanPrefs,
                                BrandConfig brand) {
        restoreSnapshot(prefs, lynkPlanPrefs, null, brand);
    }

    static void restoreSnapshot(SharedPreferences prefs,
                                SharedPreferences lynkPlanPrefs,
                                SharedPreferences genericPlanPrefs,
                                BrandConfig brand) {
        if (prefs == null || brand == null) return;
        SharedPreferences.Editor editor = prefs.edit();
        JSONObject snapshot = readSnapshot(prefs, brand.id);
        if (snapshot == null) {
            for (PrefKey key : SHARED_BRAND_KEYS) editor.remove(key.name());
            if (brand != BrandConfig.GALAXY && brand != BrandConfig.LYNKCO) {
                for (PrefKey key : GENERIC_KEY_PREFS) editor.remove(key.name());
                if (genericPlanPrefs != null) {
                    SharedPreferences.Editor planEditor = genericPlanPrefs.edit();
                    for (PrefKey key : LYNK_PLAN_PREFS) planEditor.remove(key.name());
                    planEditor.apply();
                }
            }
            applyDisarmedEditor(prefs, editor);
            editor.apply();
            return;
        }
        restoreKeys(editor, snapshot.optJSONObject("shared"), SHARED_BRAND_KEYS, true);
        if (snapshot.has("cards") && !hasNonEmptyJsonArray(prefs.getString(brand.cardsKey, "[]"))) {
            editor.putString(brand.cardsKey, snapshot.optString("cards", "[]"));
        }
        if (snapshot.has("oppoVoice")) {
            editor.putBoolean(oppoVoiceKey(brand), snapshot.optBoolean("oppoVoice", false));
        }
        restoreConfirmations(editor, snapshot.optJSONObject("confirmations"), brand.id);
        if (brand == BrandConfig.GALAXY && snapshot.has("brandKeys")) {
            restoreKeys(editor, snapshot.optJSONObject("brandKeys"), GALAXY_KEY_PREFS, true);
        } else if (brand == BrandConfig.LYNKCO) {
            if (snapshot.has("brandKeys")) {
                restoreKeys(editor, snapshot.optJSONObject("brandKeys"), LYNK_KEY_PREFS, true);
            }
            if (lynkPlanPrefs != null && snapshot.has("lynkPlanKeys")) {
                SharedPreferences.Editor planEditor = lynkPlanPrefs.edit();
                restoreKeys(planEditor, snapshot.optJSONObject("lynkPlanKeys"), LYNK_PLAN_PREFS, true);
                planEditor.apply();
            }
        } else {
            restoreKeys(editor, snapshot.optJSONObject("brandKeys"), GENERIC_KEY_PREFS, true);
            if (genericPlanPrefs != null) {
                SharedPreferences.Editor planEditor = genericPlanPrefs.edit();
                restoreKeys(planEditor, snapshot.optJSONObject("genericPlanKeys"), LYNK_PLAN_PREFS, true);
                planEditor.apply();
            }
        }
        applyDisarmedEditor(prefs, editor);
        editor.apply();
    }

    static boolean hasSavedProfile(SharedPreferences prefs,
                                   SharedPreferences lynkPlanPrefs,
                                   BrandConfig brand) {
        return hasSavedProfile(prefs, lynkPlanPrefs, null, brand);
    }

    static boolean hasSavedProfile(SharedPreferences prefs,
                                   SharedPreferences lynkPlanPrefs,
                                   SharedPreferences genericPlanPrefs,
                                   BrandConfig brand) {
        if (prefs == null || brand == null) return false;
        boolean isCurrentBrand = brand.id.equals(prefs.getString(BRAND_KEY, ""));
        if (isCurrentBrand) {
            return hasLiveBrandSpecificConfig(prefs, lynkPlanPrefs, genericPlanPrefs, brand)
                    || hasLiveNonDefaultSharedSettings(prefs);
        }
        JSONObject snapshot = readSnapshot(prefs, brand.id);
        if (snapshot != null) {
            if (hasNonEmptyJsonArray(snapshot.optString("cards", "[]"))) return true;
            if (snapshot.optBoolean("oppoVoice", false)) return true;
            JSONObject confirmations = snapshot.optJSONObject("confirmations");
            if (confirmations != null && confirmations.length() > 0) return true;
            if (hasMeaningfulBrandKeys(brand, snapshot.optJSONObject("brandKeys"))) return true;
            if (brand == BrandConfig.LYNKCO && hasMeaningfulPlanKeys(snapshot.optJSONObject("lynkPlanKeys"))) {
                return true;
            }
            if (brand != BrandConfig.GALAXY && brand != BrandConfig.LYNKCO
                    && hasMeaningfulPlanKeys(snapshot.optJSONObject("genericPlanKeys"))) {
                return true;
            }
            if (hasNonDefaultSharedSettings(snapshot.optJSONObject("shared"))) return true;
        }
        return hasLiveBrandSpecificConfig(prefs, lynkPlanPrefs, genericPlanPrefs, brand);
    }

    static String brandCenterHint() {
        return "切换品牌会自动保留原品牌配置（含蓝牙钥匙与小组件），切回后可恢复；切换后新品牌默认未启用。";
    }

    static String switchDialogMessage(BrandConfig current, BrandConfig target, boolean targetHasSavedProfile) {
        String currentName = current == null ? "当前品牌" : current.name;
        String targetName = target == null ? "目标品牌" : target.name;
        boolean readOnly = target != null && target.readOnly();
        String preserved = "已保留当前" + currentName + "的配置（含小组件绑定、蓝牙钥匙与车控偏好），切回后可恢复；当前车控与蓝牙钥匙监测将立即暂停。";
        String nextStep = targetHasSavedProfile
                ? "切换到" + targetName + "后将恢复其已保存的配置，但默认处于未启用状态"
                + (readOnly ? "，请核对官方小组件以同步车况。" : "，请核对小组件后手动开启「允许车控」（蓝牙钥匙需手动启用监测）。")
                : "切换到" + targetName + "后默认处于未启用状态，请绑定或核对官方小组件"
                + (readOnly ? "以同步车况。" : "，确认无误后再手动开启「允许车控」。");
        return preserved + "\n\n" + nextStep;
    }

    static String switchResultBanner(BrandConfig previous, BrandConfig target, SwitchResult outcome) {
        String previousName = previous == null ? "原品牌" : previous.name;
        String targetName = target == null ? "新品牌" : target.name;
        boolean readOnly = target != null && target.readOnly();
        if (outcome != null && outcome.restoredTarget()) {
            return "已保留" + previousName + "配置，并恢复" + targetName + "原有配置；当前默认未启用"
                    + (readOnly ? "，请核对小组件车况" : "，请核对小组件后手动开启车控授权");
        }
        return "已保留" + previousName + "配置（切回可恢复）；" + targetName + "默认未启用，请绑定或核对小组件"
                + (readOnly ? "" : "并手动开启授权");
    }

    private static boolean hasLiveBrandSpecificConfig(SharedPreferences prefs,
                                                      SharedPreferences lynkPlanPrefs,
                                                      SharedPreferences genericPlanPrefs,
                                                      BrandConfig brand) {
        if (WearDialConfig.hasSavedBrandConfig(prefs, brand.id)) return true;
        if (MiHomeCustomCommands.hasSavedBrandConfig(prefs, brand.id)) return true;
        if (hasNonEmptyJsonArray(prefs.getString(brand.cardsKey, "[]"))) return true;
        if (prefs.getBoolean(oppoVoiceKey(brand), false)) return true;
        if (captureConfirmations(prefs, brand.id).length() > 0) return true;
        if (brand == BrandConfig.GALAXY) {
            return prefs.contains("galaxyProximity.card")
                    || !prefs.getString("galaxyProximity.device", "").isEmpty()
                    || hasNonEmptyJsonArray(prefs.getString("galaxyUnlock.placeProfiles", "[]"))
                    || prefs.contains("galaxyUnlock.defaultDbm")
                    || prefs.contains("galaxyUnlock.defaultLockDbm")
                    || prefs.getBoolean("galaxyUnlock.defaultPocketUnlock", false);
        }
        if (brand == BrandConfig.LYNKCO) {
            return !prefs.getString("lynkKeyAddress", "").isEmpty()
                    || prefs.contains("lynkKeyWidgetId")
                    || (lynkPlanPrefs != null
                    && (hasNonEmptyJsonArray(lynkPlanPrefs.getString("galaxyUnlock.placeProfiles", "[]"))
                    || lynkPlanPrefs.contains("galaxyUnlock.defaultDbm")
                    || lynkPlanPrefs.contains("galaxyUnlock.defaultLockDbm")
                    || lynkPlanPrefs.getBoolean("galaxyUnlock.defaultPocketUnlock", false)));
        }
        boolean isActiveBrand = brand.id.equals(prefs.getString(BRAND_KEY, ""));
        if (!isActiveBrand) return false;
        return GenericKeyAutomation.readProfile(prefs).isValid()
                || prefs.contains(GenericKeyAutomation.KEY_WIDGET_ID)
                || (genericPlanPrefs != null
                && (hasNonEmptyJsonArray(genericPlanPrefs.getString("galaxyUnlock.placeProfiles", "[]"))
                || genericPlanPrefs.contains("galaxyUnlock.defaultDbm")
                || genericPlanPrefs.contains("galaxyUnlock.defaultLockDbm")
                || genericPlanPrefs.getBoolean("galaxyUnlock.defaultPocketUnlock", false)));
    }

    private static boolean hasLiveNonDefaultSharedSettings(SharedPreferences prefs) {
        try {
            return hasNonDefaultSharedSettings(captureKeys(prefs, SHARED_BRAND_KEYS));
        } catch (JSONException unexpected) {
            return false;
        }
    }

    private static void applyDisarmedEditor(SharedPreferences prefs, SharedPreferences.Editor editor) {
        editor.remove(ARMED_CARD_ID)
                .remove(ARMED_BRAND)
                .remove(ARMED_PACK_VERSION)
                .remove(ARMED_PACK_SHA256)
                .remove(LYNK_MONITORING)
                .remove(GENERIC_MONITORING)
                .remove(GALAXY_WASH_UNTIL)
                .putBoolean(MI_HOME_ENABLED, false);
        if (prefs.contains(GALAXY_MONITORING)) {
            editor.putBoolean(GALAXY_MONITORING, false);
        }
    }

    private static String oppoVoiceKey(BrandConfig brand) {
        return "voice.oppo." + brand.id;
    }

    private static JSONObject readSnapshot(SharedPreferences prefs, String brandId) {
        String raw = prefs.getString(snapshotKey(brandId), "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (JSONException corrupt) {
            return null;
        }
    }

    private static JSONObject captureKeys(SharedPreferences prefs, List<PrefKey> keys) throws JSONException {
        JSONObject captured = new JSONObject();
        for (PrefKey key : keys) {
            if (!prefs.contains(key.name())) continue;
            switch (key.type()) {
                case STRING -> captured.put(key.name(), prefs.getString(key.name(), ""));
                case BOOLEAN -> captured.put(key.name(), prefs.getBoolean(key.name(), false));
                case INT -> captured.put(key.name(), prefs.getInt(key.name(), 0));
            }
        }
        return captured;
    }

    private static void restoreKeys(SharedPreferences.Editor editor,
                                    JSONObject source,
                                    List<PrefKey> keys,
                                    boolean removeMissing) {
        for (PrefKey key : keys) {
            if (source == null || !source.has(key.name())) {
                if (removeMissing) editor.remove(key.name());
                continue;
            }
            switch (key.type()) {
                case STRING -> editor.putString(key.name(), source.optString(key.name(), ""));
                case BOOLEAN -> editor.putBoolean(key.name(), source.optBoolean(key.name(), false));
                case INT -> editor.putInt(key.name(), source.optInt(key.name(), 0));
            }
        }
    }

    private static JSONObject captureConfirmations(SharedPreferences prefs, String brandId) {
        JSONObject confirmations = new JSONObject();
        String prefix = "confirm." + brandId + ".";
        Map<String, ?> all = safeGetAll(prefs);
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.startsWith(prefix) && entry.getValue() instanceof Boolean boolValue) {
                try {
                    confirmations.put(key, boolValue);
                } catch (JSONException ignored) {
                    // Key names and boolean values are always valid JSON properties.
                }
            }
        }
        return confirmations;
    }

    private static void restoreConfirmations(SharedPreferences.Editor editor, JSONObject confirmations, String brandId) {
        if (confirmations == null) return;
        String prefix = "confirm." + brandId + ".";
        Iterator<String> names = confirmations.keys();
        while (names.hasNext()) {
            String key = names.next();
            if (key != null && key.startsWith(prefix)) {
                editor.putBoolean(key, confirmations.optBoolean(key, false));
            }
        }
    }

    private static Map<String, ?> safeGetAll(SharedPreferences prefs) {
        try {
            Map<String, ?> all = prefs.getAll();
            return all == null ? Map.of() : all;
        } catch (UnsupportedOperationException unsupported) {
            return Map.of();
        }
    }

    private static boolean hasMeaningfulBrandKeys(BrandConfig brand, JSONObject brandKeys) {
        if (brandKeys == null || brandKeys.length() == 0) return false;
        if (brand == BrandConfig.GALAXY) {
            return brandKeys.has("galaxyProximity.card")
                    || !brandKeys.optString("galaxyProximity.device", "").isEmpty()
                    || hasNonEmptyJsonArray(brandKeys.optString("galaxyUnlock.placeProfiles", "[]"))
                    || brandKeys.has("galaxyUnlock.defaultDbm")
                    || brandKeys.has("galaxyUnlock.defaultLockDbm")
                    || brandKeys.optBoolean("galaxyUnlock.defaultPocketUnlock", false);
        }
        if (brand == BrandConfig.LYNKCO) {
            return !brandKeys.optString("lynkKeyAddress", "").isEmpty()
                    || brandKeys.has("lynkKeyWidgetId");
        }
        return !brandKeys.optString(GenericKeyAutomation.KEY_ADDRESS, "").isEmpty()
                || !brandKeys.optString(GenericKeyAutomation.KEY_NAME, "").isEmpty()
                || brandKeys.has(GenericKeyAutomation.KEY_WIDGET_ID);
    }

    private static boolean hasMeaningfulPlanKeys(JSONObject planKeys) {
        if (planKeys == null || planKeys.length() == 0) return false;
        return hasNonEmptyJsonArray(planKeys.optString("galaxyUnlock.placeProfiles", "[]"))
                || planKeys.has("galaxyUnlock.defaultDbm")
                || planKeys.has("galaxyUnlock.defaultLockDbm")
                || planKeys.optBoolean("galaxyUnlock.defaultPocketUnlock", false);
    }

    private static boolean hasNonDefaultSharedSettings(JSONObject shared) {
        if (shared == null || shared.length() == 0) return false;
        String vehicleName = GarageApp.normalizeVehicleName(
                shared.optString(VEHICLE_NAME, GarageApp.DEFAULT_VEHICLE_NAME));
        if (!GarageApp.DEFAULT_VEHICLE_NAME.equals(vehicleName)) return true;
        if (shared.optBoolean(QUICK_TILES_ENABLED, false)) return true;
        if (!shared.optBoolean(PAUSE_WHILE_CHARGING, true)) return true;
        if (shared.optBoolean(SMART_NETWORK, false)) return true;
        if (shared.optBoolean(NETWORK_SUPPRESSION_ENABLED, false)) return true;
        if (!shared.optString(NETWORK_SUPPRESSION_SSIDS, "").trim().isEmpty()) return true;
        if (shared.optInt(NETWORK_SUPPRESSION_MIN_DBM, NetworkSuppressionGate.MIN_SUPPRESSION_RSSI_DBM)
                != NetworkSuppressionGate.MIN_SUPPRESSION_RSSI_DBM) {
            return true;
        }
        return shared.optBoolean(QUICK_RELOCK, false);
    }

    private static boolean hasNonEmptyJsonArray(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "[]".equals(trimmed)) return false;
        try {
            return new JSONArray(trimmed).length() > 0;
        } catch (JSONException invalid) {
            return false;
        }
    }
}
