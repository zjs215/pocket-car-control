package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WatchProtocol {
    static boolean refreshBeforePrepare(JSONObject reply) {
        String brand = reply.optString("brand");
        return reply.optBoolean("refreshBeforePrepare",
                "LIXIANG".equals(brand) || "CHANGAN".equals(brand));
    }

    static long requestTimeout(String type, boolean refreshBeforePrepare) {
        return "refresh".equals(type) || ("prepare".equals(type) && refreshBeforePrepare)
                ? 13_000 : 8_000;
    }

    static final int PROTOCOL = 1;
    static final String COMPACT_EXECUTE_ACK = "compact_execute_ack";
    static final String WAITING_UNLOCK_FEATURE = "waiting_unlock";
    static final String CANCEL_ACK_FEATURE = "cancel_ack";
    static final long DEFAULT_WAITING_UNLOCK_MS = 60_000L;
    static final long CANCEL_ACK_TIMEOUT_MS = 5_000L;
    static final String LOCKED_QUEUE_CANCEL_TOKEN = "00000000-0000-4000-8000-6c6f636b6564";
    static final String CONTROL_ICONS_FEATURE = "control_icons";
    static final String OPEN_PHONE_FEATURE = "open_phone";
    static final String SWITCH_VEHICLE_FEATURE = "switch_vehicle";
    static final String CONFIRM_VEHICLE_SWITCH_FEATURE = "confirm_vehicle_switch";
    static final String GUARD_TIER2_FUSED = "tier2_fused";
    static final String GUARD_TIER3_CONFIRM = "tier3_confirm";
    static final String TIER3_CONFIRM_TOKEN = "__confirm_vehicle_switch__";
    static final String CONFIRM_AUTH_DISABLE_HINT = "可在手机「车控授权」关闭确认";
    static final String FOREGROUND_BLOCKED_TILE_HINT = "需开允许跳转";

    static boolean isForegroundBlockedReason(String text) {
        return text != null && text.contains("允许跳转官方 App 执行");
    }

    static String unavailableTileHint(String blockedReason, String controlNotice) {
        return (isForegroundBlockedReason(blockedReason) || isForegroundBlockedReason(controlNotice))
                ? FOREGROUND_BLOCKED_TILE_HINT
                : "暂不可用";
    }

    static String resolveConfirmHint(String confirmTitle, String confirmToken) {
        if (confirmTitle == null || confirmTitle.isEmpty() || TIER3_CONFIRM_TOKEN.equals(confirmToken)) {
            return "";
        }
        return CONFIRM_AUTH_DISABLE_HINT;
    }
    private static final Pattern VEHICLE_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{3,48}");

    record VehicleOption(String id, String name, String type, String metric, String guard) {
        boolean isTwoWheel() {
            return "two_wheel".equals(type);
        }

        String pickerLabel(String activeVehicleId) {
            boolean active = activeVehicleId != null && !activeVehicleId.isEmpty() && activeVehicleId.equals(id);
            StringBuilder line1 = new StringBuilder();
            if (isTwoWheel()) line1.append("[两轮] ");
            line1.append(name == null || name.isEmpty() ? "我的座驾" : name);
            if (active) line1.append(" · 当前");
            if (GUARD_TIER2_FUSED.equals(guard)) line1.append(" · 异车熔断");
            else if (GUARD_TIER3_CONFIRM.equals(guard)) line1.append(" · 待确认");
            if (metric != null && !metric.isEmpty()) {
                line1.append("\n").append(metric);
            }
            return line1.toString();
        }
    }

    static List<VehicleOption> parseVehicles(JSONArray raw) {
        if (raw == null || raw.length() < 2) return List.of();
        List<VehicleOption> out = new ArrayList<>(raw.length());
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject obj = raw.optJSONObject(i);
            if (obj == null) continue;
            String id = obj.optString("id", "").trim();
            if (!VEHICLE_ID_PATTERN.matcher(id).matches() || !seen.add(id)) continue;
            String name = obj.optString("name", "").trim();
            if (name.isEmpty()) name = "我的座驾";
            String type = "two_wheel".equals(obj.optString("type")) ? "two_wheel" : "car";
            String metric = obj.optString("metric", "").trim();
            String guard = obj.optString("guard", "").trim();
            out.add(new VehicleOption(id, name, type, metric, guard));
        }
        return out.size() >= 2 ? List.copyOf(out) : List.of();
    }

    static VehicleOption resolveRelativeVehicle(List<VehicleOption> options, String currentVehicleId, int stepOffset) {
        if (options == null || options.size() < 2) return null;
        int currentIdx = -1;
        if (currentVehicleId != null && !currentVehicleId.isEmpty()) {
            for (int i = 0; i < options.size(); i++) {
                if (currentVehicleId.equals(options.get(i).id())) {
                    currentIdx = i;
                    break;
                }
            }
        }
        int delta = stepOffset == 0 ? 1 : stepOffset;
        int baseIdx = currentIdx >= 0 ? currentIdx : 0;
        int size = options.size();
        int targetIdx = ((baseIdx + delta) % size + size) % size;
        return options.get(targetIdx);
    }

    static VehicleOption nextCycleVehicle(List<VehicleOption> options, String currentVehicleId) {
        return resolveRelativeVehicle(options, currentVehicleId, 1);
    }

    static String formatDisplayTitle(String vehicleName, boolean canSwitch) {
        if (vehicleName == null || vehicleName.isEmpty()) return "";
        return canSwitch ? (vehicleName + " ▾") : vehicleName;
    }

    static JSONObject buildVehicleSwitchRequest(String id, String type, String vehicleId) throws JSONException {
        return new JSONObject()
                .put("v", PROTOCOL)
                .put("id", id)
                .put("type", type)
                .put("vehicleId", vehicleId == null ? "" : vehicleId.trim());
    }
    static final String TRIGGER_DIALOG = "dialog";
    static final String TRIGGER_LONG_PRESS = "long_press";
    static final long HOLD_DURATION_MS = 700L;
    static final long HOLD_TICK_MS = 35L;
    static final String LONG_PRESS_HINT_MESSAGE = "请长按按钮执行车控";

    static String normalizeTriggerMode(String mode) {
        return TRIGGER_LONG_PRESS.equals(mode) ? TRIGGER_LONG_PRESS : TRIGGER_DIALOG;
    }

    static boolean isLongPressTrigger(String mode) {
        return TRIGGER_LONG_PRESS.equals(mode);
    }

    static boolean exceedsHoldSlop(float dx, float dy, int touchSlop) {
        int safeSlop = Math.max(1, touchSlop);
        return Math.abs(dx) > safeSlop || Math.abs(dy) > safeSlop
                || (dx * dx + dy * dy) > (float) safeSlop * safeSlop;
    }

    static final int GESTURE_HOLD_LOCK_PROGRESS = 35;

    enum HomeGestureAction {
        NONE,
        OPEN_VEHICLE_PICKER_NEXT,
        OPEN_VEHICLE_PICKER_PREV,
        OPEN_SETTINGS
    }

    static int holdProgressLevel(long elapsedMs) {
        if (elapsedMs <= 0L) return 1500;
        if (elapsedMs >= HOLD_DURATION_MS) return 10_000;
        return Math.min(10_000, 1500 + Math.round(8500f * elapsedMs / HOLD_DURATION_MS));
    }

    static int holdProgressPercent(int clipLevel) {
        if (clipLevel <= 0) return 0;
        if (clipLevel >= 10_000) return 100;
        return Math.round(clipLevel / 100f);
    }

    static boolean isHomeGestureBlocked(boolean homeVisible, boolean hasConfirm,
                                        boolean vehiclePickerOpen, boolean settingsOpen,
                                        boolean busy, boolean controlPending,
                                        boolean switchingVehicle, int holdProgressPercent) {
        return !homeVisible || hasConfirm || vehiclePickerOpen || settingsOpen
                || busy || controlPending || switchingVehicle
                || holdProgressPercent >= GESTURE_HOLD_LOCK_PROGRESS;
    }

    static HomeGestureAction resolveHomeLeftSwipe(boolean homeVisible, boolean hasConfirm,
                                                  boolean vehiclePickerOpen, boolean settingsOpen,
                                                  boolean busy, boolean controlPending,
                                                  boolean switchingVehicle, int holdProgressPercent,
                                                  boolean canSwitchVehicles) {
        if (isHomeGestureBlocked(homeVisible, hasConfirm, vehiclePickerOpen, settingsOpen,
                busy, controlPending, switchingVehicle, holdProgressPercent)) {
            return HomeGestureAction.NONE;
        }
        return canSwitchVehicles
                ? HomeGestureAction.OPEN_VEHICLE_PICKER_NEXT
                : HomeGestureAction.OPEN_SETTINGS;
    }

    static HomeGestureAction resolveSinglePageVerticalSwipe(boolean homeVisible, boolean twoPageShell,
                                                            boolean hasConfirm, boolean vehiclePickerOpen,
                                                            boolean settingsOpen, boolean busy,
                                                            boolean controlPending, boolean switchingVehicle,
                                                            int holdProgressPercent, boolean canSwitchVehicles,
                                                            float dy) {
        if (twoPageShell || !canSwitchVehicles || dy == 0f) {
            return HomeGestureAction.NONE;
        }
        if (isHomeGestureBlocked(homeVisible, hasConfirm, vehiclePickerOpen, settingsOpen,
                busy, controlPending, switchingVehicle, holdProgressPercent)) {
            return HomeGestureAction.NONE;
        }
        return dy < 0f
                ? HomeGestureAction.OPEN_VEHICLE_PICKER_NEXT
                : HomeGestureAction.OPEN_VEHICLE_PICKER_PREV;
    }

    static boolean shouldAutoExecutePrepare(Object confirmationRequired, boolean fromLongPress,
                                            boolean phoneConfirmation) {
        return Boolean.FALSE.equals(confirmationRequired) || (fromLongPress && !phoneConfirmation);
    }

    static boolean isConfigPush(JSONObject message) {
        return message != null && message.optInt("v") == PROTOCOL
                && "config".equals(message.optString("type"));
    }

    static String normalizeBrand(String value) {
        return value != null && value.matches("[A-Z][A-Z0-9_]{1,23}") ? value : "GALAXY";
    }

    static boolean isBrandSwitchPush(JSONObject message, String currentBrand) {
        if (!isConfigPush(message)) return false;
        String raw = message.optString("brand");
        return !raw.isEmpty() && !normalizeBrand(raw).equals(normalizeBrand(currentBrand));
    }

    static boolean isVehicleSwitchPush(JSONObject message, String currentBrand, String currentVehicleId) {
        if (isBrandSwitchPush(message, currentBrand)) return true;
        if (!isConfigPush(message)) return false;
        String pushedId = message.optString("vehicleId", "").trim();
        return !pushedId.isEmpty() && currentVehicleId != null && !currentVehicleId.isEmpty()
                && !pushedId.equals(currentVehicleId);
    }
    static int homeActions(String brand) {
        return "JIYUE".equals(brand) ? 5 : 4;
    }

    static int homeActions(String brand, JSONObject dial) {
        if ("JIYUE".equals(brand)) return 5;
        return dial != null && dial.optInt("slots", 0) >= 5 ? 5 : 4;
    }
    static final String MIN_PHONE_APP = "0.1.14";
    private static final Pattern VERSION_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)$");

    private static final Map<String, String> ACTION_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> SWITCH_LABELS = new LinkedHashMap<>();

    static {
        ACTION_LABELS.put("lock", "车锁");
        ACTION_LABELS.put("climate", "空调");
        ACTION_LABELS.put("window_vent", "窗微开");
        ACTION_LABELS.put("trunk", "后备箱");
        ACTION_LABELS.put("find", "寻车");
        ACTION_LABELS.put("window_open", "窗全开");
        ACTION_LABELS.put("window_toggle", "切换车窗");
        ACTION_LABELS.put("heat", "快升温");
        ACTION_LABELS.put("cool", "快降温");
        ACTION_LABELS.put("purify", "净化");
        ACTION_LABELS.put("defrost", "除霜");
        ACTION_LABELS.put("engine", "发动机");
        ACTION_LABELS.put("charge_port", "充电口盖");
        ACTION_LABELS.put("sunroof", "天窗");
        ACTION_LABELS.put("li_remote", "授权驾驶");
        SWITCH_LABELS.put("li_remote", "授权驾驶");
        ACTION_LABELS.put("li_frunk", "前备厢");
        SWITCH_LABELS.put("li_frunk", "前备厢");
        ACTION_LABELS.put("li_left", "左侧滑门");
        SWITCH_LABELS.put("li_left", "左侧滑门");
        ACTION_LABELS.put("li_right", "右侧滑门");
        SWITCH_LABELS.put("li_right", "右侧滑门");
        ACTION_LABELS.put("li_wheel", "方向盘加热");
        SWITCH_LABELS.put("li_wheel", "方向盘加热");
        ACTION_LABELS.put("sentry", "哨兵");
        ACTION_LABELS.put("unlock", "解锁");
        ACTION_LABELS.put("climate_toggle", "空调");

        ACTION_LABELS.put("lynk_unlock", "功能1");
        ACTION_LABELS.put("lynk_window", "功能2");
        ACTION_LABELS.put("lynk_kjck", "功能3");
        ACTION_LABELS.put("lynk_ccqk", "功能4");
        SWITCH_LABELS.put("climate", "空调");
        SWITCH_LABELS.put("heat", "升温");
        SWITCH_LABELS.put("cool", "降温");
        SWITCH_LABELS.put("purify", "净化");
        SWITCH_LABELS.put("defrost", "除霜");
        SWITCH_LABELS.put("engine", "发动机");
        SWITCH_LABELS.put("charge_port", "充电口");
        SWITCH_LABELS.put("sunroof", "天窗");
        SWITCH_LABELS.put("sentry", "哨兵");
    }

    private WatchProtocol() {}

    static int controlColumns(boolean round, int width, int height) {
        int shortSide = Math.min(width, height);
        return round || Math.abs(width - height) <= Math.max(2, shortSide / 50) ? 2 : 1;
    }

    static int controlRowColumns(int columns, int actionCount) {
        return columns == 2 && (actionCount == 3 || actionCount == 5) ? 3 : columns;
    }

    record WatchScale(boolean roundScreen, int diameterPx, float density) {
        static final float DESIGN_WIDTH = 336.0f;

        record RoundControlMetrics(int sidePad336, int orb336, int icon336, int tileHeight336,
                                   int label336, int hint336, float tileTextScale) {}

        int px(int design336, int rectDp) {
            if (!roundScreen) return Math.round(rectDp * density);
            int safeDial = diameterPx > 0 ? diameterPx : 466;
            return Math.max(1, Math.round(safeDial * (design336 / DESIGN_WIDTH)));
        }

        float textPx(int design336) {
            int safeDial = diameterPx > 0 ? diameterPx : 466;
            return safeDial * (design336 / DESIGN_WIDTH);
        }

        int roundOrb336(int actionCount) {
            return actionCount <= 1 ? 64 : actionCount == 2 ? 56 : actionCount == 3 ? 48 : actionCount == 4 ? 46 : 44;
        }

        int roundIcon336(int actionCount) {
            return actionCount <= 1 ? 48 : actionCount == 2 ? 42 : actionCount == 3 ? 36 : actionCount == 4 ? 36 : 34;
        }

        int roundLabel336(int actionCount) {
            return actionCount <= 1 ? 19 : actionCount == 2 ? 17 : actionCount == 3 ? 16 : actionCount == 4 ? 16 : 15;
        }

        int roundHint336(int actionCount) {
            return actionCount <= 1 ? 14 : actionCount <= 4 ? 13 : 12;
        }

        int roundTileHeight336(int actionCount) {
            return actionCount <= 1 ? 116 : actionCount == 2 ? 106 : actionCount == 3 ? 100 : actionCount == 4 ? 94 : 90;
        }

        static int roundControlsSidePadding336(int actionCount) {
            return actionCount <= 3 ? 22 : 26;
        }

        RoundControlMetrics roundControlMetrics336(int actionCount, float rawScale) {
            float clampedScale = Math.max(0.85f, Math.min(1.26f, rawScale));
            boolean multiRow = actionCount >= 4;
            float geomScale = multiRow
                    ? 1.0f + (clampedScale - 1.0f) * 0.55f
                    : 1.0f + (clampedScale - 1.0f) * 0.72f;
            float tileTextScale = multiRow ? Math.min(clampedScale, 1.18f) : clampedScale;
            int orb = Math.round(roundOrb336(actionCount) * geomScale);
            int icon = Math.round(roundIcon336(actionCount) * geomScale);
            int tileHeight = Math.round(roundTileHeight336(actionCount) * geomScale);
            if (multiRow) {
                orb = Math.min(49, orb);
                icon = Math.min(39, icon);
                tileHeight = Math.min(105, tileHeight);
            }
            return new RoundControlMetrics(
                    roundControlsSidePadding336(actionCount),
                    Math.max(24, orb),
                    Math.max(18, icon),
                    Math.max(64, tileHeight),
                    roundLabel336(actionCount),
                    roundHint336(actionCount),
                    tileTextScale);
        }

        static int roundControlsEstimatedHeight336(int actionCount, boolean withHint) {
            return roundControlsEstimatedHeight336(actionCount, withHint, 1.0f);
        }

        static int roundControlsEstimatedHeight336(int actionCount, boolean withHint, float textScale) {
            WatchScale probe = new WatchScale(true, 466, 2.0f);
            RoundControlMetrics m = probe.roundControlMetrics336(actionCount, textScale);
            int labelLine = Math.round((m.label336() + 3) * m.tileTextScale());
            int hintLine = withHint ? Math.round((m.hint336() + 2) * m.tileTextScale()) : 0;
            int contentHeight = m.orb336() + 10 + labelLine + hintLine;
            int rowHeight = Math.max(m.tileHeight336(), contentHeight);
            int rows = actionCount <= 3 ? 1 : 2;
            int gridHeight = rows * rowHeight + (rows > 1 ? 8 : 0);
            // top/bottom padding (14 + 14) + topPill (~30) + settingsPill (~40) + margins (~8)
            return 106 + gridHeight;
        }
    }

    record RoundHomeMetrics(
            int hPadDp,
            int topPadDp,
            int bottomPadDp,
            int modelMaxWidthDp,
            int modelSp,
            int heroSp,
            int subrangeSp,
            int statusTextSp,
            int statusDotDp,
            int statusIconDp,
            int statusHPadDp,
            int statusVPadDp,
            int splitTextSp,
            int splitIconDp,
            int splitBoxHPadDp,
            int splitBoxVPadDp,
            int splitGapDp,
            int sectionGapDp) {
        static RoundHomeMetrics forDiameterDp(int dialDp) {
            int safeDial = dialDp > 0 ? dialDp : 233;
            float scale = Math.max(0.76f, Math.min(1.42f, safeDial / 233.0f));
            return new RoundHomeMetrics(
                    clamp(Math.round(22 * scale), 16, 32),
                    clamp(Math.round(16 * scale), 12, 24),
                    clamp(Math.round(12 * scale), 8, 18),
                    Math.round(safeDial * 0.58f),
                    clamp(Math.round(14 * scale), 12, 20),
                    clamp(Math.round(40 * scale), 30, 56),
                    clamp(Math.round(11 * scale), 9, 16),
                    clamp(Math.round(11 * scale), 9, 16),
                    clamp(Math.round(6 * scale), 5, 9),
                    clamp(Math.round(12 * scale), 10, 17),
                    clamp(Math.round(10 * scale), 8, 14),
                    clamp(Math.round(4 * scale), 3, 6),
                    clamp(Math.round(14 * scale), 11, 20),
                    clamp(Math.round(14 * scale), 11, 20),
                    clamp(Math.round(6 * scale), 4, 9),
                    clamp(Math.round(4 * scale), 3, 6),
                    clamp(Math.round(6 * scale), 4, 9),
                    clamp(Math.round(4 * scale), 2, 7));
        }

        static RoundHomeMetrics rectDefault() {
            return new RoundHomeMetrics(
                    14, 14, 14, 0,
                    14, 40, 11, 11, 6, 12, 10, 4,
                    14, 14, 6, 4, 6, 4);
        }

        private static int clamp(int value, int min, int max) {
            return Math.max(min, Math.min(max, value));
        }
    }

    static JSONObject buildCancelRequest(String id, String token, boolean requestAck, String watchVersion)
            throws JSONException {
        JSONObject req = buildRequest(id, "cancel", null, token, null, watchVersion);
        if (requestAck) req.put("ack", true);
        return req;
    }

    static long normalizeWaitingUnlockTtlMs(long rawRemainingMs) {
        if (rawRemainingMs <= 0L) return DEFAULT_WAITING_UNLOCK_MS;
        return Math.max(1_000L, Math.min(120_000L, rawRemainingMs));
    }

    static boolean isCancelAck(JSONObject reply) {
        return reply != null && reply.optInt("v") == PROTOCOL && "cancel_ack".equals(reply.optString("type"));
    }

    static String formatCancelAckToast(String status, String message) {
        String clean = message == null ? "" : message.trim();
        if ("cancelled".equals(status)) {
            return clean.isEmpty() ? "已取消锁屏待续发车控" : clean;
        }
        if ("already_dispatched".equals(status)) {
            return clean.isEmpty() ? "指令已转交官方 App，无法撤回" : clean;
        }
        return clean.isEmpty() ? "锁屏待续发已过期或已结束" : clean;
    }

    static final String WATCH_APK_RELAY_FEATURE = "watch_apk_relay";
    static final String WATCH_UPDATE_OFFER_TYPE = "watch_update_offer";
    static final String WATCH_UPDATE_REQUEST_TYPE = "watch_update_request";
    static final String WATCH_UPDATE_PROGRESS_TYPE = "watch_update_progress";
    static final String PLATFORM_ANDROID_WATCH = "android_watch";

    static boolean isWatchUpdateOffer(JSONObject message) {
        return message != null
                && message.optInt("v") == PROTOCOL
                && WATCH_UPDATE_OFFER_TYPE.equals(message.optString("type"));
    }

    static String resolveScreenFormFactor(boolean roundScreen, int widthPx, int heightPx) {
        if (roundScreen) {
            return "round";
        }
        if (widthPx > 0 && heightPx >= widthPx * 1.8f) {
            return "capsule";
        }
        return "square";
    }

    static JSONObject buildHelloRequest(String id, String watchVersion, int watchCode, boolean canInstallPackages)
            throws JSONException {
        return buildHelloRequest(id, watchVersion, watchCode, canInstallPackages, "");
    }

    static JSONObject buildHelloRequest(String id, String watchVersion, int watchCode,
                                        boolean canInstallPackages, String screenFormFactor)
            throws JSONException {
        JSONObject req = buildRequest(id, "hello", null, null, null, watchVersion);
        if (watchCode > 0) {
            req.put("bandCode", watchCode);
        }
        req.put("platform", PLATFORM_ANDROID_WATCH);
        if (screenFormFactor != null) {
            String cleanScreen = screenFormFactor.trim();
            if ("round".equals(cleanScreen) || "square".equals(cleanScreen)
                    || "rect".equals(cleanScreen) || "capsule".equals(cleanScreen)) {
                req.put("screen", cleanScreen);
            }
        }
        req.put("selfUpdate", new JSONObject()
                .put("v", 1)
                .put("canInstall", canInstallPackages));
        return req;
    }

    static JSONObject buildRequest(String id, String type, String action, String token,
                                   String controlDirection, String watchVersion) throws JSONException {
        JSONObject request = new JSONObject()
                .put("v", PROTOCOL)
                .put("id", id)
                .put("type", type);
        if ("hello".equals(type)) {
            request.put("bandApp", watchVersion).put("minPhoneApp", MIN_PHONE_APP);
        }
        if (action != null && !action.isEmpty()) request.put("action", action);
        if (token != null && !token.isEmpty()) request.put("token", token);
        if ("prepare".equals(type) && controlDirection != null && !controlDirection.isEmpty()) {
            request.put("controlDirection", controlDirection);
        }
        return request;
    }

    static JSONObject buildCarImageRequest(String id, String hash, int index) throws JSONException {
        return buildChunkRequest(id, "car_image", hash, index);
    }

    static JSONObject buildControlIconRequest(String id, String hash, int index) throws JSONException {
        return buildChunkRequest(id, "control_icon", hash, index);
    }

    private static JSONObject buildChunkRequest(String id, String type, String hash, int index) throws JSONException {
        return new JSONObject()
                .put("v", PROTOCOL)
                .put("id", id)
                .put("type", type)
                .put("hash", hash)
                .put("index", index);
    }

    private static final Pattern UNLOCKED_MOTION = Pattern.compile("车锁未关|未上锁|未锁车|未闭锁|车门未锁");

    static boolean isVehicleUnlocked(String lockState, String motion) {
        return "unlocked".equals(lockState) || (motion != null && UNLOCKED_MOTION.matcher(motion).find());
    }

    static boolean isActionActive(String action, String direction, boolean available) {
        return isActionActive(action, direction, available, false, false);
    }

    static boolean isActionActive(String action, String direction, boolean available,
                                  boolean dedicatedUnlock, boolean vehicleUnlocked) {
        return available && ("close".equals(direction)
                || ("lock".equals(action) && "lock".equals(direction) && (!dedicatedUnlock || vehicleUnlocked)));
    }

    static String compatibilityMessage(JSONObject reply, String watchVersion) {
        if (reply.optInt("v") != PROTOCOL || reply.optInt("protocol") != PROTOCOL) {
            return "请将手机和手表更新到配套版本";
        }
        int[] phone = versionParts(reply.optString("phoneApp"));
        if (phone == null) return "";
        int[] watch = versionParts(watchVersion);
        int[] minimum = versionParts(MIN_PHONE_APP);
        if (watch != null) {
            int phoneEra = protocolEra(phone[0]);
            int watchEra = protocolEra(watch[0]);
            if (phoneEra > watchEra) return "请更新手表端到配套版本";
            if (phoneEra < watchEra) return "请更新手机端到配套版本";
        }
        if (minimum != null) {
            for (int i = 0; i < minimum.length; i++) {
                if (phone[i] < minimum[i]) return "请更新手机端到配套版本";
                if (phone[i] > minimum[i]) break;
            }
        }
        return "";
    }

    private static int protocolEra(int major) {
        return major <= 1 ? 1 : major;
    }

    static int[] versionParts(String value) {
        if (value == null) return null;
        Matcher matcher = VERSION_PATTERN.matcher(value);
        if (!matcher.matches()) return null;
        return new int[]{
                Integer.parseInt(matcher.group(1)),
                Integer.parseInt(matcher.group(2)),
                Integer.parseInt(matcher.group(3))
        };
    }

    static boolean isKnownActionId(String action) {
        return action != null && ACTION_LABELS.containsKey(action);
    }

    static List<String> knownActions(JSONArray ids) {
        List<String> result = new ArrayList<>();
        if (ids == null) return result;
        for (int i = 0; i < ids.length(); i++) {
            String id = ids.optString(i);
            if (ACTION_LABELS.containsKey(id) && !result.contains(id)) {
                result.add(id);
            }
        }
        return result;
    }

    static String voiceAction(String brand, String action) {
        return "LYNKCO".equals(brand) && ("lynk_unlock".equals(action) || "lynk_window".equals(action)) ? action : "";
    }

    static boolean isWindow(String action) {
        return "window_vent".equals(action) || "window_open".equals(action);
    }

    static Set<String> readTapActions(JSONArray ids) {
        return new LinkedHashSet<>(knownActions(ids));
    }

    static boolean isBrandActionSupported(String brand, boolean brandControls, String action) {
        if (action == null || !ACTION_LABELS.containsKey(action)) return false;
        if (action.startsWith("li_")) {
            return brandControls && !List.of("GALAXY", "LYNKCO", "GEELY", "ZEEKR").contains(brand);
        }
        return "LYNKCO".equals(brand) == action.startsWith("lynk_");
    }

    static boolean needsDirection(String action, boolean hasDirectionMap) {
        return needsDirection(action, hasDirectionMap, Set.of());
    }

    static boolean needsDirection(String action, boolean hasDirectionMap, Set<String> tapActions) {
        if (tapActions != null && tapActions.contains(action)) return false;
        if ("lock".equals(action)) return hasDirectionMap;
        return isWindow(action) || SWITCH_LABELS.containsKey(action);
    }

    static boolean canExposeAction(String mode, boolean switchStateCheck, boolean hasDirection,
                                   boolean needsDirection, boolean isLock, boolean cachedVehicle) {
        return "demo".equals(mode) || !switchStateCheck || hasDirection
                || (!needsDirection && !(isLock && cachedVehicle));
    }

    static Map<String, String> readControlDirections(JSONObject directions, String lockState) {
        Map<String, String> result = new LinkedHashMap<>();
        if (directions != null) {
            for (String action : ACTION_LABELS.keySet()) {
                String direction = directions.optString(action);
                boolean valid = "lock".equals(action)
                        ? ("lock".equals(direction) || "unlock".equals(direction))
                        : (needsDirection(action, true) && ("open".equals(direction) || "close".equals(direction)));
                if (valid) result.put(action, direction);
            }
        } else if ("locked".equals(lockState) || "unlocked".equals(lockState)) {
            result.put("lock", "locked".equals(lockState) ? "unlock" : "lock");
        }
        return result;
    }

    static String controlLabel(String action, String direction) {
        if ("lock".equals(action)) {
            if ("lock".equals(direction)) return "上锁";
            if ("unlock".equals(direction)) return "解锁";
        }
        if (isWindow(action) && "close".equals(direction)) return "关窗";
        if (SWITCH_LABELS.containsKey(action) && direction != null && !direction.isEmpty()) {
            return ("open".equals(direction) ? "开" : "关") + SWITCH_LABELS.get(action);
        }
        String label = ACTION_LABELS.get(action);
        return label == null ? action : label;
    }

    static final String LYNK_UNVERIFIED = "待验证";

    static String lynkControlLabel(JSONObject labels, JSONObject states, String action) {
        if (!"unknown".equals(controlState(states, action)) && labels != null && labels.opt(action) instanceof String value) {
            String label = value.trim();
            if (!label.isEmpty() && label.codePointCount(0, label.length()) <= 4
                    && !LYNK_UNVERIFIED.equals(label) && !label.matches("功能[1-4]")) return label;
        }
        return LYNK_UNVERIFIED;
    }

    static String customControlLabel(JSONObject labels, String action) {
        if (labels != null && action != null && labels.opt(action) instanceof String value) {
            String label = value.trim();
            if (!label.isEmpty() && label.codePointCount(0, label.length()) <= 4
                    && !LYNK_UNVERIFIED.equals(label) && !label.matches("功能[1-4]")) return label;
        }
        return "";
    }

    static String displayControlLabel(JSONObject labels, JSONObject states, String action, String direction) {
        if (action != null && action.startsWith("lynk_")) {
            return lynkControlLabel(labels, states, action);
        }
        String custom = customControlLabel(labels, action);
        return !custom.isEmpty() ? custom : controlLabel(action, direction);
    }

    static final String SCALE_AUTO = "AUTO";
    static final String SCALE_SMALL = "S";
    static final String SCALE_MEDIUM = "M";
    static final String SCALE_LARGE = "L";
    static final String SCALE_XL = "XL";

    static String normalizeLocalTextScale(String raw) {
        if (raw == null) return SCALE_AUTO;
        return switch (raw.trim().toUpperCase(java.util.Locale.ROOT)) {
            case SCALE_SMALL -> SCALE_SMALL;
            case SCALE_MEDIUM -> SCALE_MEDIUM;
            case SCALE_LARGE -> SCALE_LARGE;
            case SCALE_XL -> SCALE_XL;
            default -> SCALE_AUTO;
        };
    }

    static float scaleFactorForToken(String token) {
        if (token == null) return 1.0f;
        return switch (token.trim().toUpperCase(java.util.Locale.ROOT)) {
            case SCALE_SMALL -> 0.90f;
            case SCALE_LARGE -> 1.14f;
            case SCALE_XL -> 1.24f;
            default -> 1.0f;
        };
    }

    static float textScaleFactor(JSONObject dial) {
        if (dial == null) return 1.0f;
        return scaleFactorForToken(dial.optString("scale", SCALE_MEDIUM));
    }

    static float resolveEffectiveTextScale(JSONObject dial, String localOverride) {
        String normalized = normalizeLocalTextScale(localOverride);
        if (!SCALE_AUTO.equals(normalized)) {
            return scaleFactorForToken(normalized);
        }
        return textScaleFactor(dial);
    }

    static String dialScaleShortLabel(JSONObject dial) {
        String token = dial == null ? SCALE_MEDIUM : dial.optString("scale", SCALE_MEDIUM).trim().toUpperCase(java.util.Locale.ROOT);
        return switch (token) {
            case SCALE_SMALL -> "紧凑 S";
            case SCALE_LARGE -> "大字 L";
            case SCALE_XL -> "特大 XL";
            default -> "标准 M";
        };
    }

    static String localTextScaleSummary(String localOverride, JSONObject dial) {
        return switch (normalizeLocalTextScale(localOverride)) {
            case SCALE_SMALL -> "紧凑 (S)";
            case SCALE_MEDIUM -> "标准 (M)";
            case SCALE_LARGE -> "大字 (L)";
            case SCALE_XL -> "特大 (XL)";
            default -> "跟随手机（" + dialScaleShortLabel(dial) + "）";
        };
    }

    static boolean dialShowsTitle(JSONObject dial) {
        return dial == null || dial.optBoolean("title", true);
    }

    static boolean dialShowsBars(JSONObject dial) {
        return dial == null || dial.optBoolean("bars", true);
    }

    static boolean dialMinimalMeta(JSONObject dial) {
        return dial != null && "min".equalsIgnoreCase(dial.optString("meta", "full"));
    }

    static boolean dialShowsSettings(JSONObject dial) {
        return dial == null || dial.optBoolean("settings", true);
    }

    private static final Pattern ALERT_MOTION = Pattern.compile(
            "未驻车|未停车|未关|未闭|未锁|开启|打开|已开|充电|充满|快充|慢充|超充|补能|已插枪|行驶|驾驶|移动|异常|故障|告警|警告");

    private static final Pattern NON_ALERT_CHARGING_DONE = Pattern.compile(
            "未充电|未插枪|已充满|充电完成|充电结束|补能完成");

    private static final Pattern CHARGING_FORCE_ACTIVE = Pattern.compile(
            "正在充电|充电中|快充中|慢充中|超充中|充电剩余");
    private static final Pattern CHARGING_ACTIVE = Pattern.compile(
            "正在充电|充电中|^充电$|充电\\s*·|充电剩余|(?:预计|剩余|还需|约|[0-9]).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪");
    private static final Pattern WARNING_MOTION_SEGMENT = Pattern.compile(
            "未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)");
    private static final Pattern BENIGN_CHARGING_SEGMENT = Pattern.compile(
            "^(?:已驻车|驻车|已停车|停车|停止行驶|停驶|已锁车|已上锁|已闭锁|已锁|车门已锁|车门已关闭|车窗已关|站岗中|守卫模式|哨兵模式|车辆守卫|已设防|正在充电|充电中|充电|正在补能|补能中|已插枪|快充中|快充|慢充中|慢充|超充中|超充|超级充电|CLTC|WLTC|NEDC)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ETA_DAY_CLOCK = Pattern.compile(
            "(?:预计)?\\s*((?:明日|明天|次日|今晚|今日)\\s*\\d{1,2}(?::\\d{2}|点|时)?)\\s*充满");
    private static final Pattern ETA_CLOCK = Pattern.compile(
            "(?:预计)?\\s*(\\d{1,2}:\\d{2})\\s*充满");
    private static final Pattern ETA_DECIMAL_HOURS = Pattern.compile(
            "(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\\s*(\\d+\\.\\d+)\\s*(?:小时|时)(?:后)?(?:充满|完成|结束)?");
    private static final Pattern ETA_HOURS_MINUTES = Pattern.compile(
            "(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)?\\s*0*(\\d+)\\s*(?:小时|时|h|H)\\s*(?:0*(\\d+)\\s*(?:分钟|分|min|m|M)?)?(?:后)?(?:充满|完成|结束)?");
    private static final Pattern ETA_MINUTES_ONLY = Pattern.compile(
            "(?:(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\\s*0*(\\d+)\\s*(?:分钟|分|min)(?:后)?(?:充满|完成|结束)?|0*(\\d+)\\s*(?:分钟|分|min)(?:后)?(?:充满|完成))");
    private static final Pattern POWER_KW_SEGMENT = Pattern.compile(
            "^(\\d+(?:\\.\\d+)?)\\s*kW$", Pattern.CASE_INSENSITIVE);

    private static String extractCompactChargingEta(String text) {
        if (text == null || text.isEmpty()) return "";
        java.util.regex.Matcher dayClock = ETA_DAY_CLOCK.matcher(text);
        if (dayClock.find()) {
            return dayClock.group(1).replaceAll("\\s+", "") + "充满";
        }
        java.util.regex.Matcher clock = ETA_CLOCK.matcher(text);
        if (clock.find()) {
            return clock.group(1) + "充满";
        }
        java.util.regex.Matcher decH = ETA_DECIMAL_HOURS.matcher(text);
        if (decH.find()) {
            return "剩" + decH.group(1) + "小时";
        }
        java.util.regex.Matcher hm = ETA_HOURS_MINUTES.matcher(text);
        if (hm.find()) {
            int h = Integer.parseInt(hm.group(1));
            String mGroup = hm.group(2);
            boolean hasMin = mGroup != null && !mGroup.isEmpty();
            int m = hasMin ? Integer.parseInt(mGroup) : 0;
            if (h > 0 && m > 0) return "剩" + h + "小时" + m + "分";
            if (h > 0) return "剩" + h + "小时";
            if (hasMin && m > 0) return "剩" + m + "分";
            return "即将充满";
        }
        java.util.regex.Matcher mOnly = ETA_MINUTES_ONLY.matcher(text);
        if (mOnly.find()) {
            String rawM = mOnly.group(1) != null ? mOnly.group(1) : mOnly.group(2);
            int mins = Integer.parseInt(rawM);
            return mins > 0 ? ("剩" + mins + "分") : "即将充满";
        }
        return "";
    }

    static String compactChargingMotion(String motion) {
        String value = motion == null ? "" : motion.trim();
        if (value.isEmpty() || value.codePointCount(0, value.length()) <= 8) return value;
        String activeCheck = CHARGING_FORCE_ACTIVE.matcher(value).find()
                ? value
                : NON_ALERT_CHARGING_DONE.matcher(value).replaceAll("");
        if (!CHARGING_ACTIVE.matcher(activeCheck).find()) return value;

        String[] rawParts = value.split("\\s*(?:[·|｜/]|，|,)\\s*");
        java.util.List<String> warnings = new java.util.ArrayList<String>();
        String speedTag = "";
        String eta = "";
        java.util.List<String> extras = new java.util.ArrayList<String>();

        for (int i = 0; i < rawParts.length; i++) {
            String part = rawParts[i] == null ? "" : rawParts[i].trim();
            if (part.isEmpty()) continue;
            if (part.contains("超充") || part.contains("超级充电")) speedTag = "超充";
            else if (speedTag.isEmpty() && part.contains("快充")) speedTag = "快充";
            else if (speedTag.isEmpty() && part.contains("慢充")) speedTag = "慢充";

            if (WARNING_MOTION_SEGMENT.matcher(part).find()) {
                if (!warnings.contains(part)) warnings.add(part);
                continue;
            }
            String parsedEta = extractCompactChargingEta(part);
            if (!parsedEta.isEmpty()) {
                if (eta.isEmpty()) eta = parsedEta;
                continue;
            }
            if (BENIGN_CHARGING_SEGMENT.matcher(part).matches()) continue;
            java.util.regex.Matcher kw = POWER_KW_SEGMENT.matcher(part);
            if (kw.matches()) {
                extras.add(kw.group(1) + "kW");
                continue;
            }
            String cleanedPart = part
                    .replace("正在充电", "充电")
                    .replace("充电中", "充电")
                    .replace("预计剩余", "剩")
                    .replace("充电剩余", "剩")
                    .replace("剩余时间", "剩")
                    .replace("分钟", "分")
                    .replace("后充满", "充满")
                    .trim();
            if (!cleanedPart.isEmpty() && !"充电".equals(cleanedPart)) extras.add(cleanedPart);
        }

        if (eta.isEmpty()) eta = extractCompactChargingEta(value);
        if (!eta.isEmpty()) {
            if (!warnings.isEmpty()) {
                String tail = "即将充满".equals(eta)
                        ? eta
                        : ((speedTag.isEmpty() ? "充" : speedTag) + (eta.startsWith("剩") ? eta.substring(1) : eta));
                return warnings.get(0) + " · " + tail;
            }
            String head = !speedTag.isEmpty()
                    ? speedTag
                    : (!extras.isEmpty() && extras.get(0).toLowerCase(java.util.Locale.ROOT).endsWith("kw")
                        ? ("充" + extras.get(0))
                        : "充电");
            return head + " · " + eta;
        }

        java.util.List<String> out = new java.util.ArrayList<String>();
        if (!warnings.isEmpty()) out.add(warnings.get(0));
        out.add(!speedTag.isEmpty() ? speedTag : "充电中");
        for (int j = 0; j < extras.size() && out.size() < 3; j++) {
            if (!out.contains(extras.get(j))) out.add(extras.get(j));
        }
        String joined = String.join(" · ", out);
        return joined.codePointCount(0, joined.length()) < value.codePointCount(0, value.length()) ? joined : value;
    }

    static boolean isAlertMotion(String motion) {
        if (motion == null) return false;
        String cleaned = NON_ALERT_CHARGING_DONE.matcher(motion.trim()).replaceAll("");
        return !cleaned.isEmpty() && ALERT_MOTION.matcher(cleaned).find();
    }

    static boolean blocksControl(JSONObject labels, JSONObject states, String action) {
        String state = controlState(states, action);
        return "loading".equals(state) || "unknown".equals(state)
                || (action.startsWith("lynk_") && LYNK_UNVERIFIED.equals(lynkControlLabel(labels, states, action)));
    }

    private static String controlState(JSONObject states, String action) {
        return states == null ? "" : states.optString(action);
    }

    static final long STALLED_SLOT_LOADING_TIMEOUT_MS = 15_000L;
    static final long AUTO_REFRESH_STALLED_LOADING_MS = 6_500L;

    static JSONObject normalizeStalledLoadingStates(
            JSONObject rawStates,
            JSONObject lynkLabels,
            List<String> mapped,
            boolean activeDispatchOrConfirm,
            Map<String, Long> loadingSinceByAction,
            long nowElapsedMs,
            long timeoutMs) {
        if (loadingSinceByAction == null) return rawStates;
        if (rawStates == null || mapped == null || mapped.isEmpty()) {
            loadingSinceByAction.clear();
            return rawStates;
        }
        java.util.Iterator<String> tracked = loadingSinceByAction.keySet().iterator();
        while (tracked.hasNext()) {
            String key = tracked.next();
            if (!mapped.contains(key) || !"loading".equals(rawStates.optString(key))) {
                tracked.remove();
            }
        }
        JSONObject rewritten = null;
        try {
            for (int i = 0; i < mapped.size(); i++) {
                String action = mapped.get(i);
                if (!"loading".equals(rawStates.optString(action))) continue;
                if (activeDispatchOrConfirm) {
                    loadingSinceByAction.put(action, nowElapsedMs);
                    continue;
                }
                Long started = loadingSinceByAction.get(action);
                if (started == null) {
                    loadingSinceByAction.put(action, nowElapsedMs);
                    continue;
                }
                if (timeoutMs > 0L && nowElapsedMs >= started && (nowElapsedMs - started) >= timeoutMs) {
                    if (rewritten == null) {
                        rewritten = new JSONObject(rawStates.toString());
                    }
                    boolean verifiedLynk = action.startsWith("lynk_")
                            && !LYNK_UNVERIFIED.equals(lynkControlLabel(lynkLabels, null, action));
                    rewritten.put(action, verifiedLynk ? "state_unknown" : "unknown");
                }
            }
        } catch (JSONException ignored) {
            return rawStates;
        }
        return rewritten != null ? rewritten : rawStates;
    }

    static boolean shouldAutoRefreshStalledLoading(
            JSONObject rawStates,
            List<String> mapped,
            boolean activeDispatchOrConfirm,
            Map<String, Long> loadingSinceByAction,
            Set<String> autoRefreshedActions,
            long nowElapsedMs,
            long autoRefreshAfterMs) {
        if (rawStates == null || mapped == null || mapped.isEmpty()) {
            if (autoRefreshedActions != null) autoRefreshedActions.clear();
            return false;
        }
        if (autoRefreshedActions != null) {
            java.util.Iterator<String> done = autoRefreshedActions.iterator();
            while (done.hasNext()) {
                String key = done.next();
                if (!mapped.contains(key) || !"loading".equals(rawStates.optString(key))) {
                    done.remove();
                }
            }
        }
        if (activeDispatchOrConfirm || loadingSinceByAction == null || autoRefreshedActions == null) {
            return false;
        }
        boolean trigger = false;
        for (int i = 0; i < mapped.size(); i++) {
            String action = mapped.get(i);
            if (!"loading".equals(rawStates.optString(action)) || autoRefreshedActions.contains(action)) {
                continue;
            }
            Long started = loadingSinceByAction.get(action);
            if (started != null && autoRefreshAfterMs > 0L
                    && nowElapsedMs >= started
                    && (nowElapsedMs - started) >= autoRefreshAfterMs) {
                autoRefreshedActions.add(action);
                trigger = true;
            }
        }
        return trigger;
    }

    static String controlHint(JSONObject states, String action) {
        boolean lynk = action.startsWith("lynk_");
        return switch (controlState(states, action)) {
            case "loading" -> "加载中";
            case "unknown" -> lynk ? "" : "状态未知";
            case "state_unknown" -> lynk ? "状态未知" : "";
            default -> "";
        };
    }

    static long reconnectDelayMillis(int attempt) {
        return attempt <= 0 ? 0 : 1000L << Math.min(4, attempt - 1);
    }

    static boolean isExecuteAck(JSONObject reply) {
        return reply.optInt("v") == PROTOCOL && "execute_ack".equals(reply.optString("type"))
                && switch (reply.optString("status")) {
                    case "dispatched", "waiting_unlock", "unknown", "blocked", "phone_confirm" -> true;
                    default -> false;
                };
    }

    static String dispatchedMessage(String message, String command) {
        return switch (message) {
            case "", "指令已发送", "已发送命令", "命令已发送" ->
                    command.isEmpty() ? "指令已发送" : "已发送「" + command + "」";
            default -> message;
        };
    }

    static String iconAsset(String action, String direction) {
        return iconAsset(action, direction, "", false);
    }

    static String iconAsset(String action, String direction, String lynkLabel) {
        return iconAsset(action, direction, lynkLabel, false);
    }

    static String iconAsset(String action, String direction, String lynkLabel, boolean dedicatedUnlock) {
        if ("window_toggle".equals(action)) return "window_open.png";
        if ("lock".equals(action)) return dedicatedUnlock || !"lock".equals(direction) ? "lock.png" : "lock-open.png";
        if ("unlock".equals(action)) return "lock-open.png";
        if ("climate_toggle".equals(action)) return "climate.png";
        if ("engine".equals(action)) return "lynk-engine.png";
        if ("charge_port".equals(action)) return "lynk-charge-port.png";
        if ("sunroof".equals(action)) return "lynk-sunroof.png";
        if (action.startsWith("lynk_")) return switch (lynkLabel) {
            case "车锁", "解锁" -> "lock.png";
            case "上锁" -> "lock-open.png";
            case "空调", "开空调", "关空调" -> "climate.png";
            case "车窗", "窗全开", "关窗" -> "window_open.png";
            case "窗微开" -> "window_vent.png";
            case "后备箱" -> "trunk.png";
            case "寻车" -> "find.png";
            case "快升温" -> "heat.png";
            case "快降温" -> "cool.png";
            case "发动机" -> "lynk-engine.png";
            case "天窗", "遮阳帘" -> "lynk-sunroof.png";
            case "净化" -> "purify.png";
            case "除霜" -> "defrost.png";
            case "哨兵" -> "sentry.png";
            case "充电口" -> "lynk-charge-port.png";
            default -> "settings.png";
        };
        if (action.startsWith("li_")) return switch (action) {
            case "li_wheel" -> "heat.png";
            case "li_remote" -> "lynk-engine.png";
            case "li_frunk" -> "trunk.png";
            case "li_left" -> isFindCompanionLabel(lynkLabel) ? "find.png" : "window_open.png";
            default -> "window_open.png";
        };
        return action + ".png";
    }

    static boolean isFindCompanionLabel(String label) {
        if (label == null || label.isEmpty()) return false;
        return label.contains("闪灯") || label.contains("双闪")
                || label.contains("鸣笛") || label.contains("喇叭")
                || label.contains("寻车") || label.contains("位置");
    }

    static String rangeText(JSONObject vehicle, String key) {
        if (vehicle == null || !vehicle.has(key) || vehicle.isNull(key)) return "—";
        int value = vehicle.optInt(key, -1);
        return value >= 0 ? String.valueOf(value) : "—";
    }

    static int validPercent(JSONObject vehicle, String key) {
        if (vehicle == null || !vehicle.has(key) || vehicle.isNull(key)) return -1;
        int value = vehicle.optInt(key, -1);
        return value >= 0 && value <= 100 ? value : -1;
    }

    static int estimateRangeGaugePercent(int km, float referenceSpanKm) {
        if (km < 0) return -1;
        if (km == 0) return 0;
        float span = Math.max((float) km, referenceSpanKm);
        return Math.max(1, Math.min(100, Math.round(km * 100f / span)));
    }

    static int resolveElectricBarPercent(JSONObject vehicle, JSONObject dial, boolean twoWheel) {
        int pct = validPercent(vehicle, "electricPercent");
        if (pct >= 0) return pct;
        int km = (vehicle != null && vehicle.has("electricKm") && !vehicle.isNull("electricKm"))
                ? vehicle.optInt("electricKm", -1)
                : -1;
        if (km < 0 && dial != null && dial.has("evKm") && !dial.isNull("evKm")) {
            km = dial.optInt("evKm", -1);
        }
        return estimateRangeGaugePercent(km, twoWheel ? 100f : 500f);
    }

    static int resolveFuelBarPercent(JSONObject vehicle, boolean twoWheel) {
        if (twoWheel) return -1;
        int pct = validPercent(vehicle, "fuelPercent");
        if (pct >= 0) return pct;
        int km = (vehicle != null && vehicle.has("fuelKm") && !vehicle.isNull("fuelKm"))
                ? vehicle.optInt("fuelKm", -1)
                : -1;
        return estimateRangeGaugePercent(km, 800f);
    }

    private static final String MISSING_ENERGY = "— km";

    record EnergyBreakdown(String electric, String fuel) {
        boolean showsBreakdown() { return !MISSING_ENERGY.equals(electric) || !MISSING_ENERGY.equals(fuel); }

        boolean showElectric() { return !MISSING_ENERGY.equals(electric) || MISSING_ENERGY.equals(fuel); }
        boolean showFuel() { return !MISSING_ENERGY.equals(fuel) || MISSING_ENERGY.equals(electric); }
    }

    static EnergyBreakdown energyBreakdown(JSONObject vehicle) {
        return energyBreakdown(vehicle, null);
    }

    static EnergyBreakdown energyBreakdown(JSONObject vehicle, JSONObject dial) {
        return energyBreakdown(vehicle, dial, false);
    }

    static EnergyBreakdown energyBreakdown(JSONObject vehicle, JSONObject dial, boolean twoWheel) {
        if (!dialShowsBars(dial)) {
            return new EnergyBreakdown(MISSING_ENERGY, MISSING_ENERGY);
        }
        String ev = energyDisplay(vehicle, "electricKm", "electricPercent");
        if (dial != null && "—".equals(rangeText(vehicle, "electricKm")) && dial.has("evKm")) {
            int evKm = dial.optInt("evKm", -1);
            if (evKm >= 0) ev = evKm + " km";
        }
        String fuel = twoWheel ? MISSING_ENERGY : energyDisplay(vehicle, "fuelKm", "fuelPercent");
        return new EnergyBreakdown(ev, fuel);
    }

    private static String energyDisplay(JSONObject vehicle, String kmKey, String percentKey) {
        String km = rangeText(vehicle, kmKey);
        if (!"—".equals(km)) return km + " km";
        int percent = validPercent(vehicle, percentKey);
        return percent >= 0 ? percent + "%" : MISSING_ENERGY;
    }

    static boolean hasVehicleData(JSONObject vehicle) {
        if (vehicle == null) return false;
        String motion = vehicle.optString("motion").trim();
        EnergyBreakdown energy = energyBreakdown(vehicle);
        return vehicle.optLong("updatedAt") > 0 || !"—".equals(rangeText(vehicle, "totalKm"))
                || !MISSING_ENERGY.equals(energy.electric()) || !MISSING_ENERGY.equals(energy.fuel())
                || !List.of("", "状态未知", "未知", "--", "—", "等待车况").contains(motion);
    }

    static String heroDisplay(JSONObject vehicle) {
        return heroDisplay(vehicle, null);
    }

    static String heroDisplay(JSONObject vehicle, JSONObject dial) {
        if (dial != null && "elec_pct".equals(dial.optString("hero"))) {
            int pct = validPercent(vehicle, "electricPercent");
            if (pct >= 0) return pct + "%";
        }
        String total = rangeText(vehicle, "totalKm");
        if (!"—".equals(total)) return total + " km";
        String electricKm = rangeText(vehicle, "electricKm");
        String fuelKm = rangeText(vehicle, "fuelKm");
        if (!"—".equals(electricKm) && !"—".equals(fuelKm)) {
            return (Integer.parseInt(electricKm) + Integer.parseInt(fuelKm)) + " km";
        }
        if (!"—".equals(electricKm)) return electricKm + " km";
        int electricPercent = validPercent(vehicle, "electricPercent");
        int fuelPercent = validPercent(vehicle, "fuelPercent");
        if (electricPercent < 0 && !"—".equals(fuelKm)) return fuelKm + " km";
        if (electricPercent >= 0 && fuelPercent < 0 && "—".equals(fuelKm)) return electricPercent + "%";
        if (fuelPercent >= 0 && electricPercent < 0 && "—".equals(electricKm) && "—".equals(fuelKm)) {
            return fuelPercent + "%";
        }
        return "— km";
    }

    static String heroNumber(String heroDisplay) {
        if (heroDisplay == null || heroDisplay.isEmpty()) return "—";
        return heroDisplay.endsWith(" km") ? heroDisplay.substring(0, heroDisplay.length() - 3) : heroDisplay;
    }

    static String heroUnit(String heroDisplay) {
        return heroDisplay != null && heroDisplay.endsWith(" km") ? " km" : "";
    }

    static String singleScreenRangeSummary(JSONObject vehicle) {
        return singleScreenRangeSummary(vehicle, null);
    }

    static String singleScreenRangeSummary(JSONObject vehicle, JSONObject dial) {
        return singleScreenRangeSummary(vehicle, dial, false);
    }

    static String singleScreenRangeSummary(JSONObject vehicle, JSONObject dial, boolean twoWheel) {
        if (vehicle == null) return "";
        String hero = heroDisplay(vehicle, dial);
        if (!dialShowsBars(dial)) {
            return "— km".equals(hero) ? "" : hero;
        }
        String electricKm = rangeText(vehicle, "electricKm");
        int electricPct = validPercent(vehicle, "electricPercent");
        String fuelKm = twoWheel ? "—" : rangeText(vehicle, "fuelKm");
        int fuelPct = twoWheel ? -1 : validPercent(vehicle, "fuelPercent");
        String electricPart = !"—".equals(electricKm) ? "电 " + electricKm + " km"
                : electricPct >= 0 ? "电 " + electricPct + "%" : "";
        String fuelPart = !"—".equals(fuelKm) ? "油 " + fuelKm + " km"
                : fuelPct >= 0 ? "油 " + fuelPct + "%" : "";
        if ("— km".equals(hero) && electricPart.isEmpty() && fuelPart.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        if (!"— km".equals(hero)) sb.append(hero);
        if (!electricPart.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(electricPart);
        }
        if (!fuelPart.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(fuelPart);
        }
        return sb.toString();
    }

    static boolean shouldInterceptBack(boolean hasConfirm, boolean settingsOpen, boolean twoPageShell, int currentPage) {
        return shouldInterceptBack(hasConfirm, false, settingsOpen, twoPageShell, currentPage);
    }

    enum EdgeRightSwipeOutcome {
        NONE,
        NAVIGATE_BACK,
        EXIT_ACTIVITY
    }

    static EdgeRightSwipeOutcome resolveHomeEdgeRightSwipe(boolean hasBackTarget, float startX,
                                                           float dx, float absDy,
                                                           int edgeLimitPx, int minSwipePx) {
        if (startX > edgeLimitPx || dx <= minSwipePx || dx <= absDy * 1.8f) {
            return EdgeRightSwipeOutcome.NONE;
        }
        return hasBackTarget ? EdgeRightSwipeOutcome.NAVIGATE_BACK : EdgeRightSwipeOutcome.EXIT_ACTIVITY;
    }

    static boolean shouldInterceptBack(boolean hasConfirm, boolean vehiclePickerOpen,
                                       boolean settingsOpen, boolean twoPageShell, int currentPage) {
        return hasConfirm || vehiclePickerOpen || settingsOpen || (twoPageShell && currentPage > 0);
    }
}
