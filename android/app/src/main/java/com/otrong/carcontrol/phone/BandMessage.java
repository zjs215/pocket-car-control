package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;
import com.otrong.carcontrol.protocol.WatchFraming;
import com.otrong.carcontrol.wear.WearDeviceClassifier;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.regex.Pattern;

record BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                   String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                   boolean supportsWaitingUnlock,
                   Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync,
                   String bandApp, boolean lite, String vehicleId,
                   WatchSelfUpdateHello watchSelfUpdate,
                   WatchUpdateRequest watchUpdateRequest,
                   WatchUpdateProgress watchUpdateProgress,
                   String screenForm) {
    record ThemeAssetRequest(String id, int version, Asset role, int index) {}
    record WatchSelfUpdateHello(int bandCode, String platform, boolean canInstall, boolean wifiOnly) {}
    record WatchUpdateRequest(String mode, String bandApp, int bandCode, long resumeOffset, long targetVersionCode,
                              String requestId, String targetSha, boolean wifiOnly) {}
    record WatchUpdateProgress(String state, int percent, int bandCode, boolean canInstall,
                               String message, String targetVersion, long targetCode, String requestId) {}

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                boolean supportsWaitingUnlock,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync,
                String bandApp, boolean lite, String vehicleId,
                WatchSelfUpdateHello watchSelfUpdate,
                WatchUpdateRequest watchUpdateRequest,
                WatchUpdateProgress watchUpdateProgress) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                supportsWaitingUnlock, themeDay, themeAsset, themeSync, bandApp, lite, vehicleId,
                watchSelfUpdate, watchUpdateRequest, watchUpdateProgress, "");
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                boolean supportsWaitingUnlock,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync,
                String bandApp, boolean lite, String vehicleId) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                supportsWaitingUnlock, themeDay, themeAsset, themeSync, bandApp, lite, vehicleId,
                null, null, null, "");
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                boolean supportsWaitingUnlock,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync,
                String bandApp, boolean lite) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                supportsWaitingUnlock, themeDay, themeAsset, themeSync, bandApp, lite, "");
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync,
                String bandApp, boolean lite) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                false, themeDay, themeAsset, themeSync, bandApp, lite);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync, String bandApp) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                themeDay, themeAsset, themeSync, bandApp, false);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                Boolean themeDay, ThemeAssetRequest themeAsset, WearThemeSync.Report themeSync) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck,
                themeDay, themeAsset, themeSync, "", false);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck,
                Boolean themeDay) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck, themeDay, null, null, "", false);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand, BandDisplay bandDisplay, boolean compactAck) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, bandDisplay, compactAck, null);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction,
                String imageHash, int imageIndex, String brand) {
        this(id, type, action, token, direction, imageHash, imageIndex, brand, null, false, null);
    }

    BandMessage(String id, String type, CarAction action, String token, ControlDirection direction) {
        this(id, type, action, token, direction, "", -1, "");
    }

    static final int MAX_BYTES = WatchFraming.MAX_FRAME_BYTES;
    static final String COMPACT_EXECUTE_ACK = "compact_execute_ack";
    static final String WAITING_UNLOCK_FEATURE = "waiting_unlock";
    static final String CANCEL_ACK_FEATURE = "cancel_ack";
    static final String LOCKED_QUEUE_CANCEL_TOKEN = "00000000-0000-4000-8000-6c6f636b6564";
    static final String WATCH_APK_RELAY_FEATURE = "watch_apk_relay";
    static final String WATCH_UPDATE_OFFER_TYPE = "watch_update_offer";
    static final String WATCH_UPDATE_REQUEST_TYPE = "watch_update_request";
    static final String WATCH_UPDATE_PROGRESS_TYPE = "watch_update_progress";
    static final String PLATFORM_ANDROID_WATCH = "android_watch";

    boolean wantsCancelAck() {
        return "cancel".equals(type) && compactAck;
    }

    static final String CONTROL_ICONS_FEATURE = "control_icons";
    static final String THEME_ASSET_FEATURE = "theme_asset";
    static final String OPEN_PHONE_FEATURE = "open_phone";
    static final String SWITCH_VEHICLE_FEATURE = WearVehicleSwitchProtocol.FEATURE;
    static final String CONFIRM_VEHICLE_SWITCH_FEATURE = WearVehicleSwitchProtocol.TYPE_CONFIRM_VEHICLE_SWITCH;
    static final String TRIGGER_DIALOG = "dialog";
    static final String TRIGGER_LONG_PRESS = "long_press";

    static String normalizeTrigger(String mode) {
        return TRIGGER_LONG_PRESS.equals(mode) ? TRIGGER_LONG_PRESS : TRIGGER_DIALOG;
    }

    static String configPush(String trigger, boolean haptics) throws JSONException {
        return configPush(trigger, haptics, null);
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial) throws JSONException {
        return configPush(trigger, haptics, dial, "", "");
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial,
                             String brandId, String brandName) throws JSONException {
        return configPush(trigger, haptics, dial, brandId, brandName, null);
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial,
                             String brandId, String brandName, JSONObject theme) throws JSONException {
        return configPush(trigger, haptics, dial, brandId, brandName, theme, null);
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial,
                             String brandId, String brandName, JSONObject theme,
                             JSONObject bandDisplay) throws JSONException {
        return configPush(trigger, haptics, dial, brandId, brandName, theme, bandDisplay, "");
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial,
                             String brandId, String brandName, JSONObject theme,
                             JSONObject bandDisplay, String vehicleId) throws JSONException {
        return configPush(trigger, haptics, dial, brandId, brandName, theme, bandDisplay, vehicleId, "");
    }

    static String configPush(String trigger, boolean haptics, JSONObject dial,
                             String brandId, String brandName, JSONObject theme,
                             JSONObject bandDisplay, String vehicleId, String vehicleName) throws JSONException {
        JSONObject payload = envelope("cfg_" + Long.toString(System.currentTimeMillis(), 36), "config")
                .put("trigger", normalizeTrigger(trigger))
                .put("haptics", haptics);
        if (brandId != null && !brandId.isEmpty()) payload.put("brand", brandId);
        if (brandName != null && !brandName.isEmpty()) payload.put("brandName", brandName);
        if (vehicleId != null && !vehicleId.isEmpty()) payload.put("vehicleId", vehicleId);
        if (vehicleName != null && !vehicleName.trim().isEmpty()) {
            payload.put("vehicleName", vehicleName.trim());
            if (!fits(payload.toString())) {
                payload.remove("vehicleName");
            }
        }
        if (dial != null) {
            payload.put("dial", dial);
            if (!fits(payload.toString()) && payload.remove("vehicleName") != null && !fits(payload.toString())) {
                payload.remove("dial");
            }
        }
        if (bandDisplay != null) {
            payload.put("bandDisplay", bandDisplay);
            if (!fits(payload.toString())) {
                payload.remove("bandDisplay");
            }
        }
        if (theme != null) {
            payload.put("theme", theme);
            String withTheme = payload.toString();
            if (fits(withTheme)) return withTheme;
            payload.remove("theme");
        }
        return payload.toString();
    }

    private static final Pattern THEME_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{6,48}");
    private static final Pattern HASH = Pattern.compile("[a-zA-Z0-9_-]{6,32}");
    private static final Pattern UPDATE_PROGRESS_STATE = Pattern.compile("[a-z0-9_]{2,32}");
    private static final int VERSION = 1;

    interface ReplyBuilder {
        JSONObject build() throws JSONException;
    }

    static BandMessage decode(byte[] data) throws JSONException {
        if (data == null || data.length == 0 || data.length > MAX_BYTES) return null;
        JSONObject input = new JSONObject(new String(data, StandardCharsets.UTF_8));
        if (input.optInt("v") != VERSION) return null;

        String type = input.optString("type");
        String id = input.optString("id");
        boolean allowOptionalId = WATCH_UPDATE_REQUEST_TYPE.equals(type) || WATCH_UPDATE_PROGRESS_TYPE.equals(type);
        if (allowOptionalId) {
            if (input.has("id") && !id.isEmpty() && !ID.matcher(id).matches()) return null;
            if (id.isEmpty()) {
                id = WATCH_UPDATE_REQUEST_TYPE.equals(type) ? "wupd_req" : "wupd_prg";
            }
        } else if (!ID.matcher(id).matches()) {
            return null;
        }

        String updateId = input.optString("requestId", "");
        if (allowOptionalId && !updateId.isEmpty() && !ID.matcher(updateId).matches()) return null;
        CarAction action = CarAction.fromId(input.optString("action"));
        String token = input.optString("token");
        String controlVehicleId = "";
        if (("prepare".equals(type) || "execute".equals(type)) && input.has("vehicleId")) {
            if (!(input.opt("vehicleId") instanceof String rawId)
                    || !WearVehicleSwitchProtocol.isValidVehicleId(rawId)) return null;
            controlVehicleId = rawId.trim();
        }
        switch (type) {
            case "hello":
                String rawBandApp = input.optString("bandApp", "").trim();
                String validBandApp = AppUpdater.isVersion(rawBandApp) ? rawBandApp : "";
                boolean isLite = Boolean.TRUE.equals(input.opt("lite"));
                String screenForm = WearDeviceClassifier.ScreenFormFactor
                        .fromWireToken(input.optString("screen", "")).wireToken;
                WatchSelfUpdateHello suHello = parseWatchSelfUpdateHello(input);
                return new BandMessage(id, type, null, "", null, "", -1, "", null, false,
                        false, null, null, null, validBandApp, isLite, "", suHello, null, null, screenForm);
            case WATCH_UPDATE_REQUEST_TYPE:
                String mode = input.optString("mode", "").trim();
                if (!"query_offer".equals(mode) && !"prepare_and_relay".equals(mode)
                        && !"prepare_wifi".equals(mode) && !"set_preference".equals(mode)) return null;
                String sha = input.optString("targetSha", "");
                if (!sha.isEmpty() && !sha.matches("[0-9a-f]{64}")) return null;
                boolean wifiOnly = "prepare_wifi".equals(mode) || "PHONE_WIFI".equals(input.optString("transferMode"));
                String reqBandApp = input.optString("bandApp", "").trim();
                if (!AppUpdater.isVersion(reqBandApp)) reqBandApp = "";
                int reqCode = Math.max(0, input.optInt("bandCode", 0));
                long resumeOffset = input.optLong("resumeOffset", 0L);
                if (resumeOffset < 0L || resumeOffset > WatchBulkSppRelay.MAX_APK_BYTES) return null;
                long targetVc = Math.max(0L, input.optLong("targetVersionCode", 0L));
                return new BandMessage(id, type, null, "", null, "", -1, "", null, false,
                        false, null, null, null, reqBandApp, false, "", null,
                        new WatchUpdateRequest(mode, reqBandApp, reqCode, resumeOffset, targetVc, updateId, sha, wifiOnly), null, "");
            case WATCH_UPDATE_PROGRESS_TYPE:
                String state = input.optString("state", "").trim();
                if (!UPDATE_PROGRESS_STATE.matcher(state).matches()) return null;
                int pct = Math.max(0, Math.min(100, input.optInt("percent", 0)));
                int prgCode = Math.max(0, input.optInt("bandCode", 0));
                boolean canInstall = Boolean.TRUE.equals(input.opt("canInstall"));
                String prgMsg = input.optString("message", "").trim();
                if (prgMsg.length() > 200) prgMsg = prgMsg.substring(0, 200);
                String targetVer = input.optString("targetVersion", "").trim();
                if (!AppUpdater.isVersion(targetVer)) targetVer = "";
                long targetCode = Math.max(0L, input.optLong("targetCode", 0L));
                return new BandMessage(id, type, null, "", null, "", -1, "", null, false,
                        false, null, null, null, "", false, "", null, null,
                        new WatchUpdateProgress(state, pct, prgCode, canInstall, prgMsg, targetVer, targetCode, updateId), "");
            case "refresh", OPEN_PHONE_FEATURE: return new BandMessage(id, type, null, "", null);
            case SWITCH_VEHICLE_FEATURE, CONFIRM_VEHICLE_SWITCH_FEATURE:
                String targetVehicleId = input.optString("vehicleId", "").trim();
                if (!WearVehicleSwitchProtocol.isValidVehicleId(targetVehicleId)) return null;
                return new BandMessage(id, type, null, "", null, "", -1, "", null, false,
                        false, null, null, null, "", false, targetVehicleId);
            case "status": return new BandMessage(id, type, null, "", null, "", -1, "",
                    BandDisplay.parse(input.optJSONObject("bandDisplay")), false,
                    input.has("themeDay") ? Boolean.valueOf(input.optBoolean("themeDay")) : null, null,
                    WearThemeSync.parse(input.optJSONArray(WearThemeSync.FIELD)));
            case "prepare":
                if (action == null) return null;
                String desired = input.optString("controlDirection");
                String lockState = input.optString("lockState");
                String windowDirection = input.optString("windowDirection");
                if (!lockState.isEmpty()) {
                    ControlDirection legacy = ControlDirection.forLockState(lockState);
                    if (action != CarAction.LOCK || legacy == null
                            || (!desired.isEmpty() && !legacy.id.equals(desired))) return null;
                    desired = legacy.id;
                }
                if (!windowDirection.isEmpty()) {
                    if (!action.isWindow() || (!desired.isEmpty() && !windowDirection.equals(desired))) return null;
                    desired = windowDirection;
                }
                ControlDirection direction = ControlDirection.fromId(desired);
                if (!desired.isEmpty() && !action.acceptsDirection(direction)) return null;
                return new BandMessage(id, type, action, "", direction, "", -1, input.optString("brand"),
                        null, false, false, null, null, null, "", false, controlVehicleId);
            case "execute":
                return action == null || token.length() != 36 ? null
                        : new BandMessage(id, type, action, token, null, "", -1, "", null,
                        Boolean.TRUE.equals(input.opt("compactAck")),
                        Boolean.TRUE.equals(input.opt("supportsWaitingUnlock")),
                        null, null, null, "", false, controlVehicleId);
            case "cancel":
                return token.length() != 36 ? null
                        : new BandMessage(id, type, null, token, null, "", -1, "", null,
                        Boolean.TRUE.equals(input.opt("ack")) || Boolean.TRUE.equals(input.opt("compactAck")));
            case THEME_ASSET_FEATURE:
                String themeId = input.optString("themeId");
                int revision = input.optInt("version", -1);
                int chunk = input.optInt("index", -1);
                Asset role = Asset.fromKey(input.optString("role"));
                if (!THEME_ID.matcher(themeId).matches() || revision < 1 || role == null || chunk < 0 || chunk >= 250) return null;
                return new BandMessage(id, type, null, "", null, "", -1, "", null, false, null,
                        new ThemeAssetRequest(themeId, revision, role, chunk), null);
            case "car_image", "control_icon":
                String hash = input.optString("hash");
                int index = input.optInt("index", -1);
                int maxIndex = "control_icon".equals(type) ? ControlIcons.MAX_CHUNKS : 200;
                if (!HASH.matcher(hash).matches() || index < 0 || index > maxIndex) return null;
                return new BandMessage(id, type, null, "", null, hash, index, "");
            default: return null;
        }
    }

    private static WatchSelfUpdateHello parseWatchSelfUpdateHello(JSONObject input) {
        JSONObject su = input.optJSONObject("selfUpdate");
        if (su == null || su.optInt("v") != 1) return null;
        int code = Math.max(0, input.optInt("bandCode", 0));
        String platform = input.optString("platform", "").trim();
        boolean canInstall = Boolean.TRUE.equals(su.opt("canInstall"));
        return new WatchSelfUpdateHello(code, platform, canInstall, "PHONE_WIFI".equals(su.optString("transferMode")));
    }

    static JSONObject reply(String id, String status, String message) throws JSONException {
        return envelope(id, "reply")
                .put("status", status).put("message", message);
    }

    static JSONObject carImageReply(String id, String hash, int index, int total, String data) throws JSONException {
        return envelope(id, "car_image_reply")
                .put("hash", hash).put("index", index).put("total", total).put("data", data);
    }

    static JSONObject controlIconReply(String id, String hash, int index, int total, String data) throws JSONException {
        return envelope(id, "control_icon_reply")
                .put("hash", hash).put("index", index).put("total", total).put("data", data);
    }

    static JSONObject themeAssetReply(String id, String sha256, int bytes, int index, int total, String data) throws JSONException {
        return envelope(id, "theme_asset_reply").put("sha256", sha256).put("bytes", bytes)
                .put("index", index).put("total", total).put("data", data);
    }

    static JSONObject executeAck(String id, String status, String message) throws JSONException {
        return executeAck(id, status, message, 0L, 0L);
    }

    static JSONObject executeAck(String id, String status, String message, long remainingMs, long queueId)
            throws JSONException {
        JSONObject ack = envelope(id, "execute_ack").put("status", status).put("message", message);
        if (WAITING_UNLOCK_FEATURE.equals(status) && remainingMs > 0L) {
            ack.put("remainingMs", remainingMs);
            if (queueId > 0L) ack.put("queueId", queueId);
        }
        return ack;
    }

    static JSONObject cancelAck(String id, String status, String message, long queueId) throws JSONException {
        JSONObject ack = envelope(id, "cancel_ack").put("status", status).put("message", message);
        if (queueId > 0L) ack.put("queueId", queueId);
        return ack;
    }

    static JSONObject helloReply(String id, String phoneApp) throws JSONException {
        return envelope(id, "hello-reply").put("phoneApp", phoneApp).put("protocol", VERSION)
                .put("features", new JSONArray().put("confirm").put("cancel").put("refresh").put("car_image")
                        .put(ThemeConfig.FEATURE).put(BandDisplay.FEATURE).put(CONTROL_ICONS_FEATURE).put(THEME_ASSET_FEATURE).put(OPEN_PHONE_FEATURE));
    }

    static String encodeReply(String id, ReplyBuilder builder, Consumer<Exception> onError) {
        return encodeReply(id, builder, onError, () -> {});
    }

    static String encodeReply(String id, ReplyBuilder builder, Consumer<Exception> onError, Runnable onFallback) {
        try {
            JSONObject reply = builder.build();
            String text = reply.toString();
            if (fits(text)) return text;
            JSONObject reading = reply.optJSONObject("vehicle");
            if (reading != null && reading.has("parking")) {
                JSONObject parking = reading.optJSONObject("parking");
                if (parking != null && parking.remove("note") != null) {
                    text = reply.toString();
                    if (fits(text)) return text;
                }
                if (parking != null && parking.remove("remindAt") != null) {
                    text = reply.toString();
                    if (fits(text)) return text;
                }
                reading.remove("parking");
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("departureGuard") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (WearVehicleSwitchProtocol.slimVehiclesForBudget(reply, false)) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("lockedQueueRemainingMs") != null | reply.remove("lockedQueueId") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("autoExitSeconds") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("actionIcons") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("theme") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("bandDisplay") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("dial") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if ("LYNKCO".equals(reply.optString("brand"))) {
                for (String field : new String[]{"blocked", "vehicleName"}) {
                    if (reply.remove(field) == null) continue;
                    text = reply.toString();
                    if (fits(text)) return text;
                }
                reply.remove("carImageHash");
                reply.remove("carImageChunks");
                reply.remove("noCarImage");
                text = reply.toString();
                if (fits(text)) return text;
                JSONObject vehicle = reply.optJSONObject("vehicle");
                if (vehicle != null && vehicle.remove("motion") != null) {
                    text = reply.toString();
                    if (fits(text)) return text;
                }
            } else if (reply.remove("controlStates") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (WearVehicleSwitchProtocol.slimVehiclesForBudget(reply, true)) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("trigger") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
            if (reply.remove("vehicles") != null) {
                text = reply.toString();
                if (fits(text)) return text;
            }
        } catch (JSONException | RuntimeException invalid) {
            onFallback.run();
            onError.accept(invalid);
            return errorReply(id, "internal");
        }
        onFallback.run();
        return errorReply(id, "too_large");
    }

    private static boolean fits(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }

    private static String errorReply(String id, String error) {
        return "{\"v\":" + VERSION + ",\"type\":\"reply\",\"id\":" + JSONObject.quote(id)
                + ",\"error\":" + JSONObject.quote(error) + "}";
    }

    private static JSONObject envelope(String id, String type) throws JSONException {
        return new JSONObject().put("v", VERSION).put("type", type).put("id", id);
    }
}
