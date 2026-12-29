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
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure, deterministic JVM policy, configuration store, double-tap anti-mistouch state machine,
 * slot visual-state resolver, Xiaomi 17 Pro / 18 Pro {@code com.xiaomi.subscreencenter} readiness
 * classifier, and {@code miui.rear.*} contract helper for rear-screen car control cards.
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
    static final String KEY_PREVIEW_PAGE_MIGRATED_V2 = "rear.stage.previewMigratedV2";
    static final String KEY_CLEAN_PAYLOAD_MIGRATED_V3 = "rear.card.cleanPayloadMigratedV3";
    static final String KEY_DOUBLE_TAP = "rear.card.doubleTapConfirm";
    static final String KEY_ALLOW_LOCKED = "rear.card.allowWhileLocked";
    static final String KEY_BG_STYLE = "rear.card.bgStyle";
    static final String KEY_SLOTS_PREFIX = "rear.card.slots.";
    static final String KEY_SETUP_GUIDE_SHOWN = "rear.guide.shownOnce";

    static final String SUBSCREEN_CENTER_PACKAGE = "com.xiaomi.subscreencenter";
    static final String SETTING_SUBSCREEN_NOTIFICATION_ENABLE = "sub_screen_notification_enable";
    static final String SETTING_SUBSCREEN_NOTIFICATION_DETAIL_ENABLE = "sub_screen_notification_detail_enable";

    /**
     * Verified Xiaomi 17 Pro / 17 Pro Max hardware {@code Build.MODEL} prefixes (excluding
     * standard non-rear-screen Xiaomi 17 {@code 25099PN0BC}).
     */
    private static final Set<String> KNOWN_XIAOMI_17_PRO_MODELS = Set.of(
            "25098pn5ac",
            "25098pn5ag",
            "2509fpn0bc",
            "2509fpn0bg");

    /**
     * Verified Xiaomi 18 Pro / 18 Pro Max hardware {@code Build.MODEL} codes observed on device.
     */
    private static final Set<String> KNOWN_XIAOMI_18_PRO_MODELS = Set.of(
            "m154ff",
            "m1544f",
            "m610bb");

    /**
     * Minimum {@code com.xiaomi.subscreencenter} numeric versionCode introducing the HyperOS 4
     * Live Update ({@code live_update_*} + {@code miui.rear.rv}) third-party card pipeline
     * (2026-09 HyperOS 4 / Xiaomi 18 Pro launch baseline; older Xiaomi 17 Pro HyperOS 3 builds
     * enforce {@code sub_screen_app_registry.xml} package whitelists and drop custom cards).
     */
    static final long MIN_SUBSCREEN_LIVE_UPDATE_VERSION_CODE = 426_091_816L;

    /**
     * Unified 2026-12 {@code com.xiaomi.subscreencenter} release ({@code RELEASE-1.0.2612101509})
     * bringing full Xiaomi 18 Pro rear-screen capabilities to Xiaomi 17 Pro series.
     */
    static final long RECOMMENDED_SUBSCREEN_17PRO_VERSION_CODE = 426_121_015L;

    private static final int MIN_LIVE_UPDATE_DATE_STAMP_YYMMDD = 260918;
    private static final int RECOMMENDED_17PRO_DATE_STAMP_YYMMDD = 261210;
    private static final Pattern SUBSCREEN_DATE_STAMP_PATTERN = Pattern.compile("(2[5-9][01]\\d[0-3]\\d)\\d{0,4}");

    /**
     * SubscreenCenter whitelist-exempt business identifier: packages outside
     * {@code sub_screen_app_registry.xml} pass the whitelist check when business starts with
     * {@code live_update_}, and attaching {@code miui.rear.rv} renders our custom RemoteViews.
     *
     * <p>IMPORTANT: Never attach {@code miui.focus.param} to this notification. In HyperOS,
     * {@code miui.focus.param} enforces official {@code com.xiaomi.xms.APP_ID} signature
     * verification and causes SystemUI / SubScreenCenter on Xiaomi 17 Pro to reject or strip
     * unwhitelisted third-party rear cards that otherwise succeed via pure {@code miui.rear.param}.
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

    static final int MAX_QUICK_SLOTS = 4;
    static final long DOUBLE_TAP_WINDOW_MS = 3_500L;
    static final int MAX_SINGLE_RV_BITMAP_BYTES = 500 * 1024;

    /**
     * Enlarged native CarImage tier ceiling (320x148) feeding the 162x82dp rear-screen vehicle
     * showcase without lossy downscaling while keeping total RemoteViews bitmaps well below 500 KB.
     */
    static final int CAR_THUMB_MAX_W_PX = 320;
    static final int CAR_THUMB_MAX_H_PX = 148;
    static final int SLOT_ICON_SIDE_PX = 64;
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

    /**
     * Compatibility tier of the installed {@code com.xiaomi.subscreencenter} system package.
     */
    enum SubScreenCenterStatus {
        /** Component absent (non-Xiaomi or non-rear-screen model). */
        NOT_INSTALLED,
        /** Pre-HyperOS 4 legacy build (e.g. un-updated Xiaomi 17 Pro on early HyperOS 3) that drops non-whitelist third-party cards. */
        LEGACY_BLOCKED,
        /** Early HyperOS 4 build (>= 2026-09, < 2026-12 unified release): works on 18 Pro; 17 Pro users advised to update if card missing. */
        TRANSITIONAL,
        /** Modern unified SubScreenCenter (>= RELEASE-1.0.2612101509 / 426121015). */
        READY
    }

    /**
     * Visual state of a quick-action control button on the rear card &amp; main-screen preview,
     * mirroring {@link PhoneCockpitCard}'s active/unlocked/ready states plus 2nd-tap confirmation.
     */
    enum SlotVisualState {
        CONFIRM_WAIT,
        ACTIVE,
        READY_IDLE,
        DISABLED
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
                List.of(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.TRUNK));
    }

    /**
     * Heals legacy v1.0.0–v1.0.3 {@code rear.stage.previewEnabled = false} values persisted when
     * users saved {@link WearDialStudioDialog} while {@link Config#DEFAULT} defaulted the preview
     * toggle to {@code false} (relying on the old {@code hasHardwareRearDisplay || cardEnabled}
     * fallback). Runs at most once on supported rear-screen devices so subsequent intentional user
     * toggles in v1.0.5+ remain respected.
     */
    static void migrateLegacyPreviewPrefIfNeeded(
            SharedPreferences prefs,
            boolean isSupportedRearScreenDevice) {
        if (prefs == null || !isSupportedRearScreenDevice) return;
        if (prefs.getBoolean(KEY_PREVIEW_PAGE_MIGRATED_V2, false)) return;
        SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_PREVIEW_PAGE_MIGRATED_V2, true);
        if (!prefs.getBoolean(KEY_PREVIEW_PAGE, false)) {
            editor.putBoolean(KEY_PREVIEW_PAGE, true);
        }
        editor.apply();
    }

    static Config loadConfig(SharedPreferences prefs, String vehicleScopeKey) {
        return loadConfig(prefs, vehicleScopeKey, false);
    }

    static Config loadConfig(
            SharedPreferences prefs,
            String vehicleScopeKey,
            boolean defaultPreviewPageEnabled) {
        if (prefs == null) {
            return new Config(
                    Config.DEFAULT.enabled(),
                    defaultPreviewPageEnabled,
                    Config.DEFAULT.doubleTapConfirm(),
                    Config.DEFAULT.allowWhileLocked(),
                    Config.DEFAULT.backgroundStyle(),
                    Config.DEFAULT.preferredSlots());
        }
        if (defaultPreviewPageEnabled) {
            migrateLegacyPreviewPrefIfNeeded(prefs, true);
        }
        boolean enabled = prefs.getBoolean(KEY_ENABLED, false);
        boolean preview = prefs.contains(KEY_PREVIEW_PAGE)
                ? prefs.getBoolean(KEY_PREVIEW_PAGE, defaultPreviewPageEnabled)
                : defaultPreviewPageEnabled;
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
        if (prefs != null) {
            prefs.edit()
                    .putBoolean(KEY_PREVIEW_PAGE, previewEnabled)
                    .putBoolean(KEY_PREVIEW_PAGE_MIGRATED_V2, true)
                    .apply();
        }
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

    static boolean hasShownSetupGuideOnce(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_SETUP_GUIDE_SHOWN, false);
    }

    static void saveSetupGuideShownOnce(SharedPreferences prefs, boolean shown) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_SETUP_GUIDE_SHOWN, shown).apply();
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

    static boolean isLikelyXiaomi17Series(String model, String marketName) {
        String normModel = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_17_PRO_MODELS.contains(normModel)) {
            return true;
        }
        String combined = ((marketName == null ? "" : marketName) + " " + normModel)
                .toLowerCase(Locale.ROOT);
        return combined.contains("17 pro") || combined.contains("17pro");
    }

    static boolean isFoldOrFlipFormFactor(String model, String marketName) {
        String combined = ((marketName == null ? "" : marketName) + " " + (model == null ? "" : model))
                .toLowerCase(Locale.ROOT);
        return combined.contains("fold") || combined.contains("flip") || combined.contains("pad");
    }

    static boolean isKnownXiaomiRearScreenModel(String model, String marketName) {
        if (isFoldOrFlipFormFactor(model, marketName)) {
            return false;
        }
        String normModel = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_17_PRO_MODELS.contains(normModel)
                || KNOWN_XIAOMI_18_PRO_MODELS.contains(normModel)) {
            return true;
        }
        String combined = ((marketName == null ? "" : marketName) + " " + normModel)
                .toLowerCase(Locale.ROOT);
        return combined.contains("17 pro")
                || combined.contains("17pro")
                || combined.contains("18 pro")
                || combined.contains("18pro");
    }

    static boolean isCompactRearDisplayDimensions(
            int displayWidthPx,
            int displayHeightPx,
            int primaryWidthPx,
            int primaryHeightPx) {
        if (displayWidthPx <= 0 || displayHeightPx <= 0) {
            return true;
        }
        int rearMax = Math.max(displayWidthPx, displayHeightPx);
        if (rearMax > 1440) {
            return false;
        }
        int primaryMax = Math.max(primaryWidthPx, primaryHeightPx);
        if (primaryMax > 0 && rearMax >= Math.round(primaryMax * 0.72f)) {
            return false;
        }
        return true;
    }

    /**
     * Strictly gates Xiaomi 17/18 Pro rear-screen UI &amp; notification card to real Xiaomi
     * rear-screen models (hardware compact rear display, preinstalled {@code com.xiaomi.subscreencenter},
     * or verified Xiaomi 17/18 Pro model codes), hiding all rear-screen tabs/switches/pages on
     * non-Xiaomi phones, regular Xiaomi/Redmi slab phones, and foldables without {@code subscreencenter}.
     */
    static boolean isSupportedRearScreenDevice(
            boolean isXiaomiRomOrDevice,
            boolean hasHardwareRearDisplay,
            SubScreenCenterStatus subScreenCenterStatus,
            String model,
            String marketName) {
        if (!isXiaomiRomOrDevice) {
            return false;
        }
        if (subScreenCenterStatus != null && subScreenCenterStatus != SubScreenCenterStatus.NOT_INSTALLED) {
            return true;
        }
        if (isFoldOrFlipFormFactor(model, marketName)) {
            return false;
        }
        return hasHardwareRearDisplay || isKnownXiaomiRearScreenModel(model, marketName);
    }

    static SubScreenCenterStatus evaluateSubScreenCenterStatus(
            boolean installed,
            long versionCode,
            String versionName) {
        if (!installed) {
            return SubScreenCenterStatus.NOT_INSTALLED;
        }
        if (versionCode >= RECOMMENDED_SUBSCREEN_17PRO_VERSION_CODE) {
            return SubScreenCenterStatus.READY;
        }
        if (versionCode >= MIN_SUBSCREEN_LIVE_UPDATE_VERSION_CODE) {
            return SubScreenCenterStatus.TRANSITIONAL;
        }
        int dateStamp = extractSubScreenDateStampYyMmDd(versionName);
        if (dateStamp >= RECOMMENDED_17PRO_DATE_STAMP_YYMMDD) {
            return SubScreenCenterStatus.READY;
        }
        if (dateStamp >= MIN_LIVE_UPDATE_DATE_STAMP_YYMMDD) {
            return SubScreenCenterStatus.TRANSITIONAL;
        }
        if (versionCode > 0L || dateStamp > 0) {
            return SubScreenCenterStatus.LEGACY_BLOCKED;
        }
        return SubScreenCenterStatus.TRANSITIONAL;
    }

    static int extractSubScreenDateStampYyMmDd(String versionName) {
        if (versionName == null || versionName.isEmpty()) return -1;
        Matcher m = SUBSCREEN_DATE_STAMP_PATTERN.matcher(versionName);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    static String formatSubScreenVersionShort(String versionName, long versionCode) {
        if (versionName != null && !versionName.trim().isEmpty()) {
            String clean = versionName.trim();
            if (clean.regionMatches(true, 0, "RELEASE-", 0, "RELEASE-".length())) {
                clean = clean.substring("RELEASE-".length());
            }
            // Trim trailing HHMM from e.g. 1.0.2612101509 -> 1.0.261210 for compact pill display
            int lastDot = clean.lastIndexOf('.');
            if (lastDot > 0 && clean.length() - lastDot - 1 >= 10) {
                String tail = clean.substring(lastDot + 1);
                if (tail.chars().allMatch(Character::isDigit)) {
                    clean = clean.substring(0, lastDot + 1) + tail.substring(0, 6);
                }
            }
            return clean;
        }
        return versionCode > 0L ? String.valueOf(versionCode) : "未知版本";
    }

    static Boolean parseNullableToggleSetting(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if ("1".equals(t) || "true".equalsIgnoreCase(t)) return Boolean.TRUE;
        if ("0".equals(t) || "false".equalsIgnoreCase(t)) return Boolean.FALSE;
        return null;
    }

    /**
     * Filters out display-1 home/desktop activities (such as {@code com.xiaomi.subscreencenter.SubScreenLauncher})
     * so main-screen settings jumps never accidentally start the rear-screen desktop shell on display 0.
     */
    static boolean isSafeSubScreenSettingsActivityName(String className) {
        if (className == null || className.trim().isEmpty()) return false;
        String lower = className.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("launcher") || lower.contains("home") || lower.contains("aod") || lower.contains("panel")) {
            return false;
        }
        return lower.contains("setting") || lower.contains("config") || lower.contains("manage") || lower.contains("preference");
    }

    /**
     * Matches Xiaomi's built-in secondary rear screen while filtering out virtual displays
     * (such as {@code scrcpy}, Miracast, or screen recorders).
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

    static boolean shouldShowStageThirdPage(
            boolean isSupportedRearScreenDevice,
            boolean previewPageEnabled) {
        return isSupportedRearScreenDevice && previewPageEnabled;
    }

    static boolean shouldShowStudioRearScope(boolean isSupportedRearScreenDevice) {
        return isSupportedRearScreenDevice;
    }

    /**
     * Builds the minimal v1.0.0-proven {@code miui.rear.param} JSON contract accepted by
     * {@code com.xiaomi.subscreencenter} on both Xiaomi 17 Pro and Xiaomi 18 Pro without
     * triggering HyperOS focus-notification whitelist signature rejection.
     */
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
        return estimateSingleRvBitmapBytes(carW, carH, includeBgFrame, MAX_QUICK_SLOTS);
    }

    static int estimateSingleRvBitmapBytes(int carW, int carH, boolean includeBgFrame, int iconSlotCount) {
        int carBytes = (carW > 0 && carH > 0) ? (carW * carH * 4) : 0;
        int bgBytes = includeBgFrame ? (BG_FRAME_W_PX * BG_FRAME_H_PX * 4) : 0;
        int iconBytes = Math.max(0, iconSlotCount) * (SLOT_ICON_SIDE_PX * SLOT_ICON_SIDE_PX * 4);
        return carBytes + bgBytes + iconBytes;
    }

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

    static String formatRearTitle(PhoneCockpitCard.Model model) {
        if (model == null) return "等待绑定车辆";
        if (!model.showTitle()) return "";
        return model.title() == null ? "" : model.title().trim();
    }

    static String formatRearHeroLine(PhoneCockpitCard.Model model) {
        if (model == null) return "--";
        String num = model.heroNumber() == null ? "--" : model.heroNumber().trim();
        String unit = model.heroUnit() == null ? "" : model.heroUnit().trim();
        String base = unit.isEmpty() ? num : (num + " " + unit);
        if (model.energyBars() != null && !model.energyBars().isEmpty()) {
            PhoneCockpitCard.EnergyBarModel primaryBar = model.energyBars().get(0);
            if (primaryBar != null && primaryBar.hasPercent() && primaryBar.percent() > 0 && !unit.contains("%")) {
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
            return "再点一次确认「" + armedConfirmLabel + "」";
        }
        if (transientFeedback != null && !transientFeedback.trim().isEmpty()) {
            return transientFeedback.trim();
        }
        if (model == null) return "等待车况同步";
        if (model.antiCrossoverBanner() != null && !model.antiCrossoverBanner().trim().isEmpty()) {
            return "防串车保护中 · 请在主屏确认车辆";
        }
        if (!model.readOnly() && !model.armed()) {
            return "未开启允许车控 · 点此打开主屏";
        }
        String motion = model.motionText() == null ? "" : model.motionText().trim();
        String updated = PhoneCockpitCard.compactCapsuleTimeText(model.updatedText());
        if (!motion.isEmpty() && !updated.isEmpty() && !"刷新车况".equals(updated)) {
            return motion + " · " + updated;
        }
        if (!motion.isEmpty()) return motion;
        return updated.isEmpty() ? "车况就绪" : updated;
    }

    static SlotVisualState resolveSlotVisualState(
            PhoneCockpitCard.TileModel tile,
            boolean armed,
            boolean waitingSecondTap) {
        if (tile == null) return SlotVisualState.DISABLED;
        if (waitingSecondTap) return SlotVisualState.CONFIRM_WAIT;
        if (!armed || !tile.ready()) return SlotVisualState.DISABLED;
        if (tile.active()) return SlotVisualState.ACTIVE;
        return SlotVisualState.READY_IDLE;
    }

    /**
     * Produces a compact (2-4 Chinese character) semantic title for accessibility and notification
     * mirror actions (the rear card visual buttons themselves render in caption-free pure-icon mode).
     */
    static String formatSlotButtonText(PhoneCockpitCard.TileModel tile, boolean waitingSecondTap) {
        if (tile == null) return "--";
        if (waitingSecondTap) {
            return "再确认";
        }
        String sub = tile.subtitle() == null ? "" : tile.subtitle().trim();
        if ("同步中".equals(sub)) {
            return "同步中";
        }
        if (tile.slotAction() == CarAction.LOCK || tile.iconAction() == CarAction.LOCK) {
            if ("当前未锁".equals(sub)) {
                return "未上锁";
            }
            if ("已上锁".equals(sub)) {
                return "已上锁";
            }
            if (tile.ready() && tile.slotAction() == CarAction.LOCK && sub.isEmpty()) {
                String rawLbl = tile.label() == null ? "" : tile.label().trim();
                if ("车锁".equals(rawLbl) || rawLbl.isEmpty()) {
                    return tile.unlockedIcon() ? "未上锁" : "已上锁";
                }
            }
        }
        return compactActionLabel(tile.label());
    }

    /**
     * Label shown for a mapped rear quick-action slot (e.g. {@code 车锁}, {@code 窗微开}).
     */
    static String formatSlotAssignmentTitle(PhoneCockpitCard.TileModel tile) {
        if (tile == null) return "未设";
        if (tile.slotAction() == CarAction.LOCK && tile.iconAction() == CarAction.LOCK) {
            return "车锁";
        }
        return compactActionLabel(tile.label());
    }

    /**
     * Compact single-line 4-column assignment pill label (e.g. {@code 1 · 车锁}) aligned 1:1 below the
     * 4 borderless rear-screen icon buttons without wrapping or ellipsis on narrow phones.
     */
    static String formatCompactSlotPillLabel(int zeroBasedIndex, PhoneCockpitCard.TileModel tile) {
        return (zeroBasedIndex + 1) + " · " + formatSlotAssignmentTitle(tile);
    }

    static String compactActionLabel(String rawLabel) {
        if (rawLabel == null || rawLabel.trim().isEmpty()) return "车控";
        String label = rawLabel.trim();
        return switch (label) {
            case "车窗全开" -> "窗全开";
            case "车窗微开" -> "窗微开";
            case "快速升温", "极速升温", "急速升温" -> "快升温";
            case "快速降温", "极速降温" -> "快降温";
            case "哨兵模式" -> "哨兵";
            case "方向盘加热" -> "盘加热";
            case "座椅加热" -> "椅加热";
            case "座椅通风" -> "椅通风";
            default -> label.length() > 4 ? label.substring(0, 4) : label;
        };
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
            return !Objects.equals(previous.vehicleScope, next.vehicleScope)
                    || !Objects.equals(previous.title, next.title)
                    || !Objects.equals(previous.heroLine, next.heroLine)
                    || !Objects.equals(previous.slotsSignature, next.slotsSignature)
                    || !Objects.equals(previous.carBitmapKey, next.carBitmapKey);
        }
    }
}
