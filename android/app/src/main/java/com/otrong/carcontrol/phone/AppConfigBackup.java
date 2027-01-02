package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, versioned JSON backup and restore serializer for full application configuration
 * (multi-brand profiles, wearable dial studio settings, confirmation policies, Mi Home custom
 * voice commands, Bluetooth key geofence/threshold plans, home card display preferences,
 * installed signed {@code .brandpack} envelopes, and custom cutout car images).
 *
 * <p>Safety & cross-device invariants:
 * <ul>
 *   <li>Strips device-bound {@code AppWidgetId} bindings ({@code *Cards}, {@code *.card},
 *       {@code *WidgetId}) from both active preferences and inactive {@code brandProfile.v1.*}
 *       snapshots so restored devices never reference stale {@code AppWidgetHost} IDs.</li>
 *   <li>Strips live-actuation / armed flags ({@code armed*}, {@code miHomeVoiceEnabled},
 *       {@code *monitoring}, {@code galaxyWash.until}) so every restored profile starts safely
 *       in the {@code disarmed} state until the owner binds and verifies their official widget.</li>
 *   <li>Excludes pairing secrets ({@code zeppWear.*}) and transient runtime logs ({@code uiEvents},
 *       {@code exitDiag.*}).</li>
 * </ul>
 */
final class AppConfigBackup {
    static final String FORMAT_ID = "pocket-car-control-config-backup";
    static final int CURRENT_SCHEMA_VERSION = 1;
    static final int MAX_BACKUP_BYTES = 4 * 1024 * 1024;
    static final int MAX_CUSTOM_IMAGE_BYTES = 256 * 1024;

    private static final Set<String> EXCLUDED_GARAGE_EXACT_KEYS = Set.of(
            "uiEvents",
            "armedCardId",
            "armedBrand",
            "armedPackVersion",
            "armedPackSha256",
            "armedCardSignature",
            "miHomeVoiceEnabled",
            "galaxyProximity.monitoring",
            GalaxyProximity.RESUME_ON_ARM,
            "lynkKeyMonitoringEnabled",
            LynkKeyAutomation.RESUME_ON_ARM,
            GenericKeyAutomation.KEY_MONITORING,
            GenericKeyAutomation.KEY_RESUME_ON_ARM,
            GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK,
            "galaxyWash.until",
            "cards",
            "geelyCards",
            "lynkCards",
            "zeekrCards",
            "galaxyProximity.card",
            "lynkKeyWidgetId",
            GenericKeyAutomation.KEY_WIDGET_ID,
            "wearableThemeFollowToken",
            "wearableThemeRetryToken",
            "installedWearVersion",
            "installedWearChannel",
            BlueOsWatchLink.PREF_ADDRESS,
            BlueOsWatchLink.PREF_NAME,
            BlueOsWatchLink.PREF_BLE_ADDRESS
    );

    private static final List<String> EXCLUDED_GARAGE_PREFIXES = List.of(
            "externalCards.",
            "brandPack.cards.",
            "zeppWear.",
            "exitDiag."
    );

    record BrandPackItem(String id, byte[] envelopeBytes) {}
    record CustomImageItem(String brandId, byte[] pngBytes) {}

    record ParsedBackup(
            int schemaVersion,
            long createdAtMs,
            String appVersionName,
            Map<String, Object> garagePrefs,
            Map<String, Object> lynkPlanPrefs,
            Map<String, Object> genericPlanPrefs,
            Map<String, Object> homeDisplayPrefs,
            List<BrandPackItem> brandPacks,
            List<CustomImageItem> customImages) {

        int configuredBrandProfileCount() {
            int v2Count = 0;
            int v1Count = 0;
            String activeBrand = garagePrefs.get("brand") instanceof String s ? s.trim() : "";
            for (String key : garagePrefs.keySet()) {
                if (VehicleProfileStore.isVehicleRecordKey(key)) {
                    v2Count++;
                } else if (key.startsWith(BrandProfileStore.SNAPSHOT_PREFIX)) {
                    v1Count++;
                }
            }
            if (v2Count > 0) {
                return v2Count;
            }
            if (!activeBrand.isEmpty() && !garagePrefs.containsKey(BrandProfileStore.snapshotKey(activeBrand))) {
                v1Count++;
            }
            return Math.max(v1Count, activeBrand.isEmpty() ? 0 : 1);
        }
    }

    private AppConfigBackup() {}

