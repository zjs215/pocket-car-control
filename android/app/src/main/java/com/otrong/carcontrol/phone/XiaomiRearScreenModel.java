package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.view.Display;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure, deterministic JVM policy, configuration store, double-tap anti-mistouch state machine,
 * and {@code com.xiaomi.subscreencenter} {@code miui.rear.*} contract helper for Xiaomi 17 Pro /
 * 18 Pro series rear-screen car control cards.
 *
 * <p>Operates strictly as a read-only telemetry &amp; command-proxy consumer alongside
 * {@link PhoneCockpitCard}:
 * <ul>
 *   <li>Never detaches or reparents {@link PhoneCockpitCard.KeepAliveWidgetContainer};</li>
 *   <li>Never mutates {@link GalaxyWidgets#carImage()} raw Bluetooth-key pixel signature state.</li>
 * </ul>
 */
final class XiaomiRearScreenModel {

    static final String PREFS_NAME = "xiaomi_rear_cockpit_prefs";
    static final String KEY_ENABLED = "rear.card.enabled";
    static final String KEY_PREVIEW_PAGE = "rear.stage.previewEnabled";
    static final String KEY_DOUBLE_TAP = "rear.card.doubleTapConfirm";
    static final String KEY_ALLOW_LOCKED = "rear.card.allowWhileLocked";
    static final String KEY_BG_STYLE = "rear.card.bgStyle";
    static final String KEY_SLOTS_PREFIX = "rear.card.slots.";

    /**
     * SubscreenCenter whitelist-exempt business identifier: packages outside
     * {@code sub_screen_app_registry.xml} pass the whitelist check when business starts with
     * {@code live_update_}, and attaching {@code miui.rear.rv} renders our custom RemoteViews.
     */
    static final String REAR_BUSINESS_LIVE_UPDATE = "live_update_progress";
    static final String EXTRA_REAR_PARAM = "miui.rear.param";
    static final String EXTRA_REAR_RV = "miui.rear.rv";
    static final String EXTRA_REAR_RV_AOD = "miui.rear.rvAOD";
    static final String EXTRA_REAR_PICS = "miui.rear.pics";
    static final String EXTRA_REAR_ACTIONS = "miui.rear.actions";
    static final String PIC_KEY_COVER = "miui.rear.pic_cover";
    static final String ACTION_KEY_PREV = "miui.rear.action_previous";
    static final String ACTION_KEY_MAIN = "miui.rear.action_play_pause";
    static final String ACTION_KEY_NEXT = "miui.rear.action_next";

    static final int MAX_QUICK_SLOTS = 3;
    static final long DOUBLE_TAP_WINDOW_MS = 3_500L;
    static final int MAX_SINGLE_RV_BITMAP_BYTES = 500 * 1024;
    static final int CAR_THUMB_MAX_W_PX = 216;
    static final int CAR_THUMB_MAX_H_PX = 136;
    static final int BG_FRAME_W_PX = 128;
    static final int BG_FRAME_H_PX = 78;

    /** Logical rear display proportions on Xiaomi 17/18 Pro Max (976x596 @ 450dpi = 347x212dp, left 105dp cutout). */
    static final float REAR_TOTAL_WIDTH_DP = 347f;
    static final float REAR_TOTAL_HEIGHT_DP = 212f;
    static final float REAR_CUTOUT_LEFT_DP = 105f;

    private XiaomiRearScreenModel() {}

    enum BackgroundStyle {
        HYPER_GLOW("hyper_glow", "澎湃流光"),
        CAR_PALETTE("car_palette", "实车取色"),
        PURE_OLED("pure_oled", "纯黑省电");

        final String id;
        final String label;

        BackgroundStyle(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static BackgroundStyle fromId(String raw) {
            if (raw != null) {
                for (BackgroundStyle style : values()) {
                    if (style.id.equalsIgnoreCase(raw.trim())) {
                        return style;
                    }
                }
            }
            return HYPER_GLOW;
        }

        BackgroundStyle next() {
            BackgroundStyle[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    record Config(
            boolean enabled,
            boolean previewPageEnabled,
            boolean doubleTapConfirm,
            boolean allowWhileLocked,
            BackgroundStyle backgroundStyle,
            List<CarAction> preferredSlots) {

        static final Config DEFAULT = new Config(
                false,
                false,
                true,
                false,
                BackgroundStyle.HYPER_GLOW,
                List.of(CarAction.LOCK, CarAction.CLIMATE, CarAction.TRUNK));
    }

    static Config loadConfig(SharedPreferences prefs, String vehicleScopeKey) {
        if (prefs == null) return Config.DEFAULT;
        boolean enabled = prefs.getBoolean(KEY_ENABLED, false);
        boolean preview = prefs.getBoolean(KEY_PREVIEW_PAGE, false);
        boolean doubleTap = prefs.getBoolean(KEY_DOUBLE_TAP, true);
        boolean allowLocked = prefs.getBoolean(KEY_ALLOW_LOCKED, false);
        BackgroundStyle style = BackgroundStyle.fromId(prefs.getString(KEY_BG_STYLE, BackgroundStyle.HYPER_GLOW.id));
        String rawSlots = prefs.getString(KEY_SLOTS_PREFIX + sanitizeScope(vehicleScopeKey), "");
        List<CarAction> parsed = parseSlotCsv(rawSlots);
        return new Config(enabled, preview, doubleTap, allowLocked, style, parsed);
    }

    static void saveEnabled(SharedPreferences prefs, boolean enabled) {
        if (prefs != null) prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    static void savePreviewPageEnabled(SharedPreferences prefs, boolean previewEnabled) {
        if (prefs != null) prefs.edit().putBoolean(KEY_PREVIEW_PAGE, previewEnabled).apply();
    }

    static void saveDoubleTapConfirm(SharedPreferences prefs, boolean doubleTap) {
        if (prefs != null) prefs.edit().putBoolean(KEY_DOUBLE_TAP, doubleTap).apply();
    }

    static void saveAllowWhileLocked(SharedPreferences prefs, boolean allowLocked) {
        if (prefs != null) prefs.edit().putBoolean(KEY_ALLOW_LOCKED, allowLocked).apply();
    }

    static void saveBackgroundStyle(SharedPreferences prefs, BackgroundStyle style) {
        if (prefs != null && style != null) {
            prefs.edit().putString(KEY_BG_STYLE, style.id).apply();
        }
    }

    static void savePreferredSlots(SharedPreferences prefs, String vehicleScopeKey, List<CarAction> slots) {
        if (prefs == null) return;
        List<String> ids = new ArrayList<>();
        if (slots != null) {
            for (CarAction a : slots) {
                if (a != null && !ids.contains(a.id) && ids.size() < MAX_QUICK_SLOTS) {
                    ids.add(a.id);
                }
            }
        }
        prefs.edit().putString(KEY_SLOTS_PREFIX + sanitizeScope(vehicleScopeKey), String.join(",", ids)).apply();
    }

    private static String sanitizeScope(String scope) {
        if (scope == null || scope.trim().isEmpty()) return "default";
        return scope.trim().replaceAll("[^A-Za-z0-9_#-]", "_");
    }

    static List<CarAction> parseSlotCsv(String csv) {
        if (csv == null || csv.trim().isEmpty()) return Collections.emptyList();
        List<CarAction> result = new ArrayList<>();
        for (String token : csv.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            CarAction action = CarAction.fromId(t);
            if (action != null && !result.contains(action)) {
                result.add(action);
                if (result.size() >= MAX_QUICK_SLOTS) break;
            }
        }
        return Collections.unmodifiableList(result);
    }

    static boolean isXiaomiManufacturer(String manufacturer, String brand) {
        String m = manufacturer == null ? "" : manufacturer.trim().toLowerCase(Locale.ROOT);
        String b = brand == null ? "" : brand.trim().toLowerCase(Locale.ROOT);
        return m.contains("xiaomi") || b.contains("xiaomi") || b.contains("redmi") || b.contains("poco");
    }

    /**
     * Matches Xiaomi's built-in secondary rear screen while filtering out virtual displays
     * (such as {@code scrcpy}, Miracast, or screen recorders).
     * Both built-in panels originate from the local display adapter and share the built-in display name,
     * with {@code displayId != DEFAULT_DISPLAY} and without {@link Display#FLAG_PRIVATE}.
     */
    static boolean isMatchingRearBuiltInDisplay(
            int displayId,
            String displayName,
            int displayFlags,
            String defaultDisplayName) {
        if (displayId == Display.DEFAULT_DISPLAY || displayId < 0) return false;
        if ((displayFlags & Display.FLAG_PRIVATE) != 0) return false;
        if (defaultDisplayName == null || defaultDisplayName.trim().isEmpty()) return false;
        return defaultDisplayName.equals(displayName);
    }

    static boolean isRearDisplayStateInteractive(int displayState) {
        return displayState == Display.STATE_ON || displayState == Display.STATE_VR;
    }

    /**
     * Determines whether {@link PhoneCockpitCard.StageView} exposes Page 2 ({@code 背屏卡片}) alongside
     * Page 0 ({@code 原生座舱}) and Page 1 ({@code 官方卡片}) inside the {@code 座舱} tab.
     */
    static boolean shouldShowStageThirdPage(
            boolean hasHardwareRearDisplay,
            boolean cardEnabled,
            boolean previewPageEnabled) {
        return hasHardwareRearDisplay || cardEnabled || previewPageEnabled;
    }

    /**
     * Determines whether {@link WearDialStudioDialog} shows the 3-way top scope segment
     * ({@code 手机座舱 | 背屏卡片 | 穿戴表盘}).
     */
    static boolean shouldShowStudioRearScope(
            boolean isXiaomiRomOrDevice,
            boolean hasHardwareRearDisplay,
            boolean cardEnabled,
            boolean previewPageEnabled) {
        return isXiaomiRomOrDevice || hasHardwareRearDisplay || cardEnabled || previewPageEnabled;
    }

    static String buildRearParamJson() {
        try {
            return new JSONObject()
                    .put("rear_param_v1", new JSONObject().put("business", REAR_BUSINESS_LIVE_UPDATE))
                    .toString();
        } catch (JSONException impossible) {
            return "{\"rear_param_v1\":{\"business\":\"live_update_progress\"}}";
        }
    }

    static int estimateSingleRvBitmapBytes(int carW, int carH, boolean includeBgFrame) {
        int carBytes = (carW > 0 && carH > 0) ? (carW * carH * 4) : 0;
        int bgBytes = includeBgFrame ? (BG_FRAME_W_PX * BG_FRAME_H_PX * 4) : 0;
        return carBytes + bgBytes;
    }

    /**
     * Resolves up to 3 quick-action slots for the rear card, honoring user-configured slots first,
     * falling back to ready tiles from {@link PhoneCockpitCard.Model#tiles()}, and filtering by
     * {@link VehicleType#allowsAction(CarAction)}.
     */
    static List<PhoneCockpitCard.TileModel> resolveDisplaySlots(
            BrandConfig brand,
            PhoneCockpitCard.Model cockpitModel,
            List<CarAction> preferredSlots) {
        if (cockpitModel == null || cockpitModel.readOnly()) return Collections.emptyList();
        List<PhoneCockpitCard.TileModel> tiles = cockpitModel.tiles() == null
                ? Collections.emptyList()
                : cockpitModel.tiles();
        if (tiles.isEmpty()) return Collections.emptyList();

        VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
        List<PhoneCockpitCard.TileModel> selected = new ArrayList<>(MAX_QUICK_SLOTS);
        Set<CarAction> used = new LinkedHashSet<>();

        if (preferredSlots != null) {
            for (CarAction pref : preferredSlots) {
                if (pref == null || !vType.allowsAction(pref)) continue;
                PhoneCockpitCard.TileModel match = findMatchingTile(tiles, pref);
                if (match != null && used.add(match.slotAction())) {
                    selected.add(match);
                    if (selected.size() >= MAX_QUICK_SLOTS) return selected;
                }
            }
        }

        for (PhoneCockpitCard.TileModel tile : tiles) {
            if (tile == null || tile.slotAction() == null) continue;
            if (!vType.allowsAction(tile.slotAction()) && !tile.slotAction().id.startsWith("lynk_")) continue;
            if (used.add(tile.slotAction())) {
                selected.add(tile);
                if (selected.size() >= MAX_QUICK_SLOTS) break;
            }
        }
        return selected;
    }

    private static PhoneCockpitCard.TileModel findMatchingTile(
            List<PhoneCockpitCard.TileModel> tiles, CarAction target) {
        for (PhoneCockpitCard.TileModel t : tiles) {
            if (t == null || t.slotAction() == null) continue;
            if (t.slotAction() == target || t.iconAction() == target) {
                return t;
            }
        }
        return null;
    }

    static String formatRearHeroLine(PhoneCockpitCard.Model model) {
        if (model == null) return "--";
        String num = model.heroNumber() == null ? "--" : model.heroNumber().trim();
        String unit = model.heroUnit() == null ? "" : model.heroUnit().trim();
        String base = unit.isEmpty() ? num : (num + " " + unit);
        if (model.energyBars() != null && !model.energyBars().isEmpty()) {
            PhoneCockpitCard.EnergyBarModel primaryBar = model.energyBars().get(0);
            if (primaryBar != null && primaryBar.percent() > 0 && !unit.contains("%")) {
                return base + " · " + primaryBar.percent() + "%";
            }
        }
        return base;
    }

    static String formatRearSubtitle(
            PhoneCockpitCard.Model model,
            String transientFeedback,
            String armedConfirmLabel) {
        if (armedConfirmLabel != null && !armedConfirmLabel.isEmpty()) {
            return "再点一次确认「" + armedConfirmLabel + "」(3.5秒内)";
        }
        if (transientFeedback != null && !transientFeedback.trim().isEmpty()) {
            return transientFeedback.trim();
        }
        if (model == null) return "等待车况同步";
        if (model.antiCrossoverBanner() != null && !model.antiCrossoverBanner().trim().isEmpty()) {
            return "防串车保护中 · 请翻转主屏确认车辆";
        }
        if (!model.readOnly() && !model.armed()) {
            return "未开启允许车控 · 点击进入主屏开启";
        }
        String motion = model.motionText() == null ? "" : model.motionText().trim();
        String updated = PhoneCockpitCard.compactCapsuleTimeText(model.updatedText());
        if (!motion.isEmpty() && !updated.isEmpty() && !"刷新车况".equals(updated)) {
            return motion + " · " + updated;
        }
        if (!motion.isEmpty()) return motion;
        return updated.isEmpty() ? "车况就绪" : updated;
    }

    static String formatSlotButtonText(PhoneCockpitCard.TileModel tile, boolean waitingSecondTap) {
        if (tile == null) return "--";
        String label = tile.label() == null || tile.label().trim().isEmpty() ? "车控" : tile.label().trim();
        if (waitingSecondTap) {
            return "确认" + label;
        }
        if (tile.slotAction() == CarAction.LOCK || tile.iconAction() == CarAction.LOCK) {
            if (tile.ready()) {
                return tile.unlockedIcon() ? "已解锁" : "已上锁";
            }
        }
        if (tile.active()) {
            return label + "·开";
        }
        return label;
    }

    enum TapOutcome {
        ARMED_WAIT_SECOND_TAP,
        EXECUTE_NOW
    }

    /**
     * Prevents accidental lock/trunk activation when the phone is placed face-down on a table or inside a pocket.
     */
    static final class DoubleTapGate {
        private CarAction pendingAction;
        private String pendingVehicleScope = "";
        private long expiresAtElapsedMs;

        synchronized TapOutcome onSlotTapped(
                CarAction action,
                String vehicleScope,
                boolean requireDoubleTap,
                long nowElapsedMs) {
            String safeScope = vehicleScope == null ? "" : vehicleScope;
            if (!requireDoubleTap || action == null) {
                clear();
                return TapOutcome.EXECUTE_NOW;
            }
            if (pendingAction == action
                    && safeScope.equals(pendingVehicleScope)
                    && nowElapsedMs < expiresAtElapsedMs) {
                clear();
                return TapOutcome.EXECUTE_NOW;
            }
            pendingAction = action;
            pendingVehicleScope = safeScope;
            expiresAtElapsedMs = nowElapsedMs + DOUBLE_TAP_WINDOW_MS;
            return TapOutcome.ARMED_WAIT_SECOND_TAP;
        }

        synchronized CarAction activePendingAction(String vehicleScope, long nowElapsedMs) {
            String safeScope = vehicleScope == null ? "" : vehicleScope;
            if (pendingAction == null || nowElapsedMs >= expiresAtElapsedMs || !safeScope.equals(pendingVehicleScope)) {
                if (nowElapsedMs >= expiresAtElapsedMs) {
                    clear();
                }
                return null;
            }
            return pendingAction;
        }

        synchronized void clear() {
            pendingAction = null;
            pendingVehicleScope = "";
            expiresAtElapsedMs = 0L;
        }
    }

    record CardSnapshotKey(
            String vehicleScope,
            String title,
            String heroLine,
            String subtitleLine,
            String slotsSignature,
            String carBitmapKey,
            BackgroundStyle bgStyle,
            boolean urgentInteractiveState) {

        static boolean shouldRepost(
                CardSnapshotKey previous,
                CardSnapshotKey next,
                boolean rearDisplayActive) {
            if (next == null) return false;
            if (previous == null) return true;
            if (previous.equals(next)) return false;
            if (rearDisplayActive || next.urgentInteractiveState() || previous.urgentInteractiveState()) {
                return true;
            }
            // While rear display is OFF or in AOD DOZE, only repost if vehicle, hero range, or lock/slot state changed
            // (suppressing minor timestamp-only refreshes that would replay rvAOD layout transitions).
            return !Objects.equals(previous.vehicleScope, next.vehicleScope)
                    || !Objects.equals(previous.title, next.title)
                    || !Objects.equals(previous.heroLine, next.heroLine)
                    || !Objects.equals(previous.slotsSignature, next.slotsSignature)
                    || !Objects.equals(previous.carBitmapKey, next.carBitmapKey);
        }
    }
}
