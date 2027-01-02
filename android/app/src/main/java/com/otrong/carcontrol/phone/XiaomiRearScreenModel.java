package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.view.Display;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure, deterministic JVM policy, configuration store, double-tap anti-mistouch state machine,
 * slot visual-state resolver, dual-camera cutout EV/Fuel percentage ring solver, Xiaomi 17 Pro /
 * 18 Pro {@code com.xiaomi.subscreencenter} readiness classifier, and {@code miui.rear.*} contract
 * helper for rear-screen car control cards.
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
    static final String KEY_CLEAN_PAYLOAD_MIGRATED_V4 = "rear.card.cleanPayloadMigratedV4";
    static final String KEY_DOUBLE_TAP = "rear.card.doubleTapConfirm";
    static final String KEY_ALLOW_LOCKED = "rear.card.allowWhileLocked";
    static final String KEY_BG_STYLE = "rear.card.bgStyle";
    static final String KEY_SHOW_BUTTON_BG = "rear.card.showButtonBg";
    static final String KEY_LENS_RING_MODE = "rear.card.lensRingMode";
    static final String KEY_LENS_RING_SCALE = "rear.card.lensRingScale";
    static final String KEY_LENS_RING_OFFSET = "rear.card.lensRingOffset";
    static final String KEY_SLOTS_PREFIX = "rear.card.slots.";
    static final String KEY_SETUP_GUIDE_SHOWN = "rear.guide.shownOnce";
    static final String KEY_DISCOVERY_BANNER_DISMISSED = "rear.discovery.bannerDismissed";

    static final String STAGE_LABEL_NATIVE_COCKPIT = "原生座舱";
    static final String STAGE_LABEL_OFFICIAL_CARD = "官方卡片";
    static final String STAGE_LABEL_XIAOMI_REAR = "妙享背屏";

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
     * Verified Xiaomi 18 Pro (madrid, 912x596) &amp; 18 Pro Max (hongkong, 976x596) hardware
     * {@code Build.MODEL} codes across China, Global, India, and pre-release firmware builds.
     */
    private static final Set<String> KNOWN_XIAOMI_18_PRO_MODELS = Set.of(
            "2609bpn61c",
            "2609bpn61g",
            "2609bpn61i",
            "2611fpnfac",
            "2611fpnfag",
            "2611fpnfar",
            "m154ff",
            "m1544f",
            "m610bb");

    private static final Set<String> KNOWN_XIAOMI_17_PRO_CODENAMES = Set.of(
            "pandora",
            "popsicle");

    private static final Set<String> KNOWN_XIAOMI_18_PRO_CODENAMES = Set.of(
            "madrid",
            "hongkong");

    static final long MIN_SUBSCREEN_LIVE_UPDATE_VERSION_CODE = 426_091_816L;
    static final long RECOMMENDED_SUBSCREEN_17PRO_VERSION_CODE = 426_121_015L;

    private static final int MIN_LIVE_UPDATE_DATE_STAMP_YYMMDD = 260918;
    private static final int RECOMMENDED_17PRO_DATE_STAMP_YYMMDD = 261210;
    private static final Pattern SUBSCREEN_DATE_STAMP_PATTERN = Pattern.compile("(2[5-9][01]\\d[0-3]\\d)\\d{0,4}");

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
    static final String SLOT_ID_REFRESH = "refresh";
    static final String REFRESH_ACTION_LABEL = "刷新车况";
    static final String REFRESH_SHORT_LABEL = "刷新";
    static final String QUARK_REAR_UPDATE_FOLDER = "小米背屏官方软件更新包";

    static String formatSubScreenSettingsToast(boolean directOverlayActive, boolean openedDirectly) {
        if (directOverlayActive) {
            return "无通知直显不依赖系统背屏通知 · 建议在「背屏通知」中取消勾选口袋车控，避免后台提醒弹「你有一条新消息」";
        }
        return openedDirectly
                ? "请在「背屏通知 / 动态通知」中开启总开关并勾选口袋车控"
                : "请在系统「设置 → 妙享背屏（或百变背屏）→ 背屏通知」中开启并勾选口袋车控";
    }

    static String formatSubScreenSettingsToast(
            XiaomiRearEnhancementPolicy.CarrierMode mode,
            boolean openedDirectly) {
        XiaomiRearEnhancementPolicy.CarrierMode safe = mode == null
                ? XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD : mode;
        if (safe.usesDirectRearOverlay()) {
            return formatSubScreenSettingsToast(true, openedDirectly);
        }
        if (safe.requiresOngoingNotification()) {
            return formatSubScreenSettingsToast(false, openedDirectly);
        }
        return openedDirectly
                ? "系统应用卡不走通知栏 · 可在「背屏卡片」排序，并在「背屏通知」取消勾选口袋车控防消息横幅"
                : "请在系统「设置 → 妙享背屏（或百变背屏）」管理「我的应用」卡片顺序，并在「背屏通知」取消勾选口袋车控";
    }

    static String buildStep2SubScreenNotificationGuideBody(boolean directOverlayActive) {
        if (directOverlayActive) {
            return "当前为「无通知直显」模式：副屏直显宿主不走系统通知通道，建议进入系统「设置 → 妙享背屏（17 Pro）或 百变背屏（18 Pro）→ 背屏通知」将「口袋车控」取消勾选，避免其他后台状态或系统锁屏隐藏内容在背屏弹出「你有一条新消息」。若后续切回「原生卡片」模式，再开启「背屏常亮显示」与「背屏通知」并勾选口袋车控。";
        }
        return "App 自检里的「主屏焦点 ✓」只能检测正面屏幕权限，无法代替系统背屏独立开关。使用「原生卡片」模式时，请进入系统「设置 → 妙享背屏（17 Pro）或 百变背屏（18 Pro）」，确认已开启「背屏常亮显示（息屏显示）」与「背屏通知 / 动态通知」总开关并勾选「口袋车控」（系统锁屏通知格式请设为显示通知内容；若改用「系统应用卡」或「无通知直显」模式则建议在背屏通知中取消勾选口袋车控防消息横幅）。";
    }

    static String buildStep2SubScreenNotificationGuideBody(XiaomiRearEnhancementPolicy.CarrierMode mode) {
        XiaomiRearEnhancementPolicy.CarrierMode safe = mode == null
                ? XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD : mode;
        if (safe.usesDirectRearOverlay()) {
            return "当前为「无通知直显」模式：副屏直显宿主不走系统通知通道，建议进入系统「设置 → 妙享背屏（17 Pro）或 百变背屏（18 Pro）→ 背屏通知」将「口袋车控」取消勾选，避免其他后台状态或系统锁屏隐藏内容在背屏弹出「你有一条新消息」；点亮直显状态下点击右上角「收起」或下滑即可退回系统原生背屏应用卡。";
        }
        return "当前为「系统应用卡」模式：卡片直接驻留系统背屏「我的应用」列表，主屏零常驻通知。进入系统「设置 → 妙享背屏（17 Pro）或 百变背屏（18 Pro）」可调整「我的应用」卡片顺序并开启「背屏常亮显示（息屏显示）」；同时建议在「背屏通知」中将「口袋车控」取消勾选，避免弹出「你有一条新消息」横幅。";
    }

    static String buildStep4VersionGuideBody() {
        return "小米 18 Pro 系列出厂澎湃 OS 4 原生支持背屏应用卡与后摄刷脸；小米 17 Pro 建议前往「设置 → 我的设备 → 澎湃 OS」及「应用商店 → 系统应用更新」将系统、智能助理与背屏组件升至最新版（建议 1.0.261210 及以上，或澎湃新分支 4.0.x 及以上；已预装 4.0.x 无需降级回 1.0.x；若使用「无通知直显」模式需启动 Shizuku 并授权，未启动时自动回退系统应用卡通道）。"
                + "背屏软件不是最新版的，可去夸克网盘主分享『" + QUARK_REAR_UPDATE_FOLDER
                + "』目录下载官方更新包（" + BrandCatalog.QUARK_SHARE_URL + "）。";
    }
    static final long DOUBLE_TAP_WINDOW_MS = 3_500L;
    static final int MAX_SINGLE_RV_BITMAP_BYTES = 500 * 1024;

    /**
     * Enlarged native CarImage tier ceiling (320x148) feeding the 162x82dp rear-screen vehicle
     * showcase without lossy downscaling while keeping total RemoteViews bitmaps (including the
     * 136x252 left dual-camera ring strip) well below 500 KB (432,000 B < 512,000 B).
     */
    static final int CAR_THUMB_MAX_W_PX = 320;
    static final int CAR_THUMB_MAX_H_PX = 148;
    static final int SLOT_ICON_SIDE_PX = 64;
    static final int BG_FRAME_W_PX = 128;
    static final int BG_FRAME_H_PX = 78;

    /** DPI-invariant 33.0% left camera strip (weight 330 / 1000) for dual-lens EV/Fuel neon rings. */
    static final float LENS_RING_STRIP_WIDTH_RATIO = 0.330f;
    static final int LENS_RING_BMP_W_PX = 136;
    static final int LENS_RING_BMP_H_PX = 252;

    /** Hardware-verified dual-camera cutout centers & ring radius calibrated on real Xiaomi 17 Pro (904x572) & 17 Pro Max / 18 Pro (976x596). */
    static final float DEFAULT_LENS_CX_HEIGHT_RATIO = 0.2636f;
    static final float WIDE_REAR_LENS_CX_HEIGHT_RATIO = 0.2548f;
    static final float DEFAULT_LENS_CX_RATIO = 0.1668f;
    static final float DEFAULT_TOP_LENS_CY_RATIO = 0.2576f;
    static final float DEFAULT_BOT_LENS_CY_RATIO = 0.7466f;
    static final float DEFAULT_LENS_RING_RADIUS_H_RATIO = 0.2275f;
    static final float DEFAULT_REAR_DISPLAY_ASPECT = 904f / 572f;
    static final float MERGED_LEFT_CUTOUT_CX_RATIO = 0.514f;

    /** Calibrated Xiaomi 18 Pro (912x596) & 18 Pro Max (976x596) flush under-glass dual-camera geometry. */
    static final float XIAOMI_18_PRO_LENS_CX_HEIGHT_RATIO = 0.2726f;
    static final float XIAOMI_18_PRO_MAX_LENS_CX_HEIGHT_RATIO = 0.2680f;
    static final float XIAOMI_18_SERIES_TOP_LENS_CY_RATIO = 0.2601f;
    static final float XIAOMI_18_SERIES_BOT_LENS_CY_RATIO = 0.7538f;
    static final float XIAOMI_18_SERIES_LENS_RING_RADIUS_H_RATIO = 0.1960f;

    static final String KEY_LENS_PROFILE_OVERRIDE = "rear.card.lensProfileOverride";
    static final String KEY_LENS_FINE_DX_STEPS = "rear.card.lensFineDxSteps";
    static final String KEY_LENS_FINE_DY_STEPS = "rear.card.lensFineDySteps";
    static final String KEY_LENS_FINE_DR_STEPS = "rear.card.lensFineDrSteps";
    static final String KEY_LENS_FINE_SPAN_STEPS = "rear.card.lensFineSpanSteps";

    /** Logical rear display proportions on Xiaomi 17/18 Pro Max (976x596 @ 450dpi = 347x212dp, left 105dp cutout). */
    static final float REAR_TOTAL_WIDTH_DP = 347f;
    static final float REAR_TOTAL_HEIGHT_DP = 212f;
    static final float REAR_CUTOUT_LEFT_DP = 105f;

    /** DPI-invariant 1000-permille content split: 30.3% left camera cutout avoidance + 69.7% right safe cockpit area. */
    static final int CONTENT_WEIGHT_SUM_PERMILLE = 1000;
    static final int CONTENT_CUTOUT_WEIGHT_PERMILLE = 303;
    static final int CONTENT_PANEL_WEIGHT_PERMILLE = 697;

    static final int DEFAULT_REAR_WIDTH_PX = 904;
    static final int DEFAULT_REAR_HEIGHT_PX = 572;
    static final int XIAOMI_18_PRO_WIDTH_PX = 912;
    static final int XIAOMI_18_PRO_HEIGHT_PX = 596;
    static final int WIDE_REAR_WIDTH_PX = 976;
    static final int WIDE_REAR_HEIGHT_PX = 596;
    static final int STOCK_REAR_DENSITY_DPI = 450;
    static final int DISPLAY_FLAG_OWN_CONTENT_ONLY =
            resolveHiddenDisplayFlag("FLAG_OWN_CONTENT_ONLY", 1 << 7);
    static final int DISPLAY_FLAG_REAR =
            resolveHiddenDisplayFlag("FLAG_REAR", 1 << 13);

    private static int resolveHiddenDisplayFlag(String fieldName, int fallbackBit) {
        try {
            return Display.class.getField(fieldName).getInt(null);
        } catch (Throwable ignored) {
            return fallbackBit;
        }
    }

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
     * Dual-camera cutout energy ring display mode:
     * <ul>
     *   <li>{@link #AUTO}: PHEV/EREV lights top lens = EV% (mint neon) &amp; bottom lens = Fuel% (amber neon);
     *       pure EV lights top lens = EV% &amp; subtle dark bottom ring; pure ICE lights bottom lens = Fuel%;</li>
     *   <li>{@link #DUAL_MIRROR}: Dual-energy stays top=EV / bottom=Fuel; single-energy vehicles light both
     *       camera rings with the primary energy percentage for symmetrical visual impact;</li>
     *   <li>{@link #OFF}: Hides dual-camera energy rings completely (zero bitmap payload).</li>
     * </ul>
     */
    enum LensRingMode {
        AUTO("auto", "智能油电"),
        DUAL_MIRROR("dual_mirror", "双环同显"),
        OFF("off", "关闭");

        final String id;
        final String label;

        LensRingMode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static LensRingMode fromId(String raw) {
            if (raw != null) {
                for (LensRingMode m : values()) {
                    if (m.id.equalsIgnoreCase(raw.trim())) {
                        return m;
                    }
                }
            }
            return AUTO;
        }

        LensRingMode next() {
            LensRingMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    enum LensRingScale {
        COMPACT("compact", "紧凑", 0.97f),
        STANDARD("standard", "标准", 1.00f),
        EXPANDED("expanded", "舒展", 1.065f);

        final String id;
        final String label;
        final float multiplier;

        LensRingScale(String id, String label, float multiplier) {
            this.id = id;
            this.label = label;
            this.multiplier = multiplier;
        }

        static LensRingScale fromId(String raw) {
            if (raw != null) {
                for (LensRingScale s : values()) {
                    if (s.id.equalsIgnoreCase(raw.trim())) {
                        return s;
                    }
                }
            }
            return STANDARD;
        }
    }

    enum LensRingOffset {
        LEFT("left", "偏左", -0.0075f),
        CENTER("center", "居中", 0.0f),
        RIGHT("right", "偏右", 0.0075f);

        final String id;
        final String label;
        final float deltaXRatio;

        LensRingOffset(String id, String label, float deltaXRatio) {
            this.id = id;
            this.label = label;
            this.deltaXRatio = deltaXRatio;
        }

        static LensRingOffset fromId(String raw) {
            if (raw != null) {
                for (LensRingOffset o : values()) {
                    if (o.id.equalsIgnoreCase(raw.trim())) {
                        return o;
                    }
                }
            }
            return CENTER;
        }
    }

    /**
     * Generation- &amp; form-factor-specific physical rear-display and dual-camera optical profiles
     * across Xiaomi 17 Pro / 17 Pro Max (raised external metallic lens bezels) and Xiaomi 18 Pro /
     * 18 Pro Max (flush under-glass embedded lenses with ~14% smaller cutout diameter).
     */
    enum RearDeviceLensProfile {
        XIAOMI_17_PRO(
                "17_pro",
                "小米 17 Pro",
                DEFAULT_REAR_WIDTH_PX,
                DEFAULT_REAR_HEIGHT_PX,
                DEFAULT_LENS_CX_HEIGHT_RATIO,
                DEFAULT_TOP_LENS_CY_RATIO,
                DEFAULT_BOT_LENS_CY_RATIO,
                DEFAULT_LENS_RING_RADIUS_H_RATIO,
                false),
        XIAOMI_17_PRO_MAX(
                "17_pro_max",
                "小米 17 Pro Max",
                WIDE_REAR_WIDTH_PX,
                WIDE_REAR_HEIGHT_PX,
                WIDE_REAR_LENS_CX_HEIGHT_RATIO,
                DEFAULT_TOP_LENS_CY_RATIO,
                DEFAULT_BOT_LENS_CY_RATIO,
                DEFAULT_LENS_RING_RADIUS_H_RATIO,
                false),
        XIAOMI_18_PRO(
                "18_pro",
                "小米 18 Pro",
                XIAOMI_18_PRO_WIDTH_PX,
                XIAOMI_18_PRO_HEIGHT_PX,
                XIAOMI_18_PRO_LENS_CX_HEIGHT_RATIO,
                XIAOMI_18_SERIES_TOP_LENS_CY_RATIO,
                XIAOMI_18_SERIES_BOT_LENS_CY_RATIO,
                XIAOMI_18_SERIES_LENS_RING_RADIUS_H_RATIO,
                true),
        XIAOMI_18_PRO_MAX(
                "18_pro_max",
                "小米 18 Pro Max",
                WIDE_REAR_WIDTH_PX,
                WIDE_REAR_HEIGHT_PX,
                XIAOMI_18_PRO_MAX_LENS_CX_HEIGHT_RATIO,
                XIAOMI_18_SERIES_TOP_LENS_CY_RATIO,
                XIAOMI_18_SERIES_BOT_LENS_CY_RATIO,
                XIAOMI_18_SERIES_LENS_RING_RADIUS_H_RATIO,
                true);

        final String id;
        final String displayName;
        final int nativeWidthPx;
        final int nativeHeightPx;
        final float defaultCxHeightRatio;
        final float defaultTopCyRatio;
        final float defaultBotCyRatio;
        final float defaultRingRadiusHRatio;
        final boolean flushUnderGlassLens;

        RearDeviceLensProfile(
                String id,
                String displayName,
                int nativeWidthPx,
                int nativeHeightPx,
                float defaultCxHeightRatio,
                float defaultTopCyRatio,
                float defaultBotCyRatio,
                float defaultRingRadiusHRatio,
                boolean flushUnderGlassLens) {
            this.id = id;
            this.displayName = displayName;
            this.nativeWidthPx = nativeWidthPx;
            this.nativeHeightPx = nativeHeightPx;
            this.defaultCxHeightRatio = defaultCxHeightRatio;
            this.defaultTopCyRatio = defaultTopCyRatio;
            this.defaultBotCyRatio = defaultBotCyRatio;
            this.defaultRingRadiusHRatio = defaultRingRadiusHRatio;
            this.flushUnderGlassLens = flushUnderGlassLens;
        }
    }

    enum LensProfileOverride {
        AUTO("auto", "自动识别", null),
        XIAOMI_17_PRO("17_pro", "17 Pro", RearDeviceLensProfile.XIAOMI_17_PRO),
        XIAOMI_17_PRO_MAX("17_pro_max", "17 Pro Max", RearDeviceLensProfile.XIAOMI_17_PRO_MAX),
        XIAOMI_18_PRO("18_pro", "18 Pro", RearDeviceLensProfile.XIAOMI_18_PRO),
        XIAOMI_18_PRO_MAX("18_pro_max", "18 Pro Max", RearDeviceLensProfile.XIAOMI_18_PRO_MAX);

        final String id;
        final String label;
        final RearDeviceLensProfile forcedProfile;

        LensProfileOverride(String id, String label, RearDeviceLensProfile forcedProfile) {
            this.id = id;
            this.label = label;
            this.forcedProfile = forcedProfile;
        }

        static LensProfileOverride fromId(String raw) {
            if (raw != null) {
                for (LensProfileOverride o : values()) {
                    if (o.id.equalsIgnoreCase(raw.trim())) {
                        return o;
                    }
                }
            }
            return AUTO;
        }

        RearDeviceLensProfile resolveEffective(RearDeviceLensProfile detected) {
            if (forcedProfile != null) {
                return forcedProfile;
            }
            return detected != null ? detected : RearDeviceLensProfile.XIAOMI_17_PRO;
        }
    }

    /**
     * User micro-calibration steps (~1.5-2.0 native px per step) layered cleanly atop the
     * detected {@link RearDeviceLensProfile} to accommodate unit tolerances or stick-on lens films.
     */
    record LensFineTune(int dxSteps, int dySteps, int drSteps, int spanSteps) {
        static final int MIN_STEPS = -15;
        static final int MAX_STEPS = 15;
        static final float STEP_DX_W_RATIO = 0.0020f;
        static final float STEP_DY_H_RATIO = 0.0025f;
        static final float STEP_DR_H_RATIO = 0.0025f;
        static final float STEP_SPAN_H_RATIO = 0.0025f;
        static final LensFineTune ZERO = new LensFineTune(0, 0, 0, 0);

        LensFineTune {
            dxSteps = Math.max(MIN_STEPS, Math.min(MAX_STEPS, dxSteps));
            dySteps = Math.max(MIN_STEPS, Math.min(MAX_STEPS, dySteps));
            drSteps = Math.max(MIN_STEPS, Math.min(MAX_STEPS, drSteps));
            spanSteps = Math.max(MIN_STEPS, Math.min(MAX_STEPS, spanSteps));
        }

        boolean isZero() {
            return dxSteps == 0 && dySteps == 0 && drSteps == 0 && spanSteps == 0;
        }

        float dxDeltaRatio() {
            return dxSteps * STEP_DX_W_RATIO;
        }

        float dyDeltaRatio() {
            return dySteps * STEP_DY_H_RATIO;
        }

        float drDeltaRatio() {
            return drSteps * STEP_DR_H_RATIO;
        }

        float spanHalfDeltaRatio() {
            return spanSteps * STEP_SPAN_H_RATIO;
        }

        LensFineTune withDxSteps(int nextDx) {
            return new LensFineTune(nextDx, dySteps, drSteps, spanSteps);
        }

        LensFineTune withDySteps(int nextDy) {
            return new LensFineTune(dxSteps, nextDy, drSteps, spanSteps);
        }

        LensFineTune withDrSteps(int nextDr) {
            return new LensFineTune(dxSteps, dySteps, nextDr, spanSteps);
        }

        LensFineTune withSpanSteps(int nextSpan) {
            return new LensFineTune(dxSteps, dySteps, drSteps, nextSpan);
        }
    }

    enum LensRingTheme {
        ELECTRIC_MINT,
        ELECTRIC_CHARGING,
        FUEL_AMBER,
        LOW_ALERT
    }

    record LensRingArc(
            boolean showTrack,
            boolean hasProgress,
            int percent,
            LensRingTheme theme) {

        static final LensRingArc HIDDEN = new LensRingArc(false, false, 0, LensRingTheme.ELECTRIC_MINT);
        static final LensRingArc SUBTLE_TRACK_ONLY = new LensRingArc(true, false, 0, LensRingTheme.ELECTRIC_MINT);
    }

    record LensRingsSpec(
            LensRingArc topRing,
            LensRingArc bottomRing) {

        static final LensRingsSpec OFF = new LensRingsSpec(LensRingArc.HIDDEN, LensRingArc.HIDDEN);

        boolean isVisible() {
            return (topRing != null && (topRing.showTrack() || topRing.hasProgress()))
                    || (bottomRing != null && (bottomRing.showTrack() || bottomRing.hasProgress()));
        }

        boolean hasAnyProgress() {
            return (topRing != null && topRing.hasProgress())
                    || (bottomRing != null && bottomRing.hasProgress());
        }

        String signature() {
            return arcSig(topRing) + "+" + arcSig(bottomRing);
        }

        private static String arcSig(LensRingArc a) {
            if (a == null || (!a.showTrack() && !a.hasProgress())) return "off";
            if (!a.hasProgress()) return "track";
            return a.theme().name() + ":" + a.percent();
        }
    }

    /**
     * Normalized physical rear-screen coordinates ({@code [0..1]} of total display width/height)
     * for the top and bottom camera ring centers and ring radius (normalized to display height).
     */
    record LensGeometry(
            float topCxRatio,
            float topCyRatio,
            float botCxRatio,
            float botCyRatio,
            float ringRadiusHeightRatio,
            float displayAspect) {

        LensGeometry(
                float topCxRatio,
                float topCyRatio,
                float botCxRatio,
                float botCyRatio,
                float ringRadiusHeightRatio) {
            this(topCxRatio, topCyRatio, botCxRatio, botCyRatio, ringRadiusHeightRatio, DEFAULT_REAR_DISPLAY_ASPECT);
        }

        static LensGeometry baseline(LensRingScale scale, LensRingOffset offset) {
            return resolveLensGeometryFromCutoutRects(904, 572, Collections.emptyList(), scale, offset);
        }

        String signature() {
            return Math.round(topCxRatio * 10000)
                    + ":" + Math.round(topCyRatio * 10000)
                    + ":" + Math.round(botCxRatio * 10000)
                    + ":" + Math.round(botCyRatio * 10000)
                    + ":" + Math.round(ringRadiusHeightRatio * 10000)
                    + ":" + Math.round(displayAspect * 1000);
        }
    }

    enum SubScreenCenterStatus {
        NOT_INSTALLED,
        LEGACY_BLOCKED,
        TRANSITIONAL,
        READY
    }

    enum SlotVisualState {
        CONFIRM_WAIT,
        ACTIVE,
        READY_IDLE,
        DISABLED
    }

    static final String SLOT_ID_SWITCH_VEHICLE = "switch_vehicle";
    static final String SWITCH_VEHICLE_ACTION_LABEL = "切换车辆";
    static final String SWITCH_VEHICLE_SHORT_LABEL = "切车";
    static final String NATIVE_PICKER_TITLE = "选择座驾 ✕";
    static final String NATIVE_PICKER_CANCEL_LABEL = "取消";
    static final long INLINE_PICKER_WINDOW_MS = 4_500L;
    static final long POST_SWITCH_CONTROL_GUARD_MS = 600L;
    static final int MAX_SWITCHABLE_VEHICLES = 6;
    static final int MAX_NATIVE_PICKER_SLOTS = 4;

    /**
     * Represents a selectable rear-screen dock slot option—a vehicle {@link CarAction}, the
     * read-only {@link #REFRESH} telemetry trigger, or the multi-vehicle {@link #SWITCH_VEHICLE}
     * switcher—without mutating the 26-action cross-device {@link CarAction} wire contract.
     */
    record RearSlotOption(String id, CarAction carAction, boolean refresh, boolean switchVehicle) {
        static final RearSlotOption REFRESH = new RearSlotOption(SLOT_ID_REFRESH, null, true, false);
        static final RearSlotOption SWITCH_VEHICLE =
                new RearSlotOption(SLOT_ID_SWITCH_VEHICLE, null, false, true);

        RearSlotOption(String id, CarAction carAction, boolean refresh) {
            this(id, carAction, refresh, false);
        }

        static RearSlotOption ofAction(CarAction action) {
            if (action == null) return null;
            return new RearSlotOption(action.id, action, false, false);
        }

        static RearSlotOption fromId(String rawId) {
            if (rawId == null) return null;
            String trimmed = rawId.trim();
            if (trimmed.isEmpty()) return null;
            if (SLOT_ID_REFRESH.equalsIgnoreCase(trimmed)) {
                return REFRESH;
            }
            if (SLOT_ID_SWITCH_VEHICLE.equalsIgnoreCase(trimmed)) {
                return SWITCH_VEHICLE;
            }
            CarAction action = CarAction.fromId(trimmed);
            return action == null ? null : ofAction(action);
        }

        static List<RearSlotOption> fromActions(List<CarAction> actions) {
            if (actions == null || actions.isEmpty()) return Collections.emptyList();
            List<RearSlotOption> out = new ArrayList<>();
            for (CarAction a : actions) {
                if (a == null) continue;
                RearSlotOption opt = ofAction(a);
                if (opt != null && !out.contains(opt)) {
                    out.add(opt);
                    if (out.size() >= MAX_QUICK_SLOTS) break;
                }
            }
            return Collections.unmodifiableList(out);
        }

        static List<CarAction> extractActions(List<RearSlotOption> options) {
            if (options == null || options.isEmpty()) return Collections.emptyList();
            List<CarAction> out = new ArrayList<>();
            for (RearSlotOption opt : options) {
                if (opt != null
                        && !opt.refresh()
                        && !opt.switchVehicle()
                        && opt.carAction() != null
                        && !out.contains(opt.carAction())) {
                    out.add(opt.carAction());
                    if (out.size() >= MAX_QUICK_SLOTS) break;
                }
            }
            return Collections.unmodifiableList(out);
        }
    }

    /**
     * Compact, DPI-invariant summary of a garage vehicle eligible for rear-screen switching.
     */
    record RearSwitchableVehicle(
            String vehicleId,
            String displayName,
            String compactSlotName,
            String brandId,
            VehicleType vehicleType,
            String compactMetric,
            boolean active,
            String guardToken) {

        boolean isTwoWheel() {
            return vehicleType != null && vehicleType.isTwoWheel();
        }
    }

    /**
     * Represents one of the 4 bottom capsule targets temporarily displayed on {@code miui.rear.rv}
     * while 3+ car inline vehicle picking is active in {@code SYSTEM_APP_CARD} mode.
     */
    record NativePickerSlot(
            RearSwitchableVehicle vehicle,
            String label,
            boolean cancelSlot) {

        static final NativePickerSlot CANCEL = new NativePickerSlot(null, NATIVE_PICKER_CANCEL_LABEL, true);

        static NativePickerSlot forVehicle(RearSwitchableVehicle v) {
            String lbl = (v == null || v.compactSlotName() == null || v.compactSlotName().isEmpty())
                    ? "座驾"
                    : v.compactSlotName();
            return new NativePickerSlot(v, lbl, false);
        }

        SlotVisualState visualState() {
            if (cancelSlot || vehicle == null) {
                return SlotVisualState.READY_IDLE;
            }
            return vehicle.active() ? SlotVisualState.ACTIVE : SlotVisualState.READY_IDLE;
        }

        String signature() {
            if (cancelSlot || vehicle == null) return "cancel";
            return vehicle.vehicleId() + ":" + label + ":" + vehicle.active() + ":" + vehicle.isTwoWheel();
        }
    }

    /**
     * Bounded 4.5-second state machine temporarily repurposing the 4 existing {@code RemoteViews}
     * quick-action slots as 1-tap vehicle targets for 3+ car garages in {@code SYSTEM_APP_CARD} mode
     * (zero extra XML views, zero extra notification IDs, zero extra bitmap budget).
     */
    static final class InlineVehiclePickerGate {
        private List<NativePickerSlot> activeSlots = Collections.emptyList();
        private String openedForScope = "";
        private long expiresAtElapsedMs;

        synchronized void open(String vehicleScope, List<NativePickerSlot> slots, long nowElapsedMs) {
            if (slots == null || slots.isEmpty()) {
                clear();
                return;
            }
            List<NativePickerSlot> copy = new ArrayList<>(Math.min(MAX_NATIVE_PICKER_SLOTS, slots.size()));
            for (int i = 0; i < slots.size() && copy.size() < MAX_NATIVE_PICKER_SLOTS; i++) {
                NativePickerSlot item = slots.get(i);
                if (item != null) {
                    copy.add(item);
                }
            }
            if (copy.isEmpty()) {
                clear();
                return;
            }
            this.activeSlots = Collections.unmodifiableList(copy);
            this.openedForScope = vehicleScope == null ? "" : vehicleScope;
            this.expiresAtElapsedMs = nowElapsedMs + INLINE_PICKER_WINDOW_MS;
        }

        synchronized List<NativePickerSlot> activeSlots(String currentScope, long nowElapsedMs) {
            String safeScope = currentScope == null ? "" : currentScope;
            if (activeSlots.isEmpty()
                    || nowElapsedMs >= expiresAtElapsedMs
                    || !safeScope.equals(openedForScope)) {
                if (nowElapsedMs >= expiresAtElapsedMs || !safeScope.equals(openedForScope)) {
                    clear();
                }
                return null;
            }
            return activeSlots;
        }

        synchronized boolean isActive(String currentScope, long nowElapsedMs) {
            return activeSlots(currentScope, nowElapsedMs) != null;
        }

        synchronized String signature(String currentScope, long nowElapsedMs) {
            List<NativePickerSlot> live = activeSlots(currentScope, nowElapsedMs);
            if (live == null) return "off";
            StringBuilder sb = new StringBuilder("on:");
            for (NativePickerSlot s : live) {
                sb.append(s.signature()).append(';');
            }
            return sb.toString();
        }

        synchronized void clear() {
            activeSlots = Collections.emptyList();
            openedForScope = "";
            expiresAtElapsedMs = 0L;
        }
    }

    /**
     * 3.5-second two-tap rear-screen confirmation gate for Tier-3 same-brand twin vehicles
     * ({@link VehicleIdentityAnchor.VerdictKind#REQUIRE_SWITCH_CONFIRMATION}) so face-down rear
     * users can confirm they already switched the official car App without flipping the phone,
     * while Tier-2 {@link VehicleIdentityAnchor.VerdictKind#FREEZE_MISMATCHED_VEHICLE} remains
     * strictly circuit-broken.
     */
    static final class TwinSwitchConfirmGate {
        private String pendingVehicleScope = "";
        private long expiresAtElapsedMs;

        synchronized TapOutcome onConfirmTapped(String vehicleScope, long nowElapsedMs) {
            String safeScope = vehicleScope == null ? "" : vehicleScope;
            if (safeScope.isEmpty()) {
                clear();
                return TapOutcome.ARMED_WAIT_SECOND_TAP;
            }
            if (safeScope.equals(pendingVehicleScope) && nowElapsedMs < expiresAtElapsedMs) {
                clear();
                return TapOutcome.EXECUTE_NOW;
            }
            pendingVehicleScope = safeScope;
            expiresAtElapsedMs = nowElapsedMs + DOUBLE_TAP_WINDOW_MS;
            return TapOutcome.ARMED_WAIT_SECOND_TAP;
        }

        synchronized boolean isPending(String vehicleScope, long nowElapsedMs) {
            String safeScope = vehicleScope == null ? "" : vehicleScope;
            if (pendingVehicleScope.isEmpty() || nowElapsedMs >= expiresAtElapsedMs) {
                if (nowElapsedMs >= expiresAtElapsedMs) {
                    clear();
                }
                return false;
            }
            return safeScope.equals(pendingVehicleScope);
        }

        synchronized void clear() {
            pendingVehicleScope = "";
            expiresAtElapsedMs = 0L;
        }
    }

    record Config(
            boolean enabled,
            boolean previewPageEnabled,
            boolean doubleTapConfirm,
            boolean allowWhileLocked,
            BackgroundStyle backgroundStyle,
            List<CarAction> preferredSlots,
            LensRingMode lensRingMode,
            LensRingScale lensRingScale,
            LensRingOffset lensRingOffset,
            boolean showButtonBackground,
            List<RearSlotOption> preferredSlotOptions) {

        Config(
                boolean enabled,
                boolean previewPageEnabled,
                boolean doubleTapConfirm,
                boolean allowWhileLocked,
                BackgroundStyle backgroundStyle,
                List<CarAction> preferredSlots,
                LensRingMode lensRingMode,
                LensRingScale lensRingScale,
                LensRingOffset lensRingOffset,
                boolean showButtonBackground) {
            this(
                    enabled,
                    previewPageEnabled,
                    doubleTapConfirm,
                    allowWhileLocked,
                    backgroundStyle,
                    preferredSlots,
                    lensRingMode,
                    lensRingScale,
                    lensRingOffset,
                    showButtonBackground,
                    RearSlotOption.fromActions(preferredSlots));
        }

        Config(
                boolean enabled,
                boolean previewPageEnabled,
                boolean doubleTapConfirm,
                boolean allowWhileLocked,
                BackgroundStyle backgroundStyle,
                List<CarAction> preferredSlots,
                LensRingMode lensRingMode,
                LensRingScale lensRingScale,
                LensRingOffset lensRingOffset) {
            this(
                    enabled,
                    previewPageEnabled,
                    doubleTapConfirm,
                    allowWhileLocked,
                    backgroundStyle,
                    preferredSlots,
                    lensRingMode,
                    lensRingScale,
                    lensRingOffset,
                    true);
        }

        Config(
                boolean enabled,
                boolean previewPageEnabled,
                boolean doubleTapConfirm,
                boolean allowWhileLocked,
                BackgroundStyle backgroundStyle,
                List<CarAction> preferredSlots) {
            this(
                    enabled,
                    previewPageEnabled,
                    doubleTapConfirm,
                    allowWhileLocked,
                    backgroundStyle,
                    preferredSlots,
                    LensRingMode.AUTO,
                    LensRingScale.STANDARD,
                    LensRingOffset.CENTER,
                    true);
        }

        static final Config DEFAULT = new Config(
                false,
                false,
                true,
                false,
                BackgroundStyle.HYPER_GLOW,
                List.of(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.TRUNK),
                LensRingMode.AUTO,
                LensRingScale.STANDARD,
                LensRingOffset.CENTER,
                true);
    }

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
                    Config.DEFAULT.preferredSlots(),
                    Config.DEFAULT.lensRingMode(),
                    Config.DEFAULT.lensRingScale(),
                    Config.DEFAULT.lensRingOffset(),
                    Config.DEFAULT.showButtonBackground(),
                    Config.DEFAULT.preferredSlotOptions());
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
        LensRingMode ringMode = LensRingMode.fromId(prefs.getString(KEY_LENS_RING_MODE, LensRingMode.AUTO.id));
        LensRingScale ringScale = LensRingScale.fromId(prefs.getString(KEY_LENS_RING_SCALE, LensRingScale.STANDARD.id));
        LensRingOffset ringOffset = LensRingOffset.fromId(prefs.getString(KEY_LENS_RING_OFFSET, LensRingOffset.CENTER.id));
        boolean showButtonBg = prefs.getBoolean(KEY_SHOW_BUTTON_BG, true);
        String rawSlots = prefs.getString(KEY_SLOTS_PREFIX + sanitizeScope(vehicleScopeKey), "");
        List<RearSlotOption> parsedOptions = parseSlotOptionsCsv(rawSlots);
        List<CarAction> parsedActions = RearSlotOption.extractActions(parsedOptions);
        return new Config(
                enabled, preview, doubleTap, allowLocked, style, parsedActions,
                ringMode, ringScale, ringOffset, showButtonBg, parsedOptions);
    }

    static void saveEnabled(SharedPreferences prefs, boolean enabled) {
        if (prefs != null) {
            SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_ENABLED, enabled);
            if (enabled) {
                editor.putBoolean(KEY_DISCOVERY_BANNER_DISMISSED, true);
            }
            editor.apply();
        }
    }

    static boolean isRearDiscoveryBannerDismissed(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_DISCOVERY_BANNER_DISMISSED, false);
    }

    static void dismissRearDiscoveryBanner(SharedPreferences prefs) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_DISCOVERY_BANNER_DISMISSED, true).apply();
        }
    }

    static boolean shouldShowRearDiscoveryBanner(
            boolean isSupportedRearScreenDevice,
            boolean rearCardEnabled,
            boolean bannerDismissed,
            boolean currentlyViewingRearStagePage) {
        if (!isSupportedRearScreenDevice) {
            return false;
        }
        return !rearCardEnabled && !bannerDismissed && !currentlyViewingRearStagePage;
    }

    static String formatRearDiscoveryBannerSummary(boolean canSwipeToStageThirdPage) {
        return canSwipeToStageThirdPage
                ? "检测到妙享/百变背屏 · 左滑卡片或点此一键开启"
                : "检测到妙享/百变背屏 · 点此定制背屏车控";
    }

    static String formatRearDiscoveryBannerAction(boolean canSwipeToStageThirdPage) {
        return canSwipeToStageThirdPage ? "去开启 ›" : "去设置 ›";
    }

    static String formatSettingsRearScreenSubtitle(
            boolean enabled,
            XiaomiRearEnhancementPolicy.CarrierMode carrierMode,
            boolean systemCardRegistered) {
        if (!enabled) {
            return "未开启 · 支持系统应用卡、双摄能量环与后摄刷脸";
        }
        XiaomiRearEnhancementPolicy.CarrierMode safeMode = carrierMode == null
                ? XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD
                : carrierMode;
        if (safeMode.usesDirectRearOverlay()) {
            return "已开启 · 无通知直显模式";
        }
        if (safeMode.requiresOngoingNotification()) {
            return "已开启 · 原生常驻通知卡模式";
        }
        return systemCardRegistered
                ? "已开启 · 系统应用卡（已注册✓）"
                : "已开启 · 系统应用卡（待添加至背屏）";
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

    static void saveShowButtonBackground(SharedPreferences prefs, boolean showButtonBackground) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_SHOW_BUTTON_BG, showButtonBackground).apply();
        }
    }

    static void saveLensRingMode(SharedPreferences prefs, LensRingMode mode) {
        if (prefs != null && mode != null) {
            prefs.edit().putString(KEY_LENS_RING_MODE, mode.id).apply();
        }
    }

    static void saveLensRingScale(SharedPreferences prefs, LensRingScale scale) {
        if (prefs != null && scale != null) {
            prefs.edit().putString(KEY_LENS_RING_SCALE, scale.id).apply();
        }
    }

    static void saveLensRingOffset(SharedPreferences prefs, LensRingOffset offset) {
        if (prefs != null && offset != null) {
            prefs.edit().putString(KEY_LENS_RING_OFFSET, offset.id).apply();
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
        savePreferredSlotOptions(prefs, vehicleScopeKey, RearSlotOption.fromActions(slots));
    }

    static void savePreferredSlotOptions(
            SharedPreferences prefs,
            String vehicleScopeKey,
            List<RearSlotOption> slots) {
        if (prefs == null) return;
        List<String> ids = new ArrayList<>();
        if (slots != null) {
            for (RearSlotOption opt : slots) {
                if (opt != null && opt.id() != null && !opt.id().isEmpty()
                        && !ids.contains(opt.id()) && ids.size() < MAX_QUICK_SLOTS) {
                    ids.add(opt.id());
                }
            }
        }
        prefs.edit().putString(KEY_SLOTS_PREFIX + sanitizeScope(vehicleScopeKey), String.join(",", ids)).apply();
    }

    private static String sanitizeScope(String scope) {
        if (scope == null || scope.trim().isEmpty()) return "default";
        return scope.trim().replaceAll("[^A-Za-z0-9_#-]", "_");
    }

    static List<RearSlotOption> parseSlotOptionsCsv(String csv) {
        if (csv == null || csv.trim().isEmpty()) return Collections.emptyList();
        List<RearSlotOption> result = new ArrayList<>();
        for (String token : csv.split(",")) {
            RearSlotOption opt = RearSlotOption.fromId(token);
            if (opt != null && !result.contains(opt)) {
                result.add(opt);
                if (result.size() >= MAX_QUICK_SLOTS) break;
            }
        }
        return Collections.unmodifiableList(result);
    }

    static List<CarAction> parseSlotCsv(String csv) {
        return RearSlotOption.extractActions(parseSlotOptionsCsv(csv));
    }

    /**
     * Resolves normalized dual-camera ring centers and radius from Android {@code DisplayCutout}
     * bounding boxes (represented as {@code int[]{left, top, right, bottom}} in landscape display
     * pixel coordinates) with automatic fallback to calibrated Xiaomi 17/18 Pro hardware ratios.
     */
    static LensProfileOverride loadLensProfileOverride(SharedPreferences prefs) {
        if (prefs == null) return LensProfileOverride.AUTO;
        return LensProfileOverride.fromId(prefs.getString(KEY_LENS_PROFILE_OVERRIDE, LensProfileOverride.AUTO.id));
    }

    static void saveLensProfileOverride(SharedPreferences prefs, LensProfileOverride override) {
        if (prefs != null) {
            LensProfileOverride safe = override == null ? LensProfileOverride.AUTO : override;
            prefs.edit().putString(KEY_LENS_PROFILE_OVERRIDE, safe.id).apply();
        }
    }

    static LensFineTune loadLensFineTune(SharedPreferences prefs) {
        if (prefs == null) return LensFineTune.ZERO;
        return new LensFineTune(
                prefs.getInt(KEY_LENS_FINE_DX_STEPS, 0),
                prefs.getInt(KEY_LENS_FINE_DY_STEPS, 0),
                prefs.getInt(KEY_LENS_FINE_DR_STEPS, 0),
                prefs.getInt(KEY_LENS_FINE_SPAN_STEPS, 0));
    }

    static void saveLensFineTune(SharedPreferences prefs, LensFineTune fineTune) {
        if (prefs == null) return;
        LensFineTune safe = fineTune == null ? LensFineTune.ZERO : fineTune;
        prefs.edit()
                .putInt(KEY_LENS_FINE_DX_STEPS, safe.dxSteps())
                .putInt(KEY_LENS_FINE_DY_STEPS, safe.dySteps())
                .putInt(KEY_LENS_FINE_DR_STEPS, safe.drSteps())
                .putInt(KEY_LENS_FINE_SPAN_STEPS, safe.spanSteps())
                .apply();
    }

    /**
     * Identifies the exact rear-screen phone generation and size tier (Xiaomi 17 Pro, 17 Pro Max,
     * 18 Pro, or 18 Pro Max) from hardware codename, {@code Build.MODEL}, marketing name, and/or
     * physical secondary display pixel dimensions.
     */
    static RearDeviceLensProfile detectRearDeviceLensProfile(
            String model,
            String marketName,
            String deviceCodename,
            int rawDisplayW,
            int rawDisplayH) {
        int dispMax = Math.max(rawDisplayW, rawDisplayH);
        int dispMin = Math.min(rawDisplayW, rawDisplayH);
        boolean validDims = rawDisplayW > 0 && rawDisplayH > 0 && dispMax <= 1440 && dispMin <= 900;

        String normDevice = deviceCodename == null ? "" : deviceCodename.trim().toLowerCase(Locale.ROOT);
        switch (normDevice) {
            case "pandora":
                return RearDeviceLensProfile.XIAOMI_17_PRO;
            case "popsicle":
                return RearDeviceLensProfile.XIAOMI_17_PRO_MAX;
            case "madrid":
                return RearDeviceLensProfile.XIAOMI_18_PRO;
            case "hongkong":
                return RearDeviceLensProfile.XIAOMI_18_PRO_MAX;
            default:
                break;
        }

        String normModel = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        switch (normModel) {
            case "25098pn5ac":
            case "25098pn5ag":
                return RearDeviceLensProfile.XIAOMI_17_PRO;
            case "2509fpn0bc":
            case "2509fpn0bg":
                return RearDeviceLensProfile.XIAOMI_17_PRO_MAX;
            case "2609bpn61c":
            case "2609bpn61g":
            case "2609bpn61i":
            case "m154ff":
            case "m1544f":
                return RearDeviceLensProfile.XIAOMI_18_PRO;
            case "2611fpnfac":
            case "2611fpnfag":
            case "2611fpnfar":
            case "m610bb":
                return RearDeviceLensProfile.XIAOMI_18_PRO_MAX;
            default:
                break;
        }

        if (!isFoldOrFlipFormFactor(model, marketName)) {
            String combined = ((marketName == null ? "" : marketName) + " " + normModel)
                    .toLowerCase(Locale.ROOT);
            if (combined.contains("18 pro max") || combined.contains("18promax")) {
                return RearDeviceLensProfile.XIAOMI_18_PRO_MAX;
            }
            if (combined.contains("18 pro") || combined.contains("18pro")) {
                return (validDims && dispMax >= 960)
                        ? RearDeviceLensProfile.XIAOMI_18_PRO_MAX
                        : RearDeviceLensProfile.XIAOMI_18_PRO;
            }
            if (combined.contains("17 pro max") || combined.contains("17promax")) {
                return RearDeviceLensProfile.XIAOMI_17_PRO_MAX;
            }
            if (combined.contains("17 pro") || combined.contains("17pro")) {
                return (validDims && dispMax >= 960)
                        ? RearDeviceLensProfile.XIAOMI_17_PRO_MAX
                        : RearDeviceLensProfile.XIAOMI_17_PRO;
            }
        }

        if (validDims) {
            float aspect = dispMax / (float) dispMin;
            if ((dispMax == XIAOMI_18_PRO_WIDTH_PX && dispMin == XIAOMI_18_PRO_HEIGHT_PX)
                    || aspect < 1.555f) {
                return RearDeviceLensProfile.XIAOMI_18_PRO;
            }
            if (aspect >= 1.61f) {
                return RearDeviceLensProfile.XIAOMI_17_PRO_MAX;
            }
        }
        return RearDeviceLensProfile.XIAOMI_17_PRO;
    }

    static LensGeometry resolveLensGeometryFromCutoutRects(
            int rawDisplayW,
            int rawDisplayH,
            List<int[]> cutoutRects,
            LensRingScale scale,
            LensRingOffset offset) {
        RearDeviceLensProfile inferredProfile =
                detectRearDeviceLensProfile("", "", "", rawDisplayW, rawDisplayH);
        return resolveLensGeometryFromCutoutRects(
                rawDisplayW,
                rawDisplayH,
                cutoutRects,
                scale,
                offset,
                inferredProfile,
                LensFineTune.ZERO);
    }

    static LensGeometry resolveLensGeometryFromCutoutRects(
            int rawDisplayW,
            int rawDisplayH,
            List<int[]> cutoutRects,
            LensRingScale scale,
            LensRingOffset offset,
            RearDeviceLensProfile deviceProfile,
            LensFineTune fineTune) {
        RearDeviceLensProfile safeProfile = deviceProfile == null
                ? detectRearDeviceLensProfile("", "", "", rawDisplayW, rawDisplayH)
                : deviceProfile;
        LensFineTune safeFine = fineTune == null ? LensFineTune.ZERO : fineTune;
        boolean validRaw = rawDisplayW > 0
                && rawDisplayH > 0
                && Math.max(rawDisplayW, rawDisplayH) <= 1440
                && Math.min(rawDisplayW, rawDisplayH) <= 900;
        int w = validRaw ? Math.max(rawDisplayW, rawDisplayH) : safeProfile.nativeWidthPx;
        int h = validRaw ? Math.min(rawDisplayW, rawDisplayH) : safeProfile.nativeHeightPx;
        float aspect = w / (float) h;
        LensRingScale safeScale = scale == null ? LensRingScale.STANDARD : scale;
        LensRingOffset safeOffset = offset == null ? LensRingOffset.CENTER : offset;

        float topCx = (safeProfile.defaultCxHeightRatio * h) / w;
        float topCy = safeProfile.defaultTopCyRatio;
        float botCx = topCx;
        float botCy = safeProfile.defaultBotCyRatio;
        float radiusH = safeProfile.defaultRingRadiusHRatio;
        float haloPad = safeProfile.flushUnderGlassLens ? 0.0098f : 0.013f;

        if (cutoutRects != null && !cutoutRects.isEmpty()) {
            List<int[]> leftCutouts = new ArrayList<>();
            for (int[] r : cutoutRects) {
                if (r == null || r.length < 4) continue;
                int rw = r[2] - r[0];
                int rh = r[3] - r[1];
                float rcx = (r[0] + r[2]) * 0.5f;
                if (rw > 20 && rh > 20 && rcx < w * 0.45f) {
                    leftCutouts.add(r);
                }
            }
            if (leftCutouts.size() >= 2) {
                leftCutouts.sort(Comparator.comparingInt(a -> (a[1] + a[3])));
                int[] rTop = leftCutouts.get(0);
                int[] rBot = leftCutouts.get(leftCutouts.size() - 1);
                int topW = rTop[2] - rTop[0];
                int topH = rTop[3] - rTop[1];
                int botW = rBot[2] - rBot[0];
                int botH = rBot[3] - rBot[1];
                if (topH < h * 0.55f && botH < h * 0.55f) {
                    if (rTop[0] > 6 && rBot[0] > 6) {
                        topCx = ((rTop[0] + rTop[2]) * 0.5f) / w;
                        topCy = ((rTop[1] + rTop[3]) * 0.5f) / h;
                        botCx = ((rBot[0] + rBot[2]) * 0.5f) / w;
                        botCy = ((rBot[1] + rBot[3]) * 0.5f) / h;
                        float holeDiamPx = Math.max(Math.max(topW, topH), Math.max(botW, botH));
                        if (!safeProfile.flushUnderGlassLens || holeDiamPx <= h * 0.415f) {
                            radiusH = (holeDiamPx * 0.5f) / h + haloPad;
                        }
                    } else if (rTop[1] > 6 && rBot[3] < h - 6) {
                        float holeDiamPx = Math.max(topH, botH);
                        if (!safeProfile.flushUnderGlassLens || holeDiamPx <= h * 0.415f) {
                            topCy = ((rTop[1] + rTop[3]) * 0.5f) / h;
                            botCy = ((rBot[1] + rBot[3]) * 0.5f) / h;
                            topCx = (rTop[2] - holeDiamPx * 0.5f) / w;
                            botCx = (rBot[2] - holeDiamPx * 0.5f) / w;
                            radiusH = (holeDiamPx * 0.5f) / h + haloPad;
                        }
                    } else if (rTop[1] > 6) {
                        // Top cutout has true vertical bounds while bottom safe-inset cutout extends to bottom display edge
                        float holeDiamPx = topH;
                        if (!safeProfile.flushUnderGlassLens || holeDiamPx <= h * 0.415f) {
                            topCy = ((rTop[1] + rTop[3]) * 0.5f) / h;
                            topCx = (rTop[2] - holeDiamPx * 0.5f) / w;
                            botCx = (rBot[2] - holeDiamPx * 0.5f) / w;
                            radiusH = (holeDiamPx * 0.5f) / h + haloPad;
                            if (rBot[1] > h * 0.48f && rBot[1] + holeDiamPx <= h + 4) {
                                botCy = (rBot[1] + holeDiamPx * 0.5f) / h;
                            }
                        }
                    }
                    // When both rTop[0] <= 6 and rTop[1] <= 6, the rects are full-bleed safe-area zones
                    // rather than optical lens bounds; retain safeProfile's calibrated optical centers.
                }
            } else if (leftCutouts.size() == 1) {
                int[] merged = leftCutouts.get(0);
                int mw = merged[2] - merged[0];
                int mh = merged[3] - merged[1];
                if (mh >= h * 0.55f && merged[2] <= w * 0.42f && merged[0] > 6) {
                    // Floating pill cutout with real left & right optical bounds (merged[0] > 6).
                    // Note: flush left-edge safe-area boxes ([0, 0, right, h]) omit the left lens boundary
                    // and vary in right-edge safe margin across HyperOS builds, so they stay locked to
                    // safeProfile's hardware-verified optical centers & generation-specific hole radius.
                    topCx = ((merged[0] + merged[2]) * 0.5f) / w;
                    botCx = topCx;
                    float holeR = (mw * 0.5f) / h;
                    float minHoleR = safeProfile.flushUnderGlassLens ? 0.165f : 0.19f;
                    float maxHoleR = safeProfile.flushUnderGlassLens ? 0.208f : 0.24f;
                    if (holeR >= minHoleR && holeR <= maxHoleR) {
                        radiusH = holeR + haloPad;
                    }
                }
            }
        }

        float minRadiusH = (safeProfile.flushUnderGlassLens || !safeFine.isZero()) ? 0.160f : 0.195f;
        float maxRadiusH = !safeFine.isZero() ? 0.252f : 0.2465f;
        radiusH = clampFloat(radiusH * safeScale.multiplier + safeFine.drDeltaRatio(), minRadiusH, maxRadiusH);
        float radiusW = radiusH / aspect;
        float maxSafeRightRatio = LENS_RING_STRIP_WIDTH_RATIO - 0.0065f;
        float minSafeLeftRatio = 0.0065f;

        float totalDx = safeOffset.deltaXRatio + safeFine.dxDeltaRatio();
        float totalDy = safeFine.dyDeltaRatio();
        float spanHalf = safeFine.spanHalfDeltaRatio();

        topCx = clampFloat(topCx + totalDx, minSafeLeftRatio + radiusW, maxSafeRightRatio - radiusW);
        botCx = clampFloat(botCx + totalDx, minSafeLeftRatio + radiusW, maxSafeRightRatio - radiusW);
        topCy = clampFloat(topCy + totalDy - spanHalf, radiusH + 0.0065f, 0.492f);
        botCy = clampFloat(botCy + totalDy + spanHalf, 0.508f, 1.0f - radiusH - 0.0065f);

        return new LensGeometry(topCx, topCy, botCx, botCy, radiusH, aspect);
    }

    /**
     * Resolves top (EV) and bottom (Fuel) camera cutout neon rings strictly from real vehicle
     * percentages (never fabricating placeholder 50% values when official widgets omit percentages).
     */
    static LensRingsSpec resolveLensRings(
            LensRingMode mode,
            VehicleType vehicleType,
            VehicleStatus rawStatus,
            PhoneCockpitCard.Model cockpitModel) {
        LensRingMode safeMode = mode == null ? LensRingMode.AUTO : mode;
        if (safeMode == LensRingMode.OFF) {
            return LensRingsSpec.OFF;
        }
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();
        Integer elecPct = rawStatus != null ? sanitizePercent(rawStatus.electricPercent()) : null;
        Integer fuelPct = (!twoWheel && rawStatus != null) ? sanitizePercent(rawStatus.fuelPercent()) : null;
        if (elecPct != null && elecPct == 0
                && (rawStatus == null || rawStatus.electricKm() == null)
                && fuelPct != null && fuelPct > 0) {
            elecPct = null;
        }

        if (cockpitModel != null && cockpitModel.energyBars() != null) {
            for (PhoneCockpitCard.EnergyBarModel bar : cockpitModel.energyBars()) {
                if (bar == null || !bar.hasPercent()) continue;
                if (!bar.fuel() && elecPct == null) {
                    elecPct = sanitizePercent(bar.percent());
                } else if (bar.fuel() && fuelPct == null) {
                    fuelPct = sanitizePercent(bar.percent());
                }
            }
        }

        String motion = "";
        if (rawStatus != null && rawStatus.motion() != null && !rawStatus.motion().isEmpty()) {
            motion = rawStatus.motion();
        } else if (cockpitModel != null && cockpitModel.motionText() != null) {
            motion = cockpitModel.motionText();
        }
        boolean charging = isChargingText(motion);

        if (elecPct != null && fuelPct != null) {
            LensRingTheme evTheme = charging
                    ? LensRingTheme.ELECTRIC_CHARGING
                    : (elecPct <= 15 ? LensRingTheme.LOW_ALERT : LensRingTheme.ELECTRIC_MINT);
            LensRingTheme fuelTheme = fuelPct <= 12 ? LensRingTheme.LOW_ALERT : LensRingTheme.FUEL_AMBER;
            return new LensRingsSpec(
                    new LensRingArc(true, true, elecPct, evTheme),
                    new LensRingArc(true, true, fuelPct, fuelTheme));
        }

        if (elecPct != null) {
            LensRingTheme evTheme = charging
                    ? LensRingTheme.ELECTRIC_CHARGING
                    : (elecPct <= 15 ? LensRingTheme.LOW_ALERT : LensRingTheme.ELECTRIC_MINT);
            LensRingArc primary = new LensRingArc(true, true, elecPct, evTheme);
            LensRingArc secondary = safeMode == LensRingMode.DUAL_MIRROR
                    ? primary
                    : LensRingArc.SUBTLE_TRACK_ONLY;
            return new LensRingsSpec(primary, secondary);
        }

        if (fuelPct != null) {
            LensRingTheme fuelTheme = fuelPct <= 12 ? LensRingTheme.LOW_ALERT : LensRingTheme.FUEL_AMBER;
            LensRingArc fuelArc = new LensRingArc(true, true, fuelPct, fuelTheme);
            LensRingArc top = safeMode == LensRingMode.DUAL_MIRROR
                    ? fuelArc
                    : LensRingArc.SUBTLE_TRACK_ONLY;
            return new LensRingsSpec(top, fuelArc);
        }

        return LensRingsSpec.OFF;
    }

    static boolean isChargingText(String text) {
        if (text == null || text.isEmpty()) return false;
        return text.contains("充电") || text.contains("快充") || text.contains("慢充") || text.contains("补能");
    }

    private static Integer sanitizePercent(Integer raw) {
        if (raw == null) return null;
        return Math.max(0, Math.min(100, raw));
    }

    private static float clampFloat(float v, float min, float max) {
        if (min > max) return (min + max) * 0.5f;
        return Math.max(min, Math.min(max, v));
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

    static boolean isLikelyXiaomi18Series(String model, String marketName) {
        return isLikelyXiaomi18Series(model, marketName, "");
    }

    static boolean isLikelyXiaomi18Series(String model, String marketName, String deviceCodename) {
        if (isFoldOrFlipFormFactor(model, marketName)) {
            return false;
        }
        String normModel = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_18_PRO_MODELS.contains(normModel)) {
            return true;
        }
        String normDevice = deviceCodename == null ? "" : deviceCodename.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_18_PRO_CODENAMES.contains(normDevice)) {
            return true;
        }
        String combined = ((marketName == null ? "" : marketName) + " " + normModel)
                .toLowerCase(Locale.ROOT);
        return combined.contains("18 pro") || combined.contains("18pro");
    }

    static boolean isKnownXiaomiRearScreenModel(String model, String marketName) {
        return isKnownXiaomiRearScreenModel(model, marketName, "");
    }

    static boolean isKnownXiaomiRearScreenModel(String model, String marketName, String deviceCodename) {
        if (isFoldOrFlipFormFactor(model, marketName)) {
            return false;
        }
        String normModel = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_17_PRO_MODELS.contains(normModel)
                || KNOWN_XIAOMI_18_PRO_MODELS.contains(normModel)) {
            return true;
        }
        String normDevice = deviceCodename == null ? "" : deviceCodename.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_XIAOMI_17_PRO_CODENAMES.contains(normDevice)
                || KNOWN_XIAOMI_18_PRO_CODENAMES.contains(normDevice)) {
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

    static boolean isSupportedRearScreenDevice(
            boolean isXiaomiRomOrDevice,
            boolean hasHardwareRearDisplay,
            SubScreenCenterStatus subScreenCenterStatus,
            String model,
            String marketName) {
        return isSupportedRearScreenDevice(
                isXiaomiRomOrDevice,
                hasHardwareRearDisplay,
                subScreenCenterStatus,
                model,
                marketName,
                "");
    }

    static boolean isSupportedRearScreenDevice(
            boolean isXiaomiRomOrDevice,
            boolean hasHardwareRearDisplay,
            SubScreenCenterStatus subScreenCenterStatus,
            String model,
            String marketName,
            String deviceCodename) {
        if (!isXiaomiRomOrDevice) {
            return false;
        }
        if (subScreenCenterStatus != null && subScreenCenterStatus != SubScreenCenterStatus.NOT_INSTALLED) {
            return true;
        }
        if (isFoldOrFlipFormFactor(model, marketName)) {
            return false;
        }
        return hasHardwareRearDisplay
                || isKnownXiaomiRearScreenModel(model, marketName, deviceCodename);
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
        if (extractSubScreenMajorVersion(versionName) >= 2) {
            return SubScreenCenterStatus.READY;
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

    static int extractSubScreenMajorVersion(String versionName) {
        if (versionName == null || versionName.trim().isEmpty()) return -1;
        String clean = versionName.trim();
        if (clean.regionMatches(true, 0, "RELEASE-", 0, "RELEASE-".length())) {
            clean = clean.substring("RELEASE-".length()).trim();
        }
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1).trim();
        }
        int dot = clean.indexOf('.');
        if (dot <= 0) return -1;
        String head = clean.substring(0, dot);
        for (int i = 0; i < head.length(); i++) {
            if (!Character.isDigit(head.charAt(i))) return -1;
        }
        try {
            return Integer.parseInt(head);
        } catch (NumberFormatException ignored) {
            return -1;
        }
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

    static boolean isSafeSubScreenSettingsActivityName(String className) {
        if (className == null || className.trim().isEmpty()) return false;
        String lower = className.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("launcher") || lower.contains("home") || lower.contains("aod") || lower.contains("panel")) {
            return false;
        }
        return lower.contains("setting") || lower.contains("config") || lower.contains("manage") || lower.contains("preference");
    }

    static boolean isExternalOrVirtualDisplayName(String displayName) {
        if (displayName == null) return false;
        String lower = displayName.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.contains("pocket car")
                || lower.contains("scrcpy")
                || lower.contains("miracast")
                || lower.contains("wifidisplay")
                || lower.contains("wifi display")
                || lower.contains("chromecast")
                || lower.contains("airplay")
                || lower.contains("overlay #")
                || lower.contains("simulate")
                || lower.contains("模拟")
                || lower.contains("virtual")
                || lower.contains("hdmi")
                || lower.contains("displayport");
    }

    static boolean isBuiltInOrSubScreenDisplayName(String displayName) {
        if (displayName == null) return false;
        String lower = displayName.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.contains("内置")
                || lower.contains("built-in")
                || lower.contains("internal")
                || lower.contains("背屏")
                || lower.contains("副屏")
                || lower.contains("妙享")
                || lower.contains("百变")
                || lower.contains("subscreen")
                || lower.contains("sub_screen")
                || lower.contains("sub screen")
                || lower.contains("rear")
                || lower.contains("secondary");
    }

    static boolean isKnownExactRearResolution(int widthPx, int heightPx) {
        int w = Math.max(widthPx, heightPx);
        int h = Math.min(widthPx, heightPx);
        return (w == DEFAULT_REAR_WIDTH_PX && h == DEFAULT_REAR_HEIGHT_PX)
                || (w == XIAOMI_18_PRO_WIDTH_PX && h == XIAOMI_18_PRO_HEIGHT_PX)
                || (w == WIDE_REAR_WIDTH_PX && h == WIDE_REAR_HEIGHT_PX);
    }

    /**
     * Matches Xiaomi 17 Pro / 18 Pro's physical secondary rear display across both HyperOS 3
     * (where Display 1 shares Display 0's {@code "内置屏幕"} name) and HyperOS 4 on Xiaomi 18 Pro
     * (where Display 1 carries {@link Display#FLAG_OWN_CONTENT_ONLY} and may report a distinct
     * subscreen / built-in display name), while strictly rejecting private, virtual, cast, and
     * external HDMI/Miracast displays.
     */
    static boolean isMatchingRearBuiltInDisplay(
            int displayId,
            String displayName,
            int displayFlags,
            String defaultDisplayName) {
        if (displayId <= Display.DEFAULT_DISPLAY) return false;
        if ((displayFlags & Display.FLAG_PRIVATE) != 0) return false;
        if (isExternalOrVirtualDisplayName(displayName)) return false;

        if (defaultDisplayName != null && !defaultDisplayName.trim().isEmpty()
                && defaultDisplayName.equals(displayName)) {
            return true;
        }
        if ((displayFlags & Display.FLAG_PRESENTATION) != 0) {
            return false;
        }
        if (isBuiltInOrSubScreenDisplayName(displayName)) {
            return true;
        }
        if ((displayFlags & DISPLAY_FLAG_REAR) != 0) {
            return true;
        }
        return displayId == 1;
    }

    static int scoreRearDisplayCandidate(
            int displayId,
            String displayName,
            int displayFlags,
            int displayWidthPx,
            int displayHeightPx,
            String defaultDisplayName,
            int primaryWidthPx,
            int primaryHeightPx) {
        if (!isMatchingRearBuiltInDisplay(displayId, displayName, displayFlags, defaultDisplayName)
                || !isCompactRearDisplayDimensions(
                        displayWidthPx, displayHeightPx, primaryWidthPx, primaryHeightPx)) {
            return -1;
        }
        int score = 10;
        if (displayId == 1) {
            score += 40;
        }
        if (isKnownExactRearResolution(displayWidthPx, displayHeightPx)) {
            score += 30;
        }
        if ((displayFlags & (DISPLAY_FLAG_OWN_CONTENT_ONLY | DISPLAY_FLAG_REAR)) != 0) {
            score += 10;
        }
        if (defaultDisplayName != null && defaultDisplayName.equals(displayName)) {
            score += 10;
        }
        return score;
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
        return estimateSingleRvBitmapBytes(carW, carH, includeBgFrame, MAX_QUICK_SLOTS, true);
    }

    static int estimateSingleRvBitmapBytes(int carW, int carH, boolean includeBgFrame, int iconSlotCount) {
        return estimateSingleRvBitmapBytes(carW, carH, includeBgFrame, iconSlotCount, true);
    }

    static int estimateSingleRvBitmapBytes(
            int carW,
            int carH,
            boolean includeBgFrame,
            int iconSlotCount,
            boolean includeLensRings) {
        int carBytes = (carW > 0 && carH > 0) ? (carW * carH * 4) : 0;
        int bgBytes = includeBgFrame ? (BG_FRAME_W_PX * BG_FRAME_H_PX * 4) : 0;
        int iconBytes = Math.max(0, iconSlotCount) * (SLOT_ICON_SIDE_PX * SLOT_ICON_SIDE_PX * 4);
        int ringBytes = includeLensRings ? (LENS_RING_BMP_W_PX * LENS_RING_BMP_H_PX * 4) : 0;
        return carBytes + bgBytes + iconBytes + ringBytes;
    }

    static PhoneCockpitCard.TileModel createRefreshTile(boolean refreshReady) {
        return new PhoneCockpitCard.TileModel(
                null,
                null,
                REFRESH_ACTION_LABEL,
                "",
                refreshReady,
                false,
                false,
                refreshReady ? "" : "正在刷新或控车中");
    }

    static boolean isRefreshTile(PhoneCockpitCard.TileModel tile) {
        if (tile == null || tile.slotAction() != null || tile.iconAction() != null) {
            return false;
        }
        String lbl = tile.label() == null ? "" : tile.label().trim();
        return REFRESH_ACTION_LABEL.equals(lbl) || REFRESH_SHORT_LABEL.equals(lbl);
    }

    static PhoneCockpitCard.TileModel createSwitchVehicleTile(boolean switchReady) {
        return new PhoneCockpitCard.TileModel(
                null,
                null,
                SWITCH_VEHICLE_ACTION_LABEL,
                "",
                switchReady,
                false,
                false,
                switchReady ? "" : "车库仅单辆可见座驾");
    }

    static boolean isSwitchVehicleTile(PhoneCockpitCard.TileModel tile) {
        if (tile == null || tile.slotAction() != null || tile.iconAction() != null) {
            return false;
        }
        String lbl = tile.label() == null ? "" : tile.label().trim();
        return SWITCH_VEHICLE_ACTION_LABEL.equals(lbl) || SWITCH_VEHICLE_SHORT_LABEL.equals(lbl);
    }

    static RearSlotOption slotOptionOfTile(PhoneCockpitCard.TileModel tile) {
        if (tile == null) return null;
        if (isRefreshTile(tile)) return RearSlotOption.REFRESH;
        if (isSwitchVehicleTile(tile)) return RearSlotOption.SWITCH_VEHICLE;
        return tile.slotAction() == null ? null : RearSlotOption.ofAction(tile.slotAction());
    }

    static String slotSignatureId(PhoneCockpitCard.TileModel tile) {
        if (isRefreshTile(tile)) return SLOT_ID_REFRESH;
        if (isSwitchVehicleTile(tile)) return SLOT_ID_SWITCH_VEHICLE;
        if (tile != null && tile.slotAction() != null) return tile.slotAction().id;
        return "none";
    }

    static List<RearSlotOption> buildSelectableSlotOptions(
            VehicleType vehicleType,
            List<PhoneCockpitCard.TileModel> liveTiles) {
        return buildSelectableSlotOptions(vehicleType, liveTiles, false);
    }

    static List<RearSlotOption> buildSelectableSlotOptions(
            VehicleType vehicleType,
            List<PhoneCockpitCard.TileModel> liveTiles,
            boolean multiVehicleSwitchable) {
        List<RearSlotOption> options = new ArrayList<>();
        if (liveTiles != null) {
            for (PhoneCockpitCard.TileModel tile : liveTiles) {
                if (tile != null && tile.slotAction() != null) {
                    RearSlotOption opt = RearSlotOption.ofAction(tile.slotAction());
                    if (opt != null && !options.contains(opt)) {
                        options.add(opt);
                    }
                }
            }
        }
        if (options.isEmpty()) {
            VehicleType vt = vehicleType == null ? VehicleType.CAR : vehicleType;
            for (CarAction fallback : List.of(
                    CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.TRUNK, CarAction.WINDOW_VENT)) {
                if (vt.allowsAction(fallback)) {
                    RearSlotOption opt = RearSlotOption.ofAction(fallback);
                    if (opt != null && !options.contains(opt)) {
                        options.add(opt);
                    }
                }
            }
        }
        if (!options.contains(RearSlotOption.REFRESH)) {
            options.add(RearSlotOption.REFRESH);
        }
        if (multiVehicleSwitchable && !options.contains(RearSlotOption.SWITCH_VEHICLE)) {
            options.add(RearSlotOption.SWITCH_VEHICLE);
        }
        return Collections.unmodifiableList(options);
    }

    static String resolveSlotOptionPickerLabel(
            BrandConfig brand,
            RearSlotOption option,
            java.util.Map<CarAction, BrandAdapter.Control> liveControls) {
        if (option == null) return "未设";
        if (option.refresh()) return REFRESH_ACTION_LABEL;
        if (option.switchVehicle()) return SWITCH_VEHICLE_ACTION_LABEL;
        CarAction action = option.carAction();
        if (action == null) return "未设";
        if (brand != null && brand.isTwoWheel()) {
            return VehicleType.TWO_WHEEL.sanitizeActionLabel(action, action.label);
        }
        return WearDialStudioModel.resolveBaseActionLabel(brand, action, liveControls);
    }

    /**
     * Assigns {@code picked} to {@code slotIndex} (swapping in-place when {@code picked} already
     * occupies another slot so the tapped slot always receives {@code picked} regardless of index
     * order) and fills any remaining capacity up to {@link #MAX_QUICK_SLOTS} from {@code candidates}.
     */
    static List<RearSlotOption> assignSlotAtIndex(
            List<PhoneCockpitCard.TileModel> currentSlots,
            int slotIndex,
            RearSlotOption picked,
            List<RearSlotOption> candidates) {
        List<RearSlotOption> working = new ArrayList<>(MAX_QUICK_SLOTS);
        if (currentSlots != null) {
            for (PhoneCockpitCard.TileModel t : currentSlots) {
                RearSlotOption opt = slotOptionOfTile(t);
                if (opt != null && !working.contains(opt) && working.size() < MAX_QUICK_SLOTS) {
                    working.add(opt);
                }
            }
        }
        if (picked != null) {
            int clampedTarget = Math.max(0, Math.min(MAX_QUICK_SLOTS - 1, slotIndex));
            int existingIdx = working.indexOf(picked);
            if (clampedTarget < working.size()) {
                if (existingIdx >= 0 && existingIdx != clampedTarget) {
                    RearSlotOption displaced = working.get(clampedTarget);
                    working.set(clampedTarget, picked);
                    working.set(existingIdx, displaced);
                } else if (existingIdx < 0) {
                    working.set(clampedTarget, picked);
                }
            } else {
                if (existingIdx >= 0) {
                    working.remove(existingIdx);
                }
                working.add(picked);
            }
        }
        if (candidates != null) {
            for (RearSlotOption cand : candidates) {
                if (working.size() >= MAX_QUICK_SLOTS) break;
                if (cand != null && !working.contains(cand)) {
                    working.add(cand);
                }
            }
        }
        return Collections.unmodifiableList(working);
    }

    static List<PhoneCockpitCard.TileModel> resolveDisplaySlots(
            BrandConfig brand,
            PhoneCockpitCard.Model cockpitModel,
            List<CarAction> preferredSlots) {
        return resolveDisplaySlotOptions(brand, cockpitModel, RearSlotOption.fromActions(preferredSlots));
    }

    static List<PhoneCockpitCard.TileModel> resolveDisplaySlotOptions(
            BrandConfig brand,
            PhoneCockpitCard.Model cockpitModel,
            List<RearSlotOption> preferredOptions) {
        return resolveDisplaySlotOptions(brand, cockpitModel, preferredOptions, true);
    }

    static List<PhoneCockpitCard.TileModel> resolveDisplaySlotOptions(
            BrandConfig brand,
            PhoneCockpitCard.Model cockpitModel,
            List<RearSlotOption> preferredOptions,
            boolean multiVehicleSwitchable) {
        if (cockpitModel == null) return Collections.emptyList();
        if (cockpitModel.readOnly()) {
            if (multiVehicleSwitchable && preferredOptions != null
                    && preferredOptions.contains(RearSlotOption.SWITCH_VEHICLE)) {
                return Collections.singletonList(createSwitchVehicleTile(true));
            }
            return Collections.emptyList();
        }
        List<PhoneCockpitCard.TileModel> tiles = cockpitModel.tiles() == null
                ? Collections.emptyList()
                : cockpitModel.tiles();
        if (tiles.isEmpty()) {
            if (multiVehicleSwitchable && preferredOptions != null
                    && preferredOptions.contains(RearSlotOption.SWITCH_VEHICLE)) {
                return Collections.singletonList(createSwitchVehicleTile(true));
            }
            return Collections.emptyList();
        }

        VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
        boolean refreshReady = cockpitModel.refreshEnabled();
        List<PhoneCockpitCard.TileModel> selected = new ArrayList<>(MAX_QUICK_SLOTS);
        Set<String> usedIds = new LinkedHashSet<>();

        if (preferredOptions != null) {
            for (RearSlotOption pref : preferredOptions) {
                if (pref == null) continue;
                if (pref.refresh()) {
                    if (usedIds.add(SLOT_ID_REFRESH)) {
                        selected.add(createRefreshTile(refreshReady));
                        if (selected.size() >= MAX_QUICK_SLOTS) return selected;
                    }
                    continue;
                }
                if (pref.switchVehicle()) {
                    if (multiVehicleSwitchable && usedIds.add(SLOT_ID_SWITCH_VEHICLE)) {
                        selected.add(createSwitchVehicleTile(true));
                        if (selected.size() >= MAX_QUICK_SLOTS) return selected;
                    }
                    continue;
                }
                CarAction act = pref.carAction();
                if (act == null || (!vType.allowsAction(act) && !act.id.startsWith("lynk_"))) continue;
                PhoneCockpitCard.TileModel match = findMatchingTile(tiles, act);
                if (match != null && match.slotAction() != null && usedIds.add(match.slotAction().id)) {
                    selected.add(match);
                    if (selected.size() >= MAX_QUICK_SLOTS) return selected;
                }
            }
        }

        for (PhoneCockpitCard.TileModel tile : tiles) {
            if (tile == null || tile.slotAction() == null) continue;
            if (!vType.allowsAction(tile.slotAction()) && !tile.slotAction().id.startsWith("lynk_")) continue;
            if (usedIds.add(tile.slotAction().id)) {
                selected.add(tile);
                if (selected.size() >= MAX_QUICK_SLOTS) break;
            }
        }

        if (!selected.isEmpty() && selected.size() < MAX_QUICK_SLOTS && usedIds.add(SLOT_ID_REFRESH)) {
            selected.add(createRefreshTile(refreshReady));
        }
        if (!selected.isEmpty()
                && selected.size() < MAX_QUICK_SLOTS
                && multiVehicleSwitchable
                && usedIds.add(SLOT_ID_SWITCH_VEHICLE)) {
            selected.add(createSwitchVehicleTile(true));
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

    static String formatRearSwitchableTitle(
            PhoneCockpitCard.Model model,
            int switchableVehicleCount,
            boolean pickerOpen) {
        if (pickerOpen) {
            return NATIVE_PICKER_TITLE;
        }
        String base = formatRearTitle(model);
        if (base.isEmpty() && model != null && switchableVehicleCount >= 2) {
            base = model.title() == null ? "" : model.title().trim();
        }
        if (base.isEmpty() || switchableVehicleCount < 2) {
            return base;
        }
        return switchableVehicleCount == 2 ? (base + " ⇄") : (base + " ▾");
    }

    static String stripInteractiveTitleIndicator(String title) {
        if (title == null) return "";
        String trimmed = title.trim();
        if (NATIVE_PICKER_TITLE.equals(trimmed)) {
            return "";
        }
        for (String suffix : new String[]{" ⇄", " ▾", " ✕"}) {
            if (trimmed.endsWith(suffix)) {
                return trimmed.substring(0, trimmed.length() - suffix.length()).trim();
            }
        }
        return trimmed;
    }

    static int countSwitchableVehicles(List<VehicleProfile> allVehicles, String activeVehicleId) {
        if (allVehicles == null || allVehicles.size() < 2) return allVehicles == null ? 0 : allVehicles.size();
        String resolvedActiveId = activeVehicleId == null ? "" : activeVehicleId.trim();
        int count = 0;
        for (VehicleProfile v : allVehicles) {
            if (v == null) continue;
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            if (v.wearVisible() || isActive) {
                count++;
            }
        }
        return count;
    }

    static List<RearSwitchableVehicle> resolveSwitchableVehicles(
            List<VehicleProfile> allVehicles,
            String activeVehicleId,
            String liveActiveDisplayName,
            VehicleStatus liveActiveReading,
            VehicleIdentityAnchor.Evaluation activeEval,
            Function<String, VehicleStatus> cachedReadingLookup,
            Function<VehicleProfile, VehicleIdentityAnchor.ProtectionDescriptor> protectionLookup) {
        if (allVehicles == null || allVehicles.size() < 2) {
            return Collections.emptyList();
        }
        String resolvedActiveId = activeVehicleId == null ? "" : activeVehicleId.trim();
        List<VehicleProfile> visible = new ArrayList<>(allVehicles.size());
        for (VehicleProfile v : allVehicles) {
            if (v == null) continue;
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            if (v.wearVisible() || isActive) {
                visible.add(v);
            }
        }
        if (visible.size() < 2) {
            return Collections.emptyList();
        }

        List<VehicleProfile> bounded;
        if (visible.size() <= MAX_SWITCHABLE_VEHICLES) {
            bounded = visible;
        } else {
            bounded = new ArrayList<>(MAX_SWITCHABLE_VEHICLES);
            VehicleProfile activeObj = null;
            for (VehicleProfile v : visible) {
                if (resolvedActiveId.equals(v.vehicleId())) {
                    activeObj = v;
                    break;
                }
            }
            for (VehicleProfile v : visible) {
                if (bounded.size() >= MAX_SWITCHABLE_VEHICLES) break;
                bounded.add(v);
            }
            if (activeObj != null && !bounded.contains(activeObj) && !bounded.isEmpty()) {
                bounded.set(bounded.size() - 1, activeObj);
            }
        }

        List<String> rawNames = new ArrayList<>(bounded.size());
        for (VehicleProfile v : bounded) {
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            String raw = (isActive && liveActiveDisplayName != null && !liveActiveDisplayName.trim().isEmpty())
                    ? liveActiveDisplayName.trim()
                    : v.displayName();
            rawNames.add(WearVehicleSwitchProtocol.truncateWireName(raw));
        }

        List<RearSwitchableVehicle> result = new ArrayList<>(bounded.size());
        for (int i = 0; i < bounded.size(); i++) {
            VehicleProfile v = bounded.get(i);
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            String dispName = rawNames.get(i);
            String slotShort = compactPickerSlotName(dispName, rawNames);
            VehicleStatus reading;
            if (isActive) {
                reading = (liveActiveReading != null && liveActiveReading.updatedAt() > 0L)
                        ? liveActiveReading
                        : (cachedReadingLookup == null ? VehicleStatus.EMPTY : cachedReadingLookup.apply(v.vehicleId()));
            } else {
                reading = cachedReadingLookup == null ? VehicleStatus.EMPTY : cachedReadingLookup.apply(v.vehicleId());
            }
            String metric = WearVehicleSwitchProtocol.compactMetric(reading, v.vehicleType());
            String guard = isActive
                    ? WearVehicleSwitchProtocol.guardToken(activeEval)
                    : (protectionLookup == null ? "" : WearVehicleSwitchProtocol.guardToken(protectionLookup.apply(v)));
            result.add(new RearSwitchableVehicle(
                    v.vehicleId(),
                    dispName,
                    slotShort,
                    v.brandId(),
                    v.vehicleType(),
                    metric,
                    isActive,
                    guard));
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Produces a crisp 2..4 character label for 64x64 {@code RemoteViews} picker capsules, preserving
     * distinguishing suffixes when two garage vehicles share a common brand prefix (e.g. "吉利银河E5"
     * vs. "吉利银河L7" -> "银河E5" / "银河L7").
     */
    static String compactPickerSlotName(String rawName, List<String> siblingNames) {
        if (rawName == null) return "座驾";
        String clean = rawName.replaceAll("\s+", "").trim();
        if (clean.isEmpty()) return "座驾";
        int cpLen = clean.codePointCount(0, clean.length());
        if (cpLen <= 3 || measureTextEmUnits(clean) <= 3.4f) {
            return clean;
        }
        int bestSharedPrefixCp = 0;
        if (siblingNames != null) {
            for (String otherRaw : siblingNames) {
                if (otherRaw == null) continue;
                String other = otherRaw.replaceAll("\s+", "").trim();
                if (other.equals(clean) || other.isEmpty()) continue;
                int shared = sharedPrefixCodePoints(clean, other);
                if (shared > bestSharedPrefixCp) {
                    bestSharedPrefixCp = shared;
                }
            }
        }
        if (bestSharedPrefixCp >= 2 && bestSharedPrefixCp < cpLen) {
            int keepTailCp = Math.min(cpLen, Math.max(2, Math.min(4, cpLen - bestSharedPrefixCp + 1)));
            // Include 1 context char before suffix if tail alone is <=2 chars (e.g. "吉利银河E5" -> "银河E5" or "河E5")
            int startCp = Math.max(0, cpLen - keepTailCp);
            String tail = sliceCodePoints(clean, startCp, cpLen);
            while (tail.codePointCount(0, tail.length()) > 2 && measureTextEmUnits(tail) > 3.6f) {
                tail = sliceCodePoints(tail, 1, tail.codePointCount(0, tail.length()));
            }
            return tail;
        }
        int takeCp = Math.min(cpLen, 4);
        String head = sliceCodePoints(clean, 0, takeCp);
        while (head.codePointCount(0, head.length()) > 2 && measureTextEmUnits(head) > 3.6f) {
            head = sliceCodePoints(head, 0, head.codePointCount(0, head.length()) - 1);
        }
        return head;
    }

    private static int sharedPrefixCodePoints(String a, String b) {
        int aLen = a.codePointCount(0, a.length());
        int bLen = b.codePointCount(0, b.length());
        int limit = Math.min(aLen, bLen);
        int i = 0;
        int ai = 0;
        int bi = 0;
        while (i < limit) {
            int cpA = a.codePointAt(ai);
            int cpB = b.codePointAt(bi);
            if (cpA != cpB) break;
            ai += Character.charCount(cpA);
            bi += Character.charCount(cpB);
            i++;
        }
        return i;
    }

    private static String sliceCodePoints(String s, int startCp, int endCp) {
        int startIdx = s.offsetByCodePoints(0, startCp);
        int endIdx = s.offsetByCodePoints(0, endCp);
        return s.substring(startIdx, endIdx);
    }

    static RearSwitchableVehicle resolveNextDirectSwitchTarget(List<RearSwitchableVehicle> switchable) {
        if (switchable == null || switchable.size() < 2) return null;
        int activeIdx = -1;
        for (int i = 0; i < switchable.size(); i++) {
            RearSwitchableVehicle v = switchable.get(i);
            if (v != null && v.active()) {
                activeIdx = i;
                break;
            }
        }
        int start = activeIdx >= 0 ? activeIdx + 1 : 0;
        for (int offset = 0; offset < switchable.size(); offset++) {
            RearSwitchableVehicle cand = switchable.get((start + offset) % switchable.size());
            if (cand != null && !cand.active()) {
                return cand;
            }
        }
        return null;
    }

    /**
     * Maps 3..6 switchable vehicles onto the 4 physical bottom capsules of {@code miui.rear.rv}:
     * <ul>
     *   <li>3 vehicles: {@code [v0, v1, v2, CANCEL]} — all 3 vehicles in order + symmetrical Cancel pill;</li>
     *   <li>4 vehicles: {@code [v0, v1, v2, v3]} — all 4 vehicles in order (active highlighted);</li>
     *   <li>5+ vehicles: 4 non-active target vehicles rotating forward from the active vehicle index
     *       so every target car is reachable in 1 tap (tapping header {@code "选择座驾 ✕"} cancels).</li>
     * </ul>
     */
    static List<NativePickerSlot> selectNativePickerCandidates(List<RearSwitchableVehicle> switchable) {
        if (switchable == null || switchable.size() < 2) {
            return Collections.emptyList();
        }
        List<NativePickerSlot> out = new ArrayList<>(MAX_NATIVE_PICKER_SLOTS);
        if (switchable.size() <= MAX_NATIVE_PICKER_SLOTS) {
            for (RearSwitchableVehicle v : switchable) {
                if (v != null) {
                    out.add(NativePickerSlot.forVehicle(v));
                }
            }
            if (out.size() < MAX_NATIVE_PICKER_SLOTS) {
                out.add(NativePickerSlot.CANCEL);
            }
            return Collections.unmodifiableList(out);
        }

        int activeIdx = 0;
        for (int i = 0; i < switchable.size(); i++) {
            RearSwitchableVehicle v = switchable.get(i);
            if (v != null && v.active()) {
                activeIdx = i;
                break;
            }
        }
        for (int step = 1; step < switchable.size() && out.size() < MAX_NATIVE_PICKER_SLOTS; step++) {
            RearSwitchableVehicle cand = switchable.get((activeIdx + step) % switchable.size());
            if (cand != null && !cand.active()) {
                out.add(NativePickerSlot.forVehicle(cand));
            }
        }
        return Collections.unmodifiableList(out);
    }

    static boolean isWithinPostSwitchControlGuard(long lastSwitchElapsedMs, long nowElapsedMs) {
        return lastSwitchElapsedMs > 0L
                && nowElapsedMs >= lastSwitchElapsedMs
                && (nowElapsedMs - lastSwitchElapsedMs) < POST_SWITCH_CONTROL_GUARD_MS;
    }

    static String formatRearHeroLine(PhoneCockpitCard.Model model) {
        return formatRearHeroLine(model, null);
    }

    static String formatRearHeroLine(PhoneCockpitCard.Model model, VehicleStatus rawStatus) {
        if (model == null) return "--";
        String num = model.heroNumber() == null ? "--" : model.heroNumber().trim();
        String unit = model.heroUnit() == null ? "" : model.heroUnit().trim();
        String base = unit.isEmpty() ? num : (num + " " + unit);

        boolean twoWheel = model.vehicleType() != null && model.vehicleType().isTwoWheel();
        Integer elecPct = rawStatus != null ? sanitizePositivePercent(rawStatus.electricPercent()) : null;
        Integer fuelPct = (!twoWheel && rawStatus != null) ? sanitizePositivePercent(rawStatus.fuelPercent()) : null;
        boolean hasFuelChannel = !twoWheel && rawStatus != null
                && (rawStatus.fuelKm() != null || rawStatus.fuelPercent() != null);

        if (model.energyBars() != null) {
            for (PhoneCockpitCard.EnergyBarModel bar : model.energyBars()) {
                if (bar == null) continue;
                if (bar.fuel() && !twoWheel) {
                    hasFuelChannel = true;
                }
                if (!bar.hasPercent() || bar.percent() <= 0) continue;
                if (!bar.fuel() && elecPct == null) {
                    elecPct = sanitizePositivePercent(bar.percent());
                } else if (bar.fuel() && !twoWheel && fuelPct == null) {
                    fuelPct = sanitizePositivePercent(bar.percent());
                }
            }
        }

        if (elecPct != null && fuelPct != null) {
            if (!unit.contains("%")) {
                return base + " · 电" + elecPct + "% 油" + fuelPct + "%";
            }
            return base + " · 油" + fuelPct + "%";
        }
        if (fuelPct != null && !unit.contains("%")) {
            return base + " · 油" + fuelPct + "%";
        }
        if (elecPct != null && !unit.contains("%")) {
            return hasFuelChannel
                    ? (base + " · 电" + elecPct + "%")
                    : (base + " · " + elecPct + "%");
        }
        return base;
    }

    private static Integer sanitizePositivePercent(Integer raw) {
        if (raw == null || raw <= 0) return null;
        return Math.min(100, raw);
    }

    /**
     * DPI-invariant physical-pixel layout specification derived strictly from the rear display's
     * hardware pixel dimensions (e.g. {@code 904x572} on Xiaomi 17 Pro, {@code 976x596} on Xiaomi
     * 17 Pro Max / 18 Pro) so custom secondary-display densities ({@code wm density <dpi> -d 1})
     * never shrink, stretch, or clip telemetry, vehicle showcase, or 4-slot quick-action capsules.
     */
    record RearPhysicalLayoutSpec(
            int displayWidthPx,
            int displayHeightPx,
            float pxPerRefDp,
            int cutoutLeftPx,
            int contentPanelWidthPx,
            int padStartPx,
            int padTopPx,
            int padEndPx,
            int padBottomPx,
            int innerWidthPx,
            int clockMarginEndPx,
            int clockSafeHeaderWidthPx,
            int titleHeightPx,
            int heroHeightPx,
            int heroMarginTopPx,
            int statusRowHeightPx,
            int statusRowMarginTopPx,
            int refreshBtnWidthPx,
            int refreshBtnHeightPx,
            int refreshBtnMarginStartPx,
            int refreshBtnPadHPx,
            int refreshBtnPadVPx,
            int refreshBgSidePx,
            int refreshIconSidePx,
            int subtitleMaxWidthPx,
            int carWidthPx,
            int carHeightPx,
            int carMarginBottomPx,
            int buttonRowHeightPx,
            int slotGapPx,
            int slotCornerRadiusPx,
            int slotIconSidePx,
            int slotDotSidePx,
            int slotDotMarginTopPx,
            int slotDotMarginEndPx,
            int aodCarWidthPx,
            int aodCarHeightPx,
            int aodTitleHeightPx,
            int aodTitleMarginTopPx,
            int aodHeroHeightPx,
            int aodHeroMarginTopPx,
            int aodSubtitleHeightPx,
            int aodSubtitleMarginTopPx) {

        String signature() {
            return displayWidthPx + "x" + displayHeightPx;
        }
    }

    /**
     * Resolves the authoritative physical pixel dimensions of Xiaomi's secondary rear display,
     * strictly prioritizing hardware {@code Display.Mode} physical pixels over deprecated
     * {@code Display.getRealMetrics} (which on HyperOS Application contexts can leak the primary
     * 1220x2656 front-display metrics and blow up RemoteViews fonts/buttons by 2.05x).
     */
    static int[] resolveAuthoritativeRearDisplayDimensionsPx(
            int modeWidthPx,
            int modeHeightPx,
            int fallbackMetricsWidthPx,
            int fallbackMetricsHeightPx) {
        return resolveAuthoritativeRearDisplayDimensionsPx(
                modeWidthPx,
                modeHeightPx,
                fallbackMetricsWidthPx,
                fallbackMetricsHeightPx,
                RearDeviceLensProfile.XIAOMI_17_PRO);
    }

    static int[] resolveAuthoritativeRearDisplayDimensionsPx(
            int modeWidthPx,
            int modeHeightPx,
            int fallbackMetricsWidthPx,
            int fallbackMetricsHeightPx,
            RearDeviceLensProfile fallbackProfile) {
        int modeMax = Math.max(modeWidthPx, modeHeightPx);
        int modeMin = Math.min(modeWidthPx, modeHeightPx);
        if (modeWidthPx > 0 && modeHeightPx > 0 && modeMax <= 1440 && modeMin <= 900) {
            return new int[]{modeMax, modeMin};
        }
        int fbMax = Math.max(fallbackMetricsWidthPx, fallbackMetricsHeightPx);
        int fbMin = Math.min(fallbackMetricsWidthPx, fallbackMetricsHeightPx);
        if (fallbackMetricsWidthPx > 0 && fallbackMetricsHeightPx > 0 && fbMax <= 1440 && fbMin <= 900) {
            return new int[]{fbMax, fbMin};
        }
        RearDeviceLensProfile safeProfile = fallbackProfile == null
                ? RearDeviceLensProfile.XIAOMI_17_PRO
                : fallbackProfile;
        return new int[]{safeProfile.nativeWidthPx, safeProfile.nativeHeightPx};
    }

    static RearPhysicalLayoutSpec resolveRearPhysicalLayout(int rawDisplayWidthPx, int rawDisplayHeightPx) {
        int rawMax = Math.max(rawDisplayWidthPx, rawDisplayHeightPx);
        int rawMin = Math.min(rawDisplayWidthPx, rawDisplayHeightPx);
        boolean validCompact = rawDisplayWidthPx > 0
                && rawDisplayHeightPx > 0
                && rawMax <= 1440
                && rawMin <= 900;
        int w = validCompact
                ? clampInt(rawMax, 480, 1120)
                : DEFAULT_REAR_WIDTH_PX;
        int h = validCompact
                ? clampInt(rawMin, 300, 720)
                : DEFAULT_REAR_HEIGHT_PX;
        if (w < h) {
            int tmp = w;
            w = h;
            h = tmp;
        }

        float scale = h / REAR_TOTAL_HEIGHT_DP;
        int cutoutLeftPx = Math.round(w * (CONTENT_CUTOUT_WEIGHT_PERMILLE / (float) CONTENT_WEIGHT_SUM_PERMILLE));
        int contentPanelWidthPx = Math.max(180, w - cutoutLeftPx);

        int padStartPx = scaleRefDpToPx(8f, scale);
        int padTopPx = scaleRefDpToPx(8f, scale);
        int padEndPx = scaleRefDpToPx(8f, scale);
        int padBottomPx = scaleRefDpToPx(9f, scale);
        int innerWidthPx = Math.max(120, contentPanelWidthPx - padStartPx - padEndPx);

        int clockMarginEndPx = scaleRefDpToPx(56f, scale);
        int clockSafeHeaderWidthPx = Math.max(96, innerWidthPx - clockMarginEndPx);
        int titleHeightPx = scaleRefDpToPx(19f, scale);
        int heroHeightPx = scaleRefDpToPx(22f, scale);
        int heroMarginTopPx = scaleRefDpToPx(1f, scale);
        int statusRowHeightPx = scaleRefDpToPx(22f, scale);
        int statusRowMarginTopPx = scaleRefDpToPx(1f, scale);

        int refreshBtnWidthPx = scaleRefDpToPx(26f, scale);
        int refreshBtnHeightPx = scaleRefDpToPx(22f, scale);
        int refreshBtnMarginStartPx = scaleRefDpToPx(3f, scale);
        int refreshBtnPadHPx = scaleRefDpToPx(3f, scale);
        int refreshBtnPadVPx = scaleRefDpToPx(1f, scale);
        int refreshBgSidePx = scaleRefDpToPx(20f, scale);
        int refreshIconSidePx = scaleRefDpToPx(12f, scale);
        int subtitleMaxWidthPx = Math.max(80, innerWidthPx - refreshBtnWidthPx - refreshBtnMarginStartPx);

        int carWidthPx = Math.min(Math.round(innerWidthPx * 0.72f), scaleRefDpToPx(162f, scale));
        int carHeightPx = scaleRefDpToPx(82f, scale);
        int carMarginBottomPx = scaleRefDpToPx(4f, scale);

        int buttonRowHeightPx = scaleRefDpToPx(42f, scale);
        int slotGapPx = scaleRefDpToPx(6f, scale);
        int slotCornerRadiusPx = scaleRefDpToPx(15f, scale);
        int slotIconSidePx = scaleRefDpToPx(22f, scale);
        int slotDotSidePx = Math.max(6, Math.round(4.5f * scale));
        int slotDotMarginTopPx = Math.round(5.5f * scale);
        int slotDotMarginEndPx = Math.round(6.5f * scale);

        int aodCarWidthPx = Math.min(Math.round(innerWidthPx * 0.74f), scaleRefDpToPx(160f, scale));
        int aodCarHeightPx = scaleRefDpToPx(84f, scale);
        int aodTitleHeightPx = scaleRefDpToPx(17f, scale);
        int aodTitleMarginTopPx = scaleRefDpToPx(4f, scale);
        int aodHeroHeightPx = scaleRefDpToPx(23f, scale);
        int aodHeroMarginTopPx = scaleRefDpToPx(2f, scale);
        int aodSubtitleHeightPx = scaleRefDpToPx(16f, scale);
        int aodSubtitleMarginTopPx = scaleRefDpToPx(2f, scale);

        return new RearPhysicalLayoutSpec(
                w,
                h,
                scale,
                cutoutLeftPx,
                contentPanelWidthPx,
                padStartPx,
                padTopPx,
                padEndPx,
                padBottomPx,
                innerWidthPx,
                clockMarginEndPx,
                clockSafeHeaderWidthPx,
                titleHeightPx,
                heroHeightPx,
                heroMarginTopPx,
                statusRowHeightPx,
                statusRowMarginTopPx,
                refreshBtnWidthPx,
                refreshBtnHeightPx,
                refreshBtnMarginStartPx,
                refreshBtnPadHPx,
                refreshBtnPadVPx,
                refreshBgSidePx,
                refreshIconSidePx,
                subtitleMaxWidthPx,
                carWidthPx,
                carHeightPx,
                carMarginBottomPx,
                buttonRowHeightPx,
                slotGapPx,
                slotCornerRadiusPx,
                slotIconSidePx,
                slotDotSidePx,
                slotDotMarginTopPx,
                slotDotMarginEndPx,
                aodCarWidthPx,
                aodCarHeightPx,
                aodTitleHeightPx,
                aodTitleMarginTopPx,
                aodHeroHeightPx,
                aodHeroMarginTopPx,
                aodSubtitleHeightPx,
                aodSubtitleMarginTopPx);
    }

    private static int scaleRefDpToPx(float refDp, float pxPerRefDp) {
        return Math.max(1, Math.round(refDp * pxPerRefDp));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    static float measureTextEmUnits(String text) {
        if (text == null || text.isEmpty()) return 0f;
        float emUnits = 0f;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == '·' || c == '.') {
                emUnits += 0.34f;
            } else if (c <= 0x7F) {
                emUnits += 0.58f;
            } else {
                emUnits += 1.00f;
            }
        }
        return emUnits;
    }

    /**
     * Deterministically selects an explicit {@code sp} text size that keeps single-energy and
     * dual-energy PHEV hero lines (e.g. {@code 168 km · 电95% 油8%}) 100% untruncated inside the
     * ~145dp clock-safe header width on compact 904x572 (Xiaomi 17 Pro) rear displays.
     */
    static float recommendRearHeroTextSizeSp(String heroLine) {
        if (heroLine == null || heroLine.isEmpty()) return 16.5f;
        float emUnits = measureTextEmUnits(heroLine);
        float maxSafeWidthDp = 136f;
        float fitted = emUnits <= 0.1f ? 16.5f : (maxSafeWidthDp / emUnits);
        float stepped = Math.round(fitted * 2f) * 0.5f;
        return clampFloat(stepped, 11.5f, 16.5f);
    }

    static float recommendRearTitleTextSizePx(String title, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        return fitPhysicalTextSizePx(title, safe.clockSafeHeaderWidthPx(), 9.5f, 11.5f, safe.pxPerRefDp());
    }

    static float recommendRearHeroTextSizePx(String heroLine, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        float refSp = recommendRearHeroTextSizeSp(heroLine);
        return Math.round(refSp * safe.pxPerRefDp() * 2f) * 0.5f;
    }

    static float recommendRearSubtitleTextSizePx(String subtitleLine, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        return fitPhysicalTextSizePx(subtitleLine, safe.subtitleMaxWidthPx(), 8.8f, 10.5f, safe.pxPerRefDp());
    }

    static float recommendRearAodTitleTextSizePx(String title, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        return fitPhysicalTextSizePx(title, safe.innerWidthPx(), 9.5f, 12.0f, safe.pxPerRefDp());
    }

    static float recommendRearAodHeroTextSizePx(String heroLine, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        return fitPhysicalTextSizePx(heroLine, safe.innerWidthPx(), 11.0f, 17.0f, safe.pxPerRefDp());
    }

    static float recommendRearAodSubtitleTextSizePx(String subtitleLine, RearPhysicalLayoutSpec spec) {
        RearPhysicalLayoutSpec safe = spec == null
                ? resolveRearPhysicalLayout(DEFAULT_REAR_WIDTH_PX, DEFAULT_REAR_HEIGHT_PX)
                : spec;
        return fitPhysicalTextSizePx(subtitleLine, safe.innerWidthPx(), 9.0f, 11.0f, safe.pxPerRefDp());
    }

    private static float fitPhysicalTextSizePx(
            String text,
            int availWidthPx,
            float minRefSp,
            float maxRefSp,
            float pxPerRefDp) {
        float minPx = minRefSp * pxPerRefDp;
        float maxPx = maxRefSp * pxPerRefDp;
        float emUnits = measureTextEmUnits(text);
        if (emUnits <= 0.1f) {
            return Math.round(maxPx * 2f) * 0.5f;
        }
        float safeAvailPx = availWidthPx * 0.90f;
        float fittedPx = clampFloat(safeAvailPx / emUnits, minPx, maxPx);
        return Math.round(fittedPx * 2f) * 0.5f;
    }

    static String formatRearSubtitle(
            PhoneCockpitCard.Model model,
            String transientFeedback,
            String armedConfirmLabel) {
        return formatRearSubtitle(model, null, transientFeedback, armedConfirmLabel);
    }

    static String formatRearSubtitle(
            PhoneCockpitCard.Model model,
            VehicleStatus rawStatus,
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
        if (motion.isEmpty() && model.tiles() != null) {
            for (PhoneCockpitCard.TileModel tile : model.tiles()) {
                if (tile != null && (tile.slotAction() == CarAction.LOCK || tile.iconAction() == CarAction.LOCK)) {
                    String sub = tile.subtitle() == null ? "" : tile.subtitle().trim();
                    if ("已上锁".equals(sub) || "当前未锁".equals(sub) || "未上锁".equals(sub)) {
                        motion = "当前未锁".equals(sub) ? "未上锁" : sub;
                        break;
                    }
                }
            }
        }
        String updated = PhoneCockpitCard.compactCapsuleTimeText(model.updatedText());
        boolean twoWheel = model.vehicleType() != null && model.vehicleType().isTwoWheel();
        Integer elecKm = (!twoWheel && rawStatus != null) ? rawStatus.electricKm() : null;
        Integer fuelKm = (!twoWheel && rawStatus != null) ? rawStatus.fuelKm() : null;
        if (elecKm != null && fuelKm != null && elecKm >= 0 && fuelKm >= 0) {
            String dualRange = "电" + elecKm + "km · 油" + fuelKm + "km";
            if (!motion.isEmpty()) {
                return dualRange + " · " + motion;
            }
            if (!updated.isEmpty() && !"刷新车况".equals(updated)) {
                return dualRange + " · " + updated;
            }
            return dualRange;
        }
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
        if (isRefreshTile(tile) || isSwitchVehicleTile(tile)) {
            return tile.ready() ? SlotVisualState.READY_IDLE : SlotVisualState.DISABLED;
        }
        if (waitingSecondTap) return SlotVisualState.CONFIRM_WAIT;
        if (!armed || !tile.ready()) return SlotVisualState.DISABLED;
        if (tile.active()) return SlotVisualState.ACTIVE;
        return SlotVisualState.READY_IDLE;
    }

    static boolean shouldShowSlotBackgroundLayer(
            SlotVisualState layerState,
            SlotVisualState activeState,
            boolean showButtonBackground) {
        return showButtonBackground && layerState != null && layerState == activeState;
    }

    static String formatSlotButtonText(PhoneCockpitCard.TileModel tile, boolean waitingSecondTap) {
        if (tile == null) return "--";
        if (isRefreshTile(tile)) {
            return REFRESH_SHORT_LABEL;
        }
        if (isSwitchVehicleTile(tile)) {
            return SWITCH_VEHICLE_SHORT_LABEL;
        }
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

    static String formatSlotAssignmentTitle(PhoneCockpitCard.TileModel tile) {
        if (tile == null) return "未设";
        if (isRefreshTile(tile)) {
            return REFRESH_SHORT_LABEL;
        }
        if (isSwitchVehicleTile(tile)) {
            return SWITCH_VEHICLE_SHORT_LABEL;
        }
        if (tile.slotAction() == CarAction.LOCK && tile.iconAction() == CarAction.LOCK) {
            return "车锁";
        }
        return compactActionLabel(tile.label());
    }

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
            String lensRingsKey,
            boolean urgentInteractiveState) {

        CardSnapshotKey(
                String vehicleScope,
                String title,
                String heroLine,
                String subtitleLine,
                String slotsSignature,
                String carBitmapKey,
                BackgroundStyle bgStyle,
                boolean urgentInteractiveState) {
            this(
                    vehicleScope,
                    title,
                    heroLine,
                    subtitleLine,
                    slotsSignature,
                    carBitmapKey,
                    bgStyle,
                    "",
                    urgentInteractiveState);
        }

        boolean hasSameVisualContent(CardSnapshotKey other) {
            if (other == null) return false;
            return hasSameSubstantiveTelemetry(other)
                    && Objects.equals(subtitleLine, other.subtitleLine);
        }

        boolean hasSameSubstantiveTelemetry(CardSnapshotKey other) {
            if (other == null) return false;
            return Objects.equals(vehicleScope, other.vehicleScope)
                    && Objects.equals(title, other.title)
                    && Objects.equals(heroLine, other.heroLine)
                    && Objects.equals(slotsSignature, other.slotsSignature)
                    && Objects.equals(carBitmapKey, other.carBitmapKey)
                    && bgStyle == other.bgStyle
                    && Objects.equals(lensRingsKey, other.lensRingsKey);
        }

        static boolean shouldRepost(
                CardSnapshotKey previous,
                CardSnapshotKey next,
                boolean rearDisplayActive) {
            return shouldRepost(previous, next, rearDisplayActive, false);
        }

        static boolean shouldRepost(
                CardSnapshotKey previous,
                CardSnapshotKey next,
                boolean rearDisplayActive,
                boolean deviceLocked) {
            if (next == null) return false;
            if (previous == null) return true;
            if (previous.hasSameVisualContent(next)) return false;
            if (next.urgentInteractiveState() || previous.urgentInteractiveState()) {
                return true;
            }
            if (!previous.hasSameSubstantiveTelemetry(next)) {
                return true;
            }
            if (deviceLocked) {
                // Suppress passive timestamp-only notification updates while Keyguard is locked so
                // HyperOS subscreencenter does not pop up its 20s full-screen app-icon toast banner.
                return false;
            }
            return rearDisplayActive;
        }
    }
}