    static boolean shouldIncludeGaragePrefKey(String key) {
        if (key == null || key.isBlank()) return false;
        if (EXCLUDED_GARAGE_EXACT_KEYS.contains(key)) return false;
        for (String prefix : EXCLUDED_GARAGE_PREFIXES) {
            if (key.startsWith(prefix)) return false;
        }
        return true;
    }

    static String sanitizeBrandProfileSnapshotJson(String rawSnapshotJson) {
        if (rawSnapshotJson == null || rawSnapshotJson.isBlank()) return "";
        try {
            JSONObject snapshot = new JSONObject(rawSnapshotJson);
            snapshot.remove("cards");
            JSONObject brandKeys = snapshot.optJSONObject("brandKeys");
            if (brandKeys != null) {
                brandKeys.remove("galaxyProximity.card");
                brandKeys.remove("lynkKeyWidgetId");
                brandKeys.remove(GenericKeyAutomation.KEY_WIDGET_ID);
            }
            return snapshot.toString();
        } catch (JSONException corrupt) {
            return "";
        }
    }

    static byte[] serializeBackup(long createdAtMs,
                                  String appVersionName,
                                  int appVersionCode,
                                  Map<String, ?> garagePrefs,
                                  Map<String, ?> lynkPlanPrefs,
                                  Map<String, ?> genericPlanPrefs,
                                  Map<String, ?> homeDisplayPrefs,
                                  List<BrandPackItem> brandPacks,
                                  List<CustomImageItem> customImages) throws IOException {
        try {
            JSONObject root = new JSONObject();
            root.put("format", FORMAT_ID);
            root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
            root.put("createdAtMs", createdAtMs);
            root.put("appVersionName", appVersionName == null ? "" : appVersionName);
            root.put("appVersionCode", appVersionCode);

            root.put("garagePrefs", encodePrefsMap(garagePrefs, true));
            root.put("lynkPlanPrefs", encodePrefsMap(lynkPlanPrefs, false));
            root.put("genericPlanPrefs", encodePrefsMap(genericPlanPrefs, false));
            root.put("homeDisplayPrefs", encodePrefsMap(homeDisplayPrefs, false));

            Base64.Encoder encoder = Base64.getEncoder();
            JSONArray packsArray = new JSONArray();
            if (brandPacks != null) {
                for (BrandPackItem item : brandPacks) {
                    if (item == null || item.id() == null || item.envelopeBytes() == null
                            || item.envelopeBytes().length == 0) {
                        continue;
                    }
                    packsArray.put(new JSONObject()
                            .put("id", item.id())
                            .put("envelopeBase64", encoder.encodeToString(item.envelopeBytes())));
                }
            }
            root.put("brandPacks", packsArray);

            JSONArray imagesArray = new JSONArray();
            if (customImages != null) {
                for (CustomImageItem img : customImages) {
                    if (img == null || img.brandId() == null || img.pngBytes() == null
                            || img.pngBytes().length == 0
                            || img.pngBytes().length > MAX_CUSTOM_IMAGE_BYTES) {
                        continue;
                    }
                    imagesArray.put(new JSONObject()
                            .put("brandId", CustomCarImageStore.safeBrandId(img.brandId()))
                            .put("pngBase64", encoder.encodeToString(img.pngBytes())));
                }
            }
            root.put("customCarImages", imagesArray);

            byte[] bytes = root.toString(2).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BACKUP_BYTES) {
                throw new IOException("备份数据体积超出上限（4 MB）");
            }
            return bytes;
        } catch (JSONException unexpected) {
            throw new IOException("生成配置备份失败：" + unexpected.getMessage(), unexpected);
        }
    }

    static ParsedBackup parseBackup(byte[] rawBytes) throws IOException {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new IOException("备份文件为空");
        }
        if (rawBytes.length > MAX_BACKUP_BYTES) {
            throw new IOException("备份文件超过 4 MB 安全上限");
        }
        try {
            String text = new String(rawBytes, StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
                text = text.substring(1);
            }
            JSONObject root = new JSONObject(text);
            String format = root.optString("format", "");
            if (!FORMAT_ID.equals(format)) {
                throw new IOException("不是有效的口袋车控配置备份文件（若为用车账本 CSV，请在「账本管理」中导入）");
            }
            int schema = root.optInt("schemaVersion", -1);
            if (schema < 1 || schema > CURRENT_SCHEMA_VERSION) {
                throw new IOException("备份文件版本不受支持（schemaVersion=" + schema + "），请先升级口袋车控到最新版");
            }

            Map<String, Object> garage = decodePrefsMap(root.optJSONObject("garagePrefs"), true);
            Map<String, Object> lynkPlan = decodePrefsMap(root.optJSONObject("lynkPlanPrefs"), false);
            Map<String, Object> genericPlan = decodePrefsMap(root.optJSONObject("genericPlanPrefs"), false);
            Map<String, Object> homeDisplay = decodePrefsMap(root.optJSONObject("homeDisplayPrefs"), false);

            Base64.Decoder decoder = Base64.getDecoder();
            List<BrandPackItem> packs = new ArrayList<>();
            JSONArray packsArray = root.optJSONArray("brandPacks");
            if (packsArray != null) {
                if (packsArray.length() > BrandCatalog.MAX_BRANDS) {
                    throw new IOException("备份内包含的品牌适配包数量超出上限");
                }
                for (int i = 0; i < packsArray.length(); i++) {
                    JSONObject item = packsArray.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("id", "").trim();
                    String b64 = item.optString("envelopeBase64", "").trim();
                    if (id.isEmpty() || b64.isEmpty()) continue;
                    byte[] envelope = decoder.decode(b64);
                    if (envelope.length > BrandPackStore.MAX_BYTES) {
                        throw new IOException("备份内品牌包 " + id + " 超过大小限制");
                    }
                    // Verify ECDSA P-256 signature upfront before mutating any state.
                    BrandPack verified = BrandPackStore.verified(envelope);
                    if (!id.equals(verified.id())) {
                        throw new IOException("备份内品牌包标识与签名内容不一致：" + id);
                    }
                    packs.add(new BrandPackItem(id, envelope));
                }
            }

            List<CustomImageItem> images = new ArrayList<>();
            JSONArray imagesArray = root.optJSONArray("customCarImages");
            if (imagesArray != null) {
                if (imagesArray.length() > BrandCatalog.MAX_BRANDS) {
                    throw new IOException("备份内自定义车图数量超出上限");
                }
                for (int i = 0; i < imagesArray.length(); i++) {
                    JSONObject item = imagesArray.optJSONObject(i);
                    if (item == null) continue;
                    String brandId = CustomCarImageStore.safeBrandId(item.optString("brandId", ""));
                    String b64 = item.optString("pngBase64", "").trim();
                    if (b64.isEmpty()) continue;
                    byte[] png = decoder.decode(b64);
                    if (png.length == 0 || png.length > MAX_CUSTOM_IMAGE_BYTES) {
                        throw new IOException("备份内自定义车图大小无效：" + brandId);
                    }
                    images.add(new CustomImageItem(brandId, png));
                }
            }

            return new ParsedBackup(
                    schema,
                    root.optLong("createdAtMs", 0L),
                    root.optString("appVersionName", ""),
                    garage,
                    lynkPlan,
                    genericPlan,
                    homeDisplay,
                    List.copyOf(packs),
                    List.copyOf(images));
        } catch (JSONException | IllegalArgumentException invalid) {
            throw new IOException("备份文件格式损坏或无法解析", invalid);
        }
    }

    static byte[] readBoundedStream(InputStream in) throws IOException {
        if (in == null) throw new IOException("无法读取备份文件");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > MAX_BACKUP_BYTES) {
                throw new IOException("备份文件超过 4 MB 安全上限");
            }
            out.write(buf, 0, n);
        }
        if (out.size() == 0) throw new IOException("备份文件为空");
        return out.toByteArray();
    }

    static void applyRestoredGaragePrefs(SharedPreferences target, Map<String, Object> restored) {
        if (target == null) return;
        SharedPreferences.Editor editor = target.edit();
        Map<String, ?> existing = safeAll(target);
        for (String key : existing.keySet()) {
            // Preserve local runtime logs and existing local pairing tokens; reset everything else.
            if ("uiEvents".equals(key) || key.startsWith("zeppWear.") || key.startsWith("exitDiag.")) {
                continue;
            }
            editor.remove(key);
        }
        putTypedEntries(editor, restored);
        // Enforce mandatory disarmed post-restore state.
        editor.remove("armedCardId")
                .remove("armedBrand")
                .remove("armedCardSignature")
                .remove("armedPackVersion")
                .remove("armedPackSha256")
                .remove(GalaxyProximity.RESUME_ON_ARM)
                .remove("lynkKeyMonitoringEnabled")
                .remove(LynkKeyAutomation.RESUME_ON_ARM)
                .remove(GenericKeyAutomation.KEY_MONITORING)
                .remove(GenericKeyAutomation.KEY_RESUME_ON_ARM)
                .remove(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK)
                .remove("galaxyWash.until")
                .putBoolean("miHomeVoiceEnabled", false)
                .putBoolean("galaxyProximity.monitoring", false);
        editor.apply();
    }

    static void applyRestoredSecondaryPrefs(SharedPreferences target, Map<String, Object> restored) {
        if (target == null) return;
        SharedPreferences.Editor editor = target.edit().clear();
        putTypedEntries(editor, restored);
        editor.apply();
    }

    private static void putTypedEntries(SharedPreferences.Editor editor, Map<String, Object> entries) {
        if (entries == null) return;
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (key == null || val == null) continue;
            if (val instanceof String s) editor.putString(key, s);
            else if (val instanceof Boolean b) editor.putBoolean(key, b);
            else if (val instanceof Integer i) editor.putInt(key, i);
            else if (val instanceof Long l) editor.putLong(key, l);
            else if (val instanceof Float f) editor.putFloat(key, f);
        }
    }

    private static JSONObject encodePrefsMap(Map<String, ?> map, boolean filterGarageRules) throws JSONException {
        JSONObject out = new JSONObject();
        if (map == null || map.isEmpty()) return out;
        List<String> keys = new ArrayList<>(map.keySet());
        Collections.sort(keys);
        for (String key : keys) {
            if (key == null) continue;
            if (filterGarageRules && !shouldIncludeGaragePrefKey(key)) continue;
            Object value = map.get(key);
            if (value == null) continue;
            if (filterGarageRules && key.startsWith(BrandProfileStore.SNAPSHOT_PREFIX) && value instanceof String s) {
                String cleaned = sanitizeBrandProfileSnapshotJson(s);
                if (cleaned.isEmpty()) continue;
                value = cleaned;
            }
            if (filterGarageRules && VehicleProfileStore.isVehicleRecordKey(key) && value instanceof String s) {
                String cleaned = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(s);
                if (cleaned.isEmpty()) continue;
                value = cleaned;
            }
            JSONObject typed = encodeTypedValue(value);
            if (typed != null) out.put(key, typed);
        }
        return out;
    }

    private static JSONObject encodeTypedValue(Object value) throws JSONException {
        if (value instanceof String s) return new JSONObject().put("t", "s").put("v", s);
        if (value instanceof Boolean b) return new JSONObject().put("t", "b").put("v", b.booleanValue());
        if (value instanceof Integer i) return new JSONObject().put("t", "i").put("v", i.intValue());
        if (value instanceof Long l) return new JSONObject().put("t", "l").put("v", l.longValue());
        if (value instanceof Float f) {
            if (Float.isNaN(f) || Float.isInfinite(f)) return null;
            return new JSONObject().put("t", "f").put("v", f.doubleValue());
        }
        return null;
    }

    private static Map<String, Object> decodePrefsMap(JSONObject obj, boolean filterGarageRules) throws JSONException {
        Map<String, Object> out = new LinkedHashMap<>();
        if (obj == null) return out;
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key == null || key.isBlank()) continue;
            if (filterGarageRules && !shouldIncludeGaragePrefKey(key)) continue;
            JSONObject entry = obj.optJSONObject(key);
            if (entry == null) continue;
            String type = entry.optString("t", "");
            Object val = switch (type) {
                case "s" -> entry.optString("v", "");
                case "b" -> entry.getBoolean("v");
                case "i" -> entry.getInt("v");
                case "l" -> entry.getLong("v");
                case "f" -> (float) entry.getDouble("v");
                default -> null;
            };
            if (val == null) continue;
            if (filterGarageRules && key.startsWith(BrandProfileStore.SNAPSHOT_PREFIX) && val instanceof String s) {
                String cleaned = sanitizeBrandProfileSnapshotJson(s);
                if (cleaned.isEmpty()) continue;
                val = cleaned;
            }
            if (filterGarageRules && VehicleProfileStore.isVehicleRecordKey(key) && val instanceof String s) {
                String cleaned = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(s);
                if (cleaned.isEmpty()) continue;
                val = cleaned;
            }
            out.put(key, val);
        }
        return out;
    }

    static Map<String, ?> safeAll(SharedPreferences prefs) {
        if (prefs == null) return Map.of();
        try {
            Map<String, ?> all = prefs.getAll();
            return all == null ? Map.of() : all;
        } catch (UnsupportedOperationException unsupported) {
            return Map.of();
        }
    }
}
