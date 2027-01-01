package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Persists and compiles user-customizable wearable dial preferences:
 * <ul>
 *   <li>Global wearable typography scale ({@link TextScale}: {@code S / M / L}) and monotonic revision;</li>
 *   <li>Per-brand ({@code brand.id}) visual &amp; metric settings ({@link CarMode}, {@link HeroMetric},
 *       energy breakdown bars, vehicle title visibility, minimal status footer);</li>
 *   <li>Circular watchface outer-ring battery/fuel gauge ({@link RingStyle}: {@code none | arc_270 | dual_split | ticks_360},
 *       {@link RingMetric}, {@link RoundLayout});</li>
 *   <li>Square watchface G2 squircle halo / dual rail &amp; Bento / HUD layouts ({@link SquareStyle}, {@link SquareLayout});</li>
 *   <li>Smart band (narrow-rect Pro &amp; pill capsule) edge rails / crown arc / liquid pillar &amp; car crop view
 *       ({@link BandStyle}, {@link BandCarView});</li>
 *   <li>Per-brand control slot ordering, visibility ({@code 1..5} slots), and custom short labels
 *       ({@code 1..4} Unicode code points).</li>
 * </ul>
 *
 * <p>Architecture Redline: {@link #applyToWireReply} operates strictly on the outgoing wire JSON
 * copy in {@code GarageApp.wireState()} and NEVER mutates {@code GalaxyWidgets.carImage()} or raw
 * widget readings used by Bluetooth key signature checks.
 */
final class WearDialConfig {
    static final String FEATURE = "dial_v1";
    static final int MAX_CUSTOM_LABEL_CODE_POINTS = 4;
    static final int MAX_HOME_SLOTS = 5;
    static final int DEFAULT_HOME_SLOTS = 4;
    static final int LOW_ELECTRIC_PERCENT_THRESHOLD = 20;
    static final int LOW_FUEL_PERCENT_THRESHOLD = 15;
    static final int LOW_COMBINED_RANGE_KM_THRESHOLD = 80;
    static final int LOW_TWO_WHEEL_RANGE_KM_THRESHOLD = 15;

    static final String PREF_SCALE_KEY = "wear.dial.scale.v1";
    static final String PREF_REV_KEY = "wear.dial.rev.v1";
    static final String PREF_BEZEL_OVERRIDE_KEY = "wear.dial.bezel.v1";
    static final String PREF_BRAND_PREFIX = "wear.dial.brand.v1.";

    private static final Pattern LYNK_PLACEHOLDER_LABEL = Pattern.compile(
            "^(?:功能[1-4]|槽位\\s*[1-4](?:[（(].*[)）])?|(?:kjck|ccqk)(?:[（(].*[)）])?|待验证|待识别|待标记)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALERT_MOTION_PATTERN = Pattern.compile(
            "未驻车|未停车|未关|未闭|未锁|开启|打开|已开|充电|充满|快充|慢充|超充|补能|已插枪|行驶|驾驶|移动|异常|故障|告警|警告");
    private static final Pattern CHARGING_ACTIVE_PATTERN = Pattern.compile(
            "充电中|快充|慢充|超充|正在充电|补能中|充电|已插枪");
    private static final List<CarAction> DEFAULT_BUILTIN_CANDIDATES = List.of(
            CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK);
    private static final List<CarAction> LYNK_CANDIDATES = List.of(
            CarAction.LYNK_UNLOCK, CarAction.LYNK_WINDOW, CarAction.LYNK_KJCK, CarAction.LYNK_CCQK);
    private static final List<CarAction> OWNER_BUTTON_CANDIDATES = List.of(
            CarAction.LOCK, CarAction.CLIMATE, CarAction.TRUNK,
            CarAction.FIND, CarAction.WINDOW_TOGGLE, CarAction.SENTRY);

    enum CarMode {
        AUTO("auto", "显示车图（官方卡片）"),
        OFF("off", "关闭车图（大字仪表）"),
        CUSTOM("custom", "自定义车图");

        final String id;
        final String label;

        CarMode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        boolean disablesCarImage() {
            return this == OFF;
        }

        boolean isCustomOverride() {
            return this == CUSTOM;
        }

        static CarMode fromId(String raw) {
            if (raw == null) return AUTO;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (CarMode item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return AUTO;
        }
    }

    enum TextScale {
        SMALL("S", "紧凑 S", 0.90f),
        MEDIUM("M", "标准 M", 1.00f),
        LARGE("L", "大字 L", 1.14f);

        final String id;
        final String label;
        final float factor;

        TextScale(String id, String label, float factor) {
            this.id = id;
            this.label = label;
            this.factor = factor;
        }

        static TextScale fromId(String raw) {
            if (raw == null) return MEDIUM;
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (TextScale item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return MEDIUM;
        }
    }

    enum HeroMetric {
        AUTO("auto", "自动（跟随车型默认）", "自动"),
        TOTAL_KM("total_km", "综合续航 (km)", "综合续航"),
        ELEC_KM("elec_km", "纯电续航 (km)", "纯电续航"),
        ELEC_PCT("elec_pct", "电量百分比 (%)", "电量%"),
        FUEL_KM("fuel_km", "燃油续航 (km)", "燃油续航");

        final String id;
        final String label;
        final String shortLabel;

        HeroMetric(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        static HeroMetric fromId(String raw) {
            if (raw == null) return AUTO;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (HeroMetric item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return AUTO;
        }
    }

    enum RingStyle {
        NONE("none", "关闭外圈", "无外圈"),
        ARC_270("arc_270", "270° 星环", "270°星环"),
        DUAL_SPLIT("dual_split", "左右双弧", "双能分弧"),
        TICKS_360("ticks_360", "360° 刻度", "360°刻度");

        final String id;
        final String label;
        final String shortLabel;

        RingStyle(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        boolean isEnabled() {
            return this != NONE;
        }

        static RingStyle fromId(String raw) {
            if (raw == null) return NONE;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (RingStyle item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return NONE;
        }
    }

    enum RingMetric {
        AUTO("auto", "自动匹配", "自动"),
        ELEC_PCT("elec_pct", "纯电电量 %", "纯电%"),
        FUEL_PCT("fuel_pct", "燃油油量 %", "油量%"),
        DUAL_ENERGY("dual_energy", "电 + 油双通道", "电+油");

        final String id;
        final String label;
        final String shortLabel;

        RingMetric(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        static RingMetric fromId(String raw) {
            if (raw == null) return AUTO;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (RingMetric item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return AUTO;
        }
    }

    enum RoundLayout {
        CLASSIC_STACK("classic_stack", "标准层叠", "标准"),
        COCKPIT_CARD("cockpit_card", "星环车图", "星环车图"),
        CHRONO_NUMERAL("chrono_numeral", "双能大字", "双能大字"),
        ORBITAL_DOCK("orbital_dock", "极简环岛", "极简环岛");

        final String id;
        final String label;
        final String shortLabel;

        RoundLayout(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        static RoundLayout fromId(String raw) {
            if (raw == null) return CLASSIC_STACK;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (RoundLayout item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return CLASSIC_STACK;
        }
    }

    enum SquareStyle {
        NONE("none", "关闭外框", "无方框"),
        SQUIRCLE_HALO("squircle_halo", "澎湃超椭圆环", "超椭圆环"),
        DUAL_RAIL("dual_rail", "左右双能侧轨", "双能侧轨");

        final String id;
        final String label;
        final String shortLabel;

        SquareStyle(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        boolean isEnabled() {
            return this != NONE;
        }

        static SquareStyle fromId(String raw) {
            if (raw == null) return NONE;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (SquareStyle item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return NONE;
        }
    }

    enum SquareLayout {
        CLASSIC("classic", "经典座舱", "经典方盘"),
        BENTO_2X2("bento_2x2", "2×2 毛玻璃方格", "毛玻璃方格"),
        HUD_DOCK("hud_dock", "全景车图 HUD", "全景HUD");

        final String id;
        final String label;
        final String shortLabel;

        SquareLayout(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        static SquareLayout fromId(String raw) {
            if (raw == null) return CLASSIC;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (SquareLayout item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return CLASSIC;
        }
    }

    enum BandStyle {
        NONE("none", "关闭光轨", "无光轨"),
        PERIMETER_RING("perimeter_ring", "贴边外圈环", "外圈环"),
        TWIN_RAIL("twin_rail", "双翼能量侧轨", "双翼侧轨"),
        CROWN_ARC("crown_arc", "上下天际弧", "天际弧"),
        SIDE_PILLAR("side_pillar", "胶囊液态立柱", "液态立柱");

        final String id;
        final String label;
        final String shortLabel;

        BandStyle(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        boolean isEnabled() {
            return this != NONE;
        }

        static BandStyle fromId(String raw) {
            if (raw == null) return NONE;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (BandStyle item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return NONE;
        }
    }

    enum BandCarView {
        STANDARD("standard", "标准整车", "标准整车"),
        HEADLIGHT_CROP("headlight_crop", "前脸大灯特写", "前脸特写"),
        TOPDOWN_AERO("topdown_aero", "极简轮廓舱", "极简轮廓");

        final String id;
        final String label;
        final String shortLabel;

        BandCarView(String id, String label, String shortLabel) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        static BandCarView fromId(String raw) {
            if (raw == null) return STANDARD;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (BandCarView item : values()) {
                if (item.id.equals(normalized)) return item;
            }
            return STANDARD;
        }
    }

    enum RingChannel {
        EV("ev"),
        FUEL("fuel"),
        DUAL("dual");

        final String id;

        RingChannel(String id) {
            this.id = id;
        }
    }

    enum RingState {
        NORMAL("normal"),
        CHARGING("charging"),
        LOW("low");

        final String id;

        RingState(String id) {
            this.id = id;
        }
    }

    record RingTelemetry(
            RingChannel channel,
            int primaryPct,
            int secondaryPct,
            RingState state,
            boolean primaryLow,
            boolean secondaryLow,
            boolean primaryEstimated,
            boolean secondaryEstimated) {
        RingTelemetry {
            channel = channel == null ? RingChannel.EV : channel;
            primaryPct = clampPercent(primaryPct);
            secondaryPct = secondaryPct < 0 ? -1 : clampPercent(secondaryPct);
            state = state == null ? RingState.NORMAL : state;
        }

        RingTelemetry(
                RingChannel channel,
                int primaryPct,
                int secondaryPct,
                RingState state,
                boolean primaryLow,
                boolean secondaryLow) {
            this(channel, primaryPct, secondaryPct, state, primaryLow, secondaryLow, false, false);
        }

        boolean hasSecondary() {
            return channel == RingChannel.DUAL && secondaryPct >= 0;
        }
    }

    enum PresetGroup {
        UNIVERSAL,
        ROUND,
        SQUARE,
        RECT_BAND,
        CAPSULE_BAND
    }

    enum Preset {
        CLASSIC("classic", "经典图文", "显示车图 · 标准字号 · 完整能源条", PresetGroup.UNIVERSAL),
        BIG_NUMERAL("big_numeral", "大字无车图", "关闭车图省蓝牙 · 大字 L · 极简底栏", PresetGroup.UNIVERSAL),
        COMPACT_KEYS("compact_keys", "紧凑极简", "关闭车图 · 隐藏能源副条与车名", PresetGroup.UNIVERSAL),
        STAR_RING("star_ring", "星环座舱", "270° 电量外圈 · 居中车图 · 沉浸底栏", PresetGroup.ROUND),
        DUAL_ORBIT("dual_orbit", "双能分弧", "左电右油双外弧 · 综合续航 · 增程插混推荐", PresetGroup.ROUND),
        CHRONO_TICKS("chrono_ticks", "极简环岛", "360° 刻度外圈 · 无车图大字 · 首屏环岛圆钮", PresetGroup.ROUND),
        SQUIRCLE_BENTO("squircle_bento", "澎湃超椭圆", "G2 贴边外圈进度环 · 2×2 毛玻璃方格", PresetGroup.SQUARE),
        SQUARE_HUD("square_hud", "双轨全景舱", "左右电油双侧轨 · 全景车图 · 底部 HUD 坞", PresetGroup.SQUARE),
        PRO_PERIMETER_RING("pro_perimeter_ring", "外圈窄矩舱", "贴边圆角外圈进度 · 左电右油双C环抱 · 标准整车", PresetGroup.RECT_BAND),
        PRO_TWIN_RAIL("pro_twin_rail", "双轨窄矩舱", "双翼油电侧轨 · 标准整车 · 手环 Pro 推荐", PresetGroup.RECT_BAND),
        PRO_CROWN_AERO("pro_crown_aero", "天际窄矩舱", "上电下油天际双弧 · 极简轮廓舱", PresetGroup.RECT_BAND),
        PRO_PILLAR_HUD("pro_pillar_hud", "窄矩立柱舱", "窄矩双能液态柱 · 大字续航 · 无车图", PresetGroup.RECT_BAND),
        CAPSULE_PERIMETER_RING("capsule_perimeter_ring", "胶囊跑道舱", "贴边跑道外圈进度 · 前 58% 前脸大灯特写", PresetGroup.CAPSULE_BAND),
        CAPSULE_HEADLIGHT("capsule_headlight", "胶囊前脸舱", "上电下油天际双弧 · 前 58% 前脸大灯特写", PresetGroup.CAPSULE_BAND),
        CAPSULE_TWIN_RAIL("capsule_twin_rail", "胶囊双翼舱", "双翼油电侧轨 · 前 58% 前脸大灯特写", PresetGroup.CAPSULE_BAND),
        CAPSULE_PILLAR("capsule_pillar", "胶囊立柱舱", "胶囊双能液态柱 · 大字续航 · 无车图省传输", PresetGroup.CAPSULE_BAND);

        final String id;
        final String title;
        final String subtitle;
        final PresetGroup group;
        final boolean circularOuterRing;

        Preset(String id, String title, String subtitle, PresetGroup group) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.group = group;
            this.circularOuterRing = group == PresetGroup.ROUND;
        }

        static List<Preset> universalPresets() {
            return List.of(CLASSIC, BIG_NUMERAL, COMPACT_KEYS);
        }

        static List<Preset> circularOuterRingPresets() {
            return List.of(STAR_RING, DUAL_ORBIT, CHRONO_TICKS);
        }

        static List<Preset> squareWatchPresets() {
            return List.of(SQUIRCLE_BENTO, SQUARE_HUD);
        }

        static List<Preset> rectBandPresets() {
            return List.of(PRO_PERIMETER_RING, PRO_TWIN_RAIL, PRO_CROWN_AERO, PRO_PILLAR_HUD);
        }

        static List<Preset> capsuleBandPresets() {
            return List.of(CAPSULE_PERIMETER_RING, CAPSULE_HEADLIGHT, CAPSULE_TWIN_RAIL, CAPSULE_PILLAR);
        }

        static List<Preset> smartBandPresets() {
            return List.of(PRO_TWIN_RAIL, CAPSULE_HEADLIGHT, CAPSULE_PILLAR);
        }
    }

    record BrandProfile(
            CarMode carMode,
            HeroMetric heroMetric,
            boolean showEnergyBars,
            boolean showTitle,
            boolean minimalMeta,
            List<String> slotOrder,
            Set<String> hiddenActions,
            Map<String, String> customLabels,
            boolean showSettings,
            RingStyle ringStyle,
            RingMetric ringMetric,
            RoundLayout roundLayout,
            SquareStyle squareStyle,
            SquareLayout squareLayout,
            BandStyle rectStyle,
            BandCarView rectCarView,
            BandStyle capsuleStyle,
            BandCarView capsuleCarView) {

        static final BrandProfile DEFAULT = new BrandProfile(
                CarMode.AUTO,
                HeroMetric.AUTO,
                true,
                true,
                false,
                List.of(),
                Set.of(),
                Map.of(),
                true,
                RingStyle.NONE,
                RingMetric.AUTO,
                RoundLayout.CLASSIC_STACK,
                SquareStyle.NONE,
                SquareLayout.CLASSIC,
                BandStyle.NONE,
                BandCarView.STANDARD,
                BandStyle.NONE,
                BandCarView.STANDARD);

        BrandProfile(
                CarMode carMode,
                HeroMetric heroMetric,
                boolean showEnergyBars,
                boolean showTitle,
                boolean minimalMeta,
                List<String> slotOrder,
                Set<String> hiddenActions,
                Map<String, String> customLabels) {
            this(carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, true,
                    RingStyle.NONE, RingMetric.AUTO, RoundLayout.CLASSIC_STACK,
                    SquareStyle.NONE, SquareLayout.CLASSIC,
                    BandStyle.NONE, BandCarView.STANDARD, BandStyle.NONE, BandCarView.STANDARD);
        }

        BrandProfile(
                CarMode carMode,
                HeroMetric heroMetric,
                boolean showEnergyBars,
                boolean showTitle,
                boolean minimalMeta,
                List<String> slotOrder,
                Set<String> hiddenActions,
                Map<String, String> customLabels,
                boolean showSettings) {
            this(carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    RingStyle.NONE, RingMetric.AUTO, RoundLayout.CLASSIC_STACK,
                    SquareStyle.NONE, SquareLayout.CLASSIC,
                    BandStyle.NONE, BandCarView.STANDARD, BandStyle.NONE, BandCarView.STANDARD);
        }

        BrandProfile(
                CarMode carMode,
                HeroMetric heroMetric,
                boolean showEnergyBars,
                boolean showTitle,
                boolean minimalMeta,
                List<String> slotOrder,
                Set<String> hiddenActions,
                Map<String, String> customLabels,
                boolean showSettings,
                RingStyle ringStyle,
                RingMetric ringMetric,
                RoundLayout roundLayout) {
            this(carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, ringMetric, roundLayout,
                    SquareStyle.NONE, SquareLayout.CLASSIC,
                    BandStyle.NONE, BandCarView.STANDARD, BandStyle.NONE, BandCarView.STANDARD);
        }

        BrandProfile(
                CarMode carMode,
                HeroMetric heroMetric,
                boolean showEnergyBars,
                boolean showTitle,
                boolean minimalMeta,
                List<String> slotOrder,
                Set<String> hiddenActions,
                Map<String, String> customLabels,
                boolean showSettings,
                RingStyle ringStyle,
                RingMetric ringMetric,
                RoundLayout roundLayout,
                SquareStyle squareStyle,
                SquareLayout squareLayout,
                BandStyle bandStyle,
                BandCarView bandCarView) {
            this(carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, ringMetric, roundLayout,
                    squareStyle, squareLayout,
                    bandStyle, bandCarView, bandStyle, bandCarView);
        }

        BrandProfile {
            carMode = carMode == null ? CarMode.AUTO : carMode;
            heroMetric = heroMetric == null ? HeroMetric.AUTO : heroMetric;
            slotOrder = sanitizeActionList(slotOrder);
            hiddenActions = sanitizeActionSet(hiddenActions);
            customLabels = sanitizeCustomLabels(customLabels);
            ringStyle = ringStyle == null ? RingStyle.NONE : ringStyle;
            ringMetric = ringMetric == null ? RingMetric.AUTO : ringMetric;
            roundLayout = roundLayout == null ? RoundLayout.CLASSIC_STACK : roundLayout;
            squareStyle = squareStyle == null ? SquareStyle.NONE : squareStyle;
            squareLayout = squareLayout == null ? SquareLayout.CLASSIC : squareLayout;
            rectStyle = rectStyle == null ? BandStyle.NONE : rectStyle;
            rectCarView = rectCarView == null ? BandCarView.STANDARD : rectCarView;
            capsuleStyle = capsuleStyle == null ? BandStyle.NONE : capsuleStyle;
            capsuleCarView = capsuleCarView == null ? BandCarView.STANDARD : capsuleCarView;
        }

        BandStyle bandStyle() {
            return capsuleStyle != BandStyle.NONE ? capsuleStyle : rectStyle;
        }

        BandCarView bandCarView() {
            return capsuleCarView != BandCarView.STANDARD ? capsuleCarView : rectCarView;
        }

        BrandProfile withShowSettings(boolean nextShowSettings) {
            if (showSettings == nextShowSettings) return this;
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, nextShowSettings,
                    ringStyle, ringMetric, roundLayout,
                    squareStyle, squareLayout, rectStyle, rectCarView, capsuleStyle, capsuleCarView);
        }

        BrandProfile withOuterRing(RingStyle nextRing, RingMetric nextMetric, RoundLayout nextLayout) {
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    nextRing, nextMetric, nextLayout,
                    squareStyle, squareLayout, rectStyle, rectCarView, capsuleStyle, capsuleCarView);
        }

        BrandProfile withSquareDial(SquareStyle nextStyle, RingMetric nextMetric, SquareLayout nextLayout) {
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, nextMetric, roundLayout,
                    nextStyle, nextLayout, rectStyle, rectCarView, capsuleStyle, capsuleCarView);
        }

        BrandProfile withRectBandDial(BandStyle nextStyle, RingMetric nextMetric, BandCarView nextCarView) {
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, nextMetric, roundLayout,
                    squareStyle, squareLayout, nextStyle, nextCarView, capsuleStyle, capsuleCarView);
        }

        BrandProfile withCapsuleBandDial(BandStyle nextStyle, RingMetric nextMetric, BandCarView nextCarView) {
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, nextMetric, roundLayout,
                    squareStyle, squareLayout, rectStyle, rectCarView, nextStyle, nextCarView);
        }

        BrandProfile withBandDial(BandStyle nextStyle, RingMetric nextMetric, BandCarView nextCarView) {
            return new BrandProfile(
                    carMode, heroMetric, showEnergyBars, showTitle, minimalMeta,
                    slotOrder, hiddenActions, customLabels, showSettings,
                    ringStyle, nextMetric, roundLayout,
                    squareStyle, squareLayout, nextStyle, nextCarView, nextStyle, nextCarView);
        }

        boolean hasCircularCustomization() {
            return ringStyle != RingStyle.NONE
                    || ringMetric != RingMetric.AUTO
                    || roundLayout != RoundLayout.CLASSIC_STACK;
        }

        boolean hasSquareCustomization() {
            return squareStyle != SquareStyle.NONE
                    || squareLayout != SquareLayout.CLASSIC;
        }

        boolean hasRectBandCustomization() {
            return rectStyle != BandStyle.NONE
                    || rectCarView != BandCarView.STANDARD;
        }

        boolean hasCapsuleBandCustomization() {
            return capsuleStyle != BandStyle.NONE
                    || capsuleCarView != BandCarView.STANDARD;
        }

        boolean hasBandCustomization() {
            return hasRectBandCustomization() || hasCapsuleBandCustomization();
        }

        boolean hasHeadlightCropEnabled() {
            return rectCarView == BandCarView.HEADLIGHT_CROP
                    || capsuleCarView == BandCarView.HEADLIGHT_CROP;
        }

        boolean hasAnyPerimeterGaugeEnabled() {
            return ringStyle.isEnabled()
                    || squareStyle.isEnabled()
                    || rectStyle.isEnabled()
                    || capsuleStyle.isEnabled();
        }

        String diagnosticGaugeSummary() {
            if (!hasCircularCustomization() && !hasSquareCustomization() && !hasBandCustomization()) {
                return RingStyle.NONE.id;
            }
            if (!hasSquareCustomization() && !hasBandCustomization()) {
                return ringStyle.id;
            }
            List<String> parts = new ArrayList<>(4);
            if (ringStyle.isEnabled() || roundLayout != RoundLayout.CLASSIC_STACK) {
                parts.add(ringStyle.id);
            }
            if (hasSquareCustomization()) {
                parts.add("sq:" + squareStyle.id + "/" + squareLayout.id);
            }
            if (hasRectBandCustomization() && hasCapsuleBandCustomization()
                    && (rectStyle != capsuleStyle || rectCarView != capsuleCarView)) {
                parts.add("rect:" + rectStyle.id + "/" + rectCarView.id);
                parts.add("cap:" + capsuleStyle.id + "/" + capsuleCarView.id);
            } else if (hasBandCustomization()) {
                parts.add("bd:" + bandStyle().id + "/" + bandCarView().id);
            }
            return parts.isEmpty() ? ringStyle.id : String.join("+", parts);
        }

        boolean isDefault() {
            return carMode == CarMode.AUTO
                    && heroMetric == HeroMetric.AUTO
                    && showEnergyBars
                    && showTitle
                    && !minimalMeta
                    && showSettings
                    && !hasCircularCustomization()
                    && !hasSquareCustomization()
                    && !hasBandCustomization()
                    && slotOrder.isEmpty()
                    && hiddenActions.isEmpty()
                    && customLabels.isEmpty();
        }

        boolean hasSlotCustomization() {
            return !slotOrder.isEmpty() || !hiddenActions.isEmpty() || !customLabels.isEmpty();
        }

        JSONObject toJson() throws JSONException {
            JSONObject out = new JSONObject()
                    .put("car", carMode.id)
                    .put("hero", heroMetric.id)
                    .put("bars", showEnergyBars)
                    .put("title", showTitle)
                    .put("meta", minimalMeta ? "min" : "full")
                    .put("settings", showSettings);
            if (ringStyle != RingStyle.NONE) out.put("ring", ringStyle.id);
            if (ringMetric != RingMetric.AUTO) out.put("ringMetric", ringMetric.id);
            if (roundLayout != RoundLayout.CLASSIC_STACK) out.put("roundLayout", roundLayout.id);
            if (squareStyle != SquareStyle.NONE) out.put("sqStyle", squareStyle.id);
            if (squareLayout != SquareLayout.CLASSIC) out.put("sqLayout", squareLayout.id);
            if (hasBandCustomization()) {
                out.put("rectStyle", rectStyle.id);
                out.put("rectCar", rectCarView.id);
                out.put("capStyle", capsuleStyle.id);
                out.put("capCar", capsuleCarView.id);
                if (bandStyle() != BandStyle.NONE) out.put("bdStyle", bandStyle().id);
                if (bandCarView() != BandCarView.STANDARD) out.put("bdCar", bandCarView().id);
            }
            if (!slotOrder.isEmpty()) out.put("order", new JSONArray(slotOrder));
            if (!hiddenActions.isEmpty()) out.put("hidden", new JSONArray(hiddenActions));
            if (!customLabels.isEmpty()) {
                JSONObject labelsJson = new JSONObject();
                for (Map.Entry<String, String> entry : customLabels.entrySet()) {
                    labelsJson.put(entry.getKey(), entry.getValue());
                }
                out.put("labels", labelsJson);
            }
            return out;
        }

        static BrandProfile fromJson(String raw) {
            if (raw == null || raw.trim().isEmpty()) return DEFAULT;
            try {
                return fromJson(new JSONObject(raw));
            } catch (JSONException invalid) {
                return DEFAULT;
            }
        }

        static BrandProfile fromJson(JSONObject obj) {
            if (obj == null) return DEFAULT;
            CarMode car = CarMode.fromId(obj.optString("car", CarMode.AUTO.id));
            HeroMetric hero = HeroMetric.fromId(obj.optString("hero", HeroMetric.AUTO.id));
            boolean bars = obj.optBoolean("bars", true);
            boolean title = obj.optBoolean("title", true);
            boolean minimal = "min".equalsIgnoreCase(obj.optString("meta", "full"))
                    || obj.optBoolean("minimalMeta", false);
            boolean settings = obj.optBoolean("settings", true);
            RingStyle ring = RingStyle.fromId(obj.optString("ring", RingStyle.NONE.id));
            RingMetric ringMetric = RingMetric.fromId(obj.optString("ringMetric", RingMetric.AUTO.id));
            RoundLayout roundLayout = RoundLayout.fromId(obj.optString("roundLayout", RoundLayout.CLASSIC_STACK.id));
            SquareStyle squareStyle = SquareStyle.fromId(obj.optString("sqStyle", SquareStyle.NONE.id));
            SquareLayout squareLayout = SquareLayout.fromId(obj.optString("sqLayout", SquareLayout.CLASSIC.id));
            BandStyle legacyBandStyle = BandStyle.fromId(obj.optString("bdStyle", BandStyle.NONE.id));
            BandCarView legacyBandCar = BandCarView.fromId(obj.optString("bdCar", BandCarView.STANDARD.id));
            BandStyle rectStyle = obj.has("rectStyle")
                    ? BandStyle.fromId(obj.optString("rectStyle", BandStyle.NONE.id))
                    : legacyBandStyle;
            BandCarView rectCarView = obj.has("rectCar")
                    ? BandCarView.fromId(obj.optString("rectCar", BandCarView.STANDARD.id))
                    : legacyBandCar;
            BandStyle capsuleStyle = obj.has("capStyle")
                    ? BandStyle.fromId(obj.optString("capStyle", BandStyle.NONE.id))
                    : legacyBandStyle;
            BandCarView capsuleCarView = obj.has("capCar")
                    ? BandCarView.fromId(obj.optString("capCar", BandCarView.STANDARD.id))
                    : legacyBandCar;
            List<String> order = readJsonActionList(obj.optJSONArray("order"));
            Set<String> hidden = new LinkedHashSet<>(readJsonActionList(obj.optJSONArray("hidden")));
            Map<String, String> labels = new LinkedHashMap<>();
            JSONObject labelsObj = obj.optJSONObject("labels");
            if (labelsObj != null) {
                Iterator<String> keys = labelsObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    if (CarAction.fromId(key) == null) continue;
                    String cleaned = normalizeCustomLabel(labelsObj.optString(key, ""));
                    if (!cleaned.isEmpty()) labels.put(key, cleaned);
                }
            }
            return new BrandProfile(
                    car, hero, bars, title, minimal, order, hidden, labels, settings,
                    ring, ringMetric, roundLayout, squareStyle, squareLayout,
                    rectStyle, rectCarView, capsuleStyle, capsuleCarView);
        }
    }

    record Snapshot(TextScale textScale, long revision, BrandProfile brandProfile) {
        static final Snapshot DEFAULT = new Snapshot(TextScale.MEDIUM, 0L, BrandProfile.DEFAULT);

        Snapshot {
            textScale = textScale == null ? TextScale.MEDIUM : textScale;
            revision = Math.max(0L, revision);
            brandProfile = brandProfile == null ? BrandProfile.DEFAULT : brandProfile;
        }

        boolean isDefault() {
            return textScale == TextScale.MEDIUM && brandProfile.isDefault();
        }

        Snapshot applyPreset(Preset preset) {
            if (preset == null) return this;
            return switch (preset) {
                case CLASSIC -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, true, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.NONE, RingMetric.AUTO, RoundLayout.CLASSIC_STACK,
                                SquareStyle.NONE, SquareLayout.CLASSIC,
                                BandStyle.NONE, BandCarView.STANDARD));
                case BIG_NUMERAL -> new Snapshot(
                        TextScale.LARGE,
                        revision + 1,
                        new BrandProfile(CarMode.OFF, HeroMetric.AUTO, true, true, true,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.NONE, RingMetric.AUTO, RoundLayout.CLASSIC_STACK,
                                SquareStyle.NONE, SquareLayout.CLASSIC,
                                BandStyle.NONE, BandCarView.STANDARD));
                case COMPACT_KEYS -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.OFF, HeroMetric.AUTO, false, false, true,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.NONE, RingMetric.AUTO, RoundLayout.CLASSIC_STACK,
                                SquareStyle.NONE, SquareLayout.CLASSIC,
                                BandStyle.NONE, BandCarView.STANDARD));
                case STAR_RING -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.ARC_270, RingMetric.AUTO, RoundLayout.COCKPIT_CARD,
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case DUAL_ORBIT -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.DUAL_SPLIT, RingMetric.DUAL_ENERGY, RoundLayout.CHRONO_NUMERAL,
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case CHRONO_TICKS -> new Snapshot(
                        TextScale.LARGE,
                        revision + 1,
                        new BrandProfile(CarMode.OFF, HeroMetric.AUTO, false, false, true,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                RingStyle.TICKS_360, RingMetric.AUTO, RoundLayout.ORBITAL_DOCK,
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case SQUIRCLE_BENTO -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                SquareStyle.SQUIRCLE_HALO, SquareLayout.BENTO_2X2,
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case SQUARE_HUD -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.DUAL_ENERGY, brandProfile.roundLayout(),
                                SquareStyle.DUAL_RAIL, SquareLayout.HUD_DOCK,
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case PRO_PERIMETER_RING -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                BandStyle.PERIMETER_RING, BandCarView.STANDARD,
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case PRO_TWIN_RAIL -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                BandStyle.TWIN_RAIL, BandCarView.STANDARD,
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case PRO_CROWN_AERO -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                BandStyle.CROWN_ARC, BandCarView.TOPDOWN_AERO,
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case PRO_PILLAR_HUD -> new Snapshot(
                        TextScale.LARGE,
                        revision + 1,
                        new BrandProfile(CarMode.OFF, HeroMetric.AUTO, false, false, true,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                BandStyle.SIDE_PILLAR, BandCarView.STANDARD,
                                brandProfile.capsuleStyle(), brandProfile.capsuleCarView()));
                case CAPSULE_PERIMETER_RING -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                BandStyle.PERIMETER_RING, BandCarView.HEADLIGHT_CROP));
                case CAPSULE_HEADLIGHT -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                BandStyle.CROWN_ARC, BandCarView.HEADLIGHT_CROP));
                case CAPSULE_TWIN_RAIL -> new Snapshot(
                        TextScale.MEDIUM,
                        revision + 1,
                        new BrandProfile(CarMode.AUTO, HeroMetric.AUTO, false, true, false,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                BandStyle.TWIN_RAIL, BandCarView.HEADLIGHT_CROP));
                case CAPSULE_PILLAR -> new Snapshot(
                        TextScale.LARGE,
                        revision + 1,
                        new BrandProfile(CarMode.OFF, HeroMetric.AUTO, false, false, true,
                                brandProfile.slotOrder(), brandProfile.hiddenActions(), brandProfile.customLabels(),
                                brandProfile.showSettings(),
                                brandProfile.ringStyle(), RingMetric.AUTO, brandProfile.roundLayout(),
                                brandProfile.squareStyle(), brandProfile.squareLayout(),
                                brandProfile.rectStyle(), brandProfile.rectCarView(),
                                BandStyle.SIDE_PILLAR, BandCarView.STANDARD));
            };
        }

        String buttonSummaryLabel() {
            if (isDefault()) return "自定义穿戴表盘 · 默认";
            List<String> tags = new ArrayList<>(5);
            if (brandProfile.ringStyle().isEnabled()) tags.add(brandProfile.ringStyle().shortLabel);
            else if (brandProfile.roundLayout() != RoundLayout.CLASSIC_STACK) tags.add(brandProfile.roundLayout().shortLabel);
            if (brandProfile.squareStyle().isEnabled()) tags.add(brandProfile.squareStyle().shortLabel);
            else if (brandProfile.squareLayout() != SquareLayout.CLASSIC) tags.add(brandProfile.squareLayout().shortLabel);
            if (brandProfile.rectStyle().isEnabled()) tags.add(brandProfile.rectStyle().shortLabel);
            if (brandProfile.capsuleStyle().isEnabled()
                    && brandProfile.capsuleStyle() != brandProfile.rectStyle()) {
                tags.add(brandProfile.capsuleStyle().shortLabel);
            }
            if (brandProfile.bandCarView() != BandCarView.STANDARD && tags.size() < 3) {
                tags.add(brandProfile.bandCarView().shortLabel);
            }
            if (brandProfile.carMode().disablesCarImage()) tags.add("无车图");
            else if (brandProfile.carMode() != CarMode.AUTO) tags.add(brandProfile.carMode().label);
            if (textScale != TextScale.MEDIUM) tags.add(textScale.label);
            if (brandProfile.heroMetric() != HeroMetric.AUTO) tags.add(brandProfile.heroMetric().shortLabel);
            if (!brandProfile.showEnergyBars() && !brandProfile.hasAnyPerimeterGaugeEnabled()) tags.add("无副条");
            if (!brandProfile.showTitle()) tags.add("隐藏车名");
            if (!brandProfile.showSettings()) tags.add("隐藏设置");
            if (brandProfile.hasSlotCustomization() && tags.size() < 3) tags.add("按键已定制");
            if (tags.isEmpty()) tags.add("已定制");
            int limit = Math.min(3, tags.size());
            return "自定义穿戴表盘 · " + String.join(" · ", tags.subList(0, limit));
        }

        JSONObject toDialJson(JSONObject rawVehicle, int maxSlots) throws JSONException {
            return toDialJson(rawVehicle, maxSlots, VehicleType.CAR);
        }

        JSONObject toDialJson(JSONObject rawVehicle, int maxSlots, VehicleType vehicleType) throws JSONException {
            return toDialJson(
                    rawVehicle,
                    maxSlots,
                    vehicleType,
                    WearDeviceClassifier.ScreenFormFactor.UNKNOWN,
                    WearDeviceClassifier.ScreenFormFactor.UNKNOWN,
                    "");
        }

        JSONObject toDialJson(
                JSONObject rawVehicle,
                int maxSlots,
                VehicleType vehicleType,
                WearDeviceClassifier.ScreenFormFactor bezelOverride,
                WearDeviceClassifier.ScreenFormFactor effectiveBezel,
                String reportedWireScreen) throws JSONException {
            JSONObject dial = new JSONObject()
                    .put("rev", revision)
                    .put("car", brandProfile.carMode().id)
                    .put("scale", textScale.id)
                    .put("hero", brandProfile.heroMetric().id)
                    .put("bars", brandProfile.showEnergyBars())
                    .put("title", brandProfile.showTitle())
                    .put("meta", brandProfile.minimalMeta() ? "min" : "full")
                    .put("settings", brandProfile.showSettings());
            if (maxSlots > DEFAULT_HOME_SLOTS) {
                dial.put("slots", Math.min(MAX_HOME_SLOTS, maxSlots));
            }
            if (rawVehicle != null && brandProfile.heroMetric() == HeroMetric.ELEC_PCT && brandProfile.showEnergyBars()) {
                Integer evKm = readNonNegativeInt(rawVehicle, "electricKm");
                if (evKm == null
                        && readNonNegativeInt(rawVehicle, "fuelKm") == null
                        && readValidPercent(rawVehicle, "fuelPercent") == null) {
                    evKm = readNonNegativeInt(rawVehicle, "totalKm");
                }
                if (evKm != null) dial.put("evKm", evKm);
            }
            if (brandProfile.hasCircularCustomization()) {
                dial.put("ring", brandProfile.ringStyle().id)
                        .put("ringMetric", brandProfile.ringMetric().id)
                        .put("roundLayout", brandProfile.roundLayout().id);
            } else if (brandProfile.ringMetric() != RingMetric.AUTO
                    && (brandProfile.hasSquareCustomization() || brandProfile.hasBandCustomization())) {
                dial.put("ringMetric", brandProfile.ringMetric().id);
            }
            if (brandProfile.squareStyle() != SquareStyle.NONE) {
                dial.put("sqStyle", brandProfile.squareStyle().id);
            }
            if (brandProfile.squareLayout() != SquareLayout.CLASSIC) {
                dial.put("sqLayout", brandProfile.squareLayout().id);
            }
            if (bezelOverride != null && bezelOverride.isKnown()) {
                dial.put("bezel", bezelOverride.wireToken);
            }
            if (brandProfile.hasBandCustomization()) {
                dial.put("rectStyle", brandProfile.rectStyle().id)
                        .put("rectCar", brandProfile.rectCarView().id)
                        .put("capStyle", brandProfile.capsuleStyle().id)
                        .put("capCar", brandProfile.capsuleCarView().id);
                if (brandProfile.bandStyle() != BandStyle.NONE) {
                    dial.put("bdStyle", brandProfile.bandStyle().id);
                }
                if (brandProfile.bandCarView() != BandCarView.STANDARD) {
                    dial.put("bdCar", brandProfile.bandCarView().id);
                }
            }
            // Bridge squareStyle -> rectStyle for un-updated legacy Vela RPKs on REDMI Watch 5/6
            // (which reported hello.screen="rect" for 432x514 shortRect and ignored sqStyle on non-Lite).
            boolean legacyShortRectVela = effectiveBezel == WearDeviceClassifier.ScreenFormFactor.SQUARE
                    && reportedWireScreen != null
                    && "rect".equalsIgnoreCase(reportedWireScreen.trim());
            if (legacyShortRectVela
                    && brandProfile.squareStyle().isEnabled()
                    && !brandProfile.hasRectBandCustomization()) {
                BandStyle bridged = brandProfile.squareStyle() == SquareStyle.DUAL_RAIL
                        ? BandStyle.TWIN_RAIL
                        : BandStyle.PERIMETER_RING;
                dial.put("rectStyle", bridged.id)
                        .put("rectCar", BandCarView.STANDARD.id);
            }
            if (brandProfile.hasAnyPerimeterGaugeEnabled() && rawVehicle != null) {
                RingTelemetry ring = resolveRingTelemetry(rawVehicle, brandProfile, vehicleType);
                if (ring != null) {
                    dial.put("ringCh", ring.channel().id)
                            .put("ringPct", ring.primaryPct())
                            .put("ringState", ring.state().id);
                    if (ring.primaryLow()) dial.put("ringLow", true);
                    if (ring.primaryEstimated()) dial.put("ringEst", true);
                    if (ring.hasSecondary()) {
                        dial.put("ringSubPct", ring.secondaryPct());
                        if (ring.secondaryLow()) dial.put("ringSubLow", true);
                        if (ring.secondaryEstimated()) dial.put("ringSubEst", true);
                    }
                }
            }
            return dial;
        }
    }

    private final SharedPreferences prefs;

    WearDialConfig(SharedPreferences prefs) {
        this.prefs = Objects.requireNonNull(prefs, "prefs");
    }

    static String brandPrefKey(String brandId) {
        String safe = (brandId == null || brandId.trim().isEmpty()) ? "GALAXY" : brandId.trim();
        return PREF_BRAND_PREFIX + safe;
    }

    static boolean hasSavedBrandConfig(SharedPreferences prefs, String brandId) {
        if (prefs == null || brandId == null || brandId.isEmpty()) return false;
        String raw = prefs.getString(brandPrefKey(brandId), "");
        return raw != null && !raw.isEmpty() && !BrandProfile.fromJson(raw).isDefault();
    }

    Snapshot load(String brandId) {
        TextScale scale = TextScale.fromId(prefs.getString(PREF_SCALE_KEY, TextScale.MEDIUM.id));
        long rev = Math.max(0L, prefs.getLong(PREF_REV_KEY, 0L));
        BrandProfile profile = BrandProfile.fromJson(prefs.getString(brandPrefKey(brandId), ""));
        return new Snapshot(scale, rev, profile);
    }

    Snapshot save(String brandId, TextScale scale, BrandProfile profile) {
        return save(brandId, scale, profile, false);
    }

    Snapshot save(String brandId, TextScale scale, BrandProfile profile, boolean forceRevisionBump) {
        TextScale nextScale = scale == null ? TextScale.MEDIUM : scale;
        BrandProfile nextProfile = profile == null ? BrandProfile.DEFAULT : profile;
        Snapshot current = load(brandId);
        if (!forceRevisionBump && current.textScale() == nextScale && current.brandProfile().equals(nextProfile)) {
            return current;
        }
        long nextRev = current.revision() + 1L;
        SharedPreferences.Editor editor = prefs.edit()
                .putString(PREF_SCALE_KEY, nextScale.id)
                .putLong(PREF_REV_KEY, nextRev);
        String key = brandPrefKey(brandId);
        if (nextProfile.isDefault()) {
            editor.remove(key);
        } else {
            try {
                editor.putString(key, nextProfile.toJson().toString());
            } catch (JSONException unexpected) {
                throw new IllegalStateException("Unable to serialize WearDialConfig", unexpected);
            }
        }
        editor.apply();
        return new Snapshot(nextScale, nextRev, nextProfile);
    }

    WearDeviceClassifier.ScreenFormFactor loadBezelOverride() {
        return WearDeviceClassifier.ScreenFormFactor.fromWireToken(
                prefs.getString(PREF_BEZEL_OVERRIDE_KEY, ""));
    }

    boolean saveBezelOverride(WearDeviceClassifier.ScreenFormFactor override) {
        WearDeviceClassifier.ScreenFormFactor next =
                (override == null || !override.isKnown())
                        ? WearDeviceClassifier.ScreenFormFactor.UNKNOWN
                        : override;
        WearDeviceClassifier.ScreenFormFactor current = loadBezelOverride();
        if (current == next) {
            return false;
        }
        SharedPreferences.Editor editor = prefs.edit();
        if (!next.isKnown()) {
            editor.remove(PREF_BEZEL_OVERRIDE_KEY);
        } else {
            editor.putString(PREF_BEZEL_OVERRIDE_KEY, next.wireToken);
        }
        editor.apply();
        return true;
    }

    Snapshot resetBrandAndGlobal(String brandId) {
        boolean clearedBezel = saveBezelOverride(WearDeviceClassifier.ScreenFormFactor.UNKNOWN);
        return save(brandId, TextScale.MEDIUM, BrandProfile.DEFAULT, clearedBezel);
    }

    Snapshot resetVehicleAndGlobal(String vehicleId, String brandId) {
        boolean clearedBezel = saveBezelOverride(WearDeviceClassifier.ScreenFormFactor.UNKNOWN);
        return saveForVehicle(vehicleId, brandId, TextScale.MEDIUM, BrandProfile.DEFAULT, clearedBezel);
    }

    Snapshot loadForVehicle(String vehicleId, String fallbackBrandId) {
        if (vehicleId != null && !vehicleId.trim().isEmpty()) {
            String vehKey = VehicleProfileStore.dialVehicleKey(vehicleId);
            if (prefs.contains(vehKey)) {
                TextScale scale = TextScale.fromId(prefs.getString(PREF_SCALE_KEY, TextScale.MEDIUM.id));
                long rev = Math.max(0L, prefs.getLong(PREF_REV_KEY, 0L));
                BrandProfile profile = BrandProfile.fromJson(prefs.getString(vehKey, ""));
                return new Snapshot(scale, rev, profile);
            }
            if (!CustomCarImageStore.allowsLegacyBrandFallback(vehicleId, fallbackBrandId)) {
                TextScale scale = TextScale.fromId(prefs.getString(PREF_SCALE_KEY, TextScale.MEDIUM.id));
                long rev = Math.max(0L, prefs.getLong(PREF_REV_KEY, 0L));
                return new Snapshot(scale, rev, BrandProfile.DEFAULT);
            }
        }
        return load(fallbackBrandId);
    }

    Snapshot saveForVehicle(String vehicleId, String brandId, TextScale scale, BrandProfile profile, boolean forceRevisionBump) {
        Snapshot saved = save(brandId, scale, profile, forceRevisionBump);
        if (vehicleId != null && !vehicleId.trim().isEmpty()) {
            String vehKey = VehicleProfileStore.dialVehicleKey(vehicleId);
            SharedPreferences.Editor editor = prefs.edit();
            try {
                editor.putString(vehKey, saved.brandProfile().toJson().toString());
            } catch (JSONException unexpected) {
                throw new IllegalStateException("Unable to serialize per-vehicle WearDialConfig", unexpected);
            }
            editor.apply();
        }
        return saved;
    }

    static boolean isReservedPlaceholderLabel(String raw) {
        if (raw == null) return true;
        String trimmed = raw.trim();
        return trimmed.isEmpty() || LYNK_PLACEHOLDER_LABEL.matcher(trimmed).matches();
    }

    static String normalizeCustomLabel(String raw) {
        if (raw == null) return "";
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isISOControl(cp)) {
                cleaned.appendCodePoint(cp);
            }
        }
        String trimmed = cleaned.toString().trim();
        if (isReservedPlaceholderLabel(trimmed)) {
            return "";
        }
        int count = trimmed.codePointCount(0, trimmed.length());
        if (count > MAX_CUSTOM_LABEL_CODE_POINTS) {
            trimmed = trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_CUSTOM_LABEL_CODE_POINTS)).trim();
        }
        if (isReservedPlaceholderLabel(trimmed)) {
            return "";
        }
        return trimmed;
    }

    static List<CarAction> candidateActions(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> liveControls,
            JSONArray cachedMapped,
            BrandProfile profile) {
        LinkedHashSet<CarAction> discovered = new LinkedHashSet<>();
        if (liveControls != null) {
            for (CarAction action : liveControls.keySet()) {
                if (action != null) discovered.add(action);
            }
        }
        if (cachedMapped != null) {
            for (int i = 0; i < cachedMapped.length(); i++) {
                CarAction action = CarAction.fromId(cachedMapped.optString(i, ""));
                if (action != null) discovered.add(action);
            }
        }
        if (brand != null && !brand.readOnly()) {
            if (brand == BrandConfig.LYNKCO) {
                if (discovered.isEmpty()) {
                    discovered.addAll(LYNK_CANDIDATES);
                }
            } else if (brand.ownerButtons != null) {
                for (CarAction candidate : OWNER_BUTTON_CANDIDATES) {
                    if (brand.ownerButtons.hasAction(candidate)) discovered.add(candidate);
                }
            } else if (brand.controls != null) {
                discovered.addAll(brand.controls.actionLabels().keySet());
            } else if (!brand.external() && discovered.isEmpty()) {
                discovered.addAll(DEFAULT_BUILTIN_CANDIDATES);
            }
        }
        if (discovered.isEmpty()) return List.of();
        LinkedHashSet<CarAction> ordered = new LinkedHashSet<>();
        if (profile != null) {
            for (String id : profile.slotOrder()) {
                CarAction action = CarAction.fromId(id);
                if (action != null && discovered.contains(action)) {
                    ordered.add(action);
                }
            }
        }
        ordered.addAll(discovered);
        if (brand != null && brand.isTwoWheel()) {
            ordered.removeIf(action -> !VehicleType.TWO_WHEEL.allowsAction(action));
        }
        return List.copyOf(ordered);
    }

    static List<CarAction> defaultCandidateActions(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> liveControls,
            JSONArray cachedMapped) {
        return candidateActions(brand, liveControls, cachedMapped, BrandProfile.DEFAULT);
    }

    static int maxAllowedSlots(String brandId, BrandProfile profile) {
        if ("JIYUE".equals(brandId)) return MAX_HOME_SLOTS;
        return profile != null && profile.hasSlotCustomization() ? MAX_HOME_SLOTS : DEFAULT_HOME_SLOTS;
    }

    static JSONObject applyToWireReply(
            BrandConfig brand,
            Snapshot snapshot,
            JSONObject response,
            boolean cardDisablesCarImage) throws JSONException {
        return applyToWireReply(brand, snapshot, response, cardDisablesCarImage, null, null);
    }

    static JSONObject applyToWireReply(
            BrandConfig brand,
            Snapshot snapshot,
            JSONObject response,
            boolean cardDisablesCarImage,
            CarImage.Packaged overrideCarImage) throws JSONException {
        return applyToWireReply(brand, snapshot, response, cardDisablesCarImage, overrideCarImage, null);
    }

    /**
     * Pure wire-state post-processor applied to outgoing wearable replies ({@code status}, {@code refresh},
     * {@code WearVehicleCache}, and {@code readOnly} paths).
     */
    static JSONObject applyToWireReply(
            BrandConfig brand,
            Snapshot snapshot,
            JSONObject response,
            boolean cardDisablesCarImage,
            CarImage.Packaged overrideCarImage,
            CarImage.Packaged headlightCropCarImage) throws JSONException {
        return applyToWireReply(
                brand,
                snapshot,
                response,
                cardDisablesCarImage,
                overrideCarImage,
                headlightCropCarImage,
                WearDeviceClassifier.ScreenFormFactor.UNKNOWN,
                WearDeviceClassifier.ScreenFormFactor.UNKNOWN,
                "");
    }

    static JSONObject applyToWireReply(
            BrandConfig brand,
            Snapshot snapshot,
            JSONObject response,
            boolean cardDisablesCarImage,
            CarImage.Packaged overrideCarImage,
            CarImage.Packaged headlightCropCarImage,
            WearDeviceClassifier.ScreenFormFactor bezelOverride,
            WearDeviceClassifier.ScreenFormFactor effectiveBezel,
            String reportedWireScreen) throws JSONException {
        if (response == null) return null;
        Snapshot active = snapshot == null ? Snapshot.DEFAULT : snapshot;
        BrandProfile profile = active.brandProfile();
        String brandId = brand != null ? brand.id : response.optString("brand", "GALAXY");
        boolean isLynk = (brand != null && brand == BrandConfig.LYNKCO) || "LYNKCO".equals(brandId);

        boolean twoWheel = brand != null && brand.isTwoWheel();
        VehicleType activeVehicleType = twoWheel ? VehicleType.TWO_WHEEL : VehicleType.CAR;
        JSONObject rawVehicle = response.optJSONObject("vehicle");
        if (twoWheel && rawVehicle != null && (rawVehicle.has("fuelKm") || rawVehicle.has("fuelPercent"))) {
            rawVehicle = WearJson.copy(rawVehicle);
            rawVehicle.remove("fuelKm");
            rawVehicle.remove("fuelPercent");
        }
        List<String> finalMapped = reorderAndFilterMapped(
                response.optJSONArray("mapped"), brandId, profile, activeVehicleType);
        int slotBudget = Math.max(maxAllowedSlots(brandId, profile), finalMapped.size());
        response.put("dial", active.toDialJson(
                rawVehicle, slotBudget, activeVehicleType, bezelOverride, effectiveBezel, reportedWireScreen));

        if (rawVehicle != null) {
            response.put("vehicle", compileVehicleJson(rawVehicle, profile));
        }

        if (profile.carMode().disablesCarImage()) {
            response.remove("carImageHash");
            response.remove("carImageChunks");
            response.remove("carCropHash");
            response.remove("carCropChunks");
            response.put("noCarImage", true);
        } else {
            if (overrideCarImage != null) {
                response.remove("noCarImage");
                response.put("carImageHash", overrideCarImage.hash())
                        .put("carImageChunks", overrideCarImage.chunks().size());
            } else if (cardDisablesCarImage && !response.has("carImageHash")) {
                response.put("noCarImage", true);
            }
            boolean suppressBandCropForSquare = bezelOverride == WearDeviceClassifier.ScreenFormFactor.SQUARE;
            if (profile.hasHeadlightCropEnabled()
                    && !suppressBandCropForSquare
                    && headlightCropCarImage != null
                    && response.has("carImageHash")) {
                response.put("carCropHash", headlightCropCarImage.hash())
                        .put("carCropChunks", headlightCropCarImage.chunks().size());
            } else {
                response.remove("carCropHash");
                response.remove("carCropChunks");
            }
        }

        if (response.has("mapped")) {
            response.put("mapped", new JSONArray(finalMapped));
            JSONArray rawAvailable = response.optJSONArray("available");
            if (rawAvailable != null) {
                Set<String> available = new LinkedHashSet<>();
                for (int i = 0; i < rawAvailable.length(); i++) {
                    available.add(rawAvailable.optString(i, ""));
                }
                JSONArray nextAvailable = new JSONArray();
                for (String id : finalMapped) {
                    if (available.contains(id)) nextAvailable.put(id);
                }
                response.put("available", nextAvailable);
            }

            JSONObject rawIcons = response.optJSONObject("actionIcons");
            if (rawIcons != null) {
                JSONObject filteredIcons = new JSONObject();
                for (String id : finalMapped) {
                    Object entry = rawIcons.opt(id);
                    if (entry != null) filteredIcons.put(id, entry);
                }
                if (filteredIcons.length() > 0) response.put("actionIcons", filteredIcons);
                else response.remove("actionIcons");
            }
        }

        JSONObject existingLabels = response.optJSONObject("controlLabels");
        JSONObject controlStates = response.optJSONObject("controlStates");
        JSONObject mergedLabels = existingLabels != null ? WearJson.copy(existingLabels) : new JSONObject();
        for (Map.Entry<String, String> custom : profile.customLabels().entrySet()) {
            String actionId = custom.getKey();
            String label = normalizeCustomLabel(custom.getValue());
            if (label.isEmpty()) continue;
            if (actionId.startsWith("lynk_")) {
                if (!isVerifiedLynkSlot(existingLabels, controlStates, actionId)) continue;
            }
            mergedLabels.put(actionId, label);
        }
        if (twoWheel) {
            for (String actionId : finalMapped) {
                CarAction act = CarAction.fromId(actionId);
                if (act == null) continue;
                String existing = mergedLabels.optString(actionId, "");
                String sanitized = VehicleType.TWO_WHEEL.sanitizeActionLabel(act, existing);
                if (!sanitized.isEmpty() && !sanitized.equals(existing)) {
                    mergedLabels.put(actionId, sanitized);
                }
            }
        }
        if (isLynk || mergedLabels.length() > 0) {
            response.put("controlLabels", mergedLabels);
        }
        return response;
    }

    static List<String> reorderAndFilterMapped(JSONArray rawMapped, String brandId, BrandProfile profile) {
        return reorderAndFilterMapped(rawMapped, brandId, profile, VehicleType.CAR);
    }

    static List<String> reorderAndFilterMapped(
            JSONArray rawMapped, String brandId, BrandProfile profile, VehicleType vehicleType) {
        if (rawMapped == null || rawMapped.length() == 0) return List.of();
        VehicleType activeType = vehicleType == null ? VehicleType.CAR : vehicleType;
        LinkedHashSet<String> present = new LinkedHashSet<>();
        for (int i = 0; i < rawMapped.length(); i++) {
            String id = rawMapped.optString(i, "");
            CarAction parsed = CarAction.fromId(id);
            if (parsed != null && activeType.allowsAction(parsed)) present.add(id);
        }
        if (present.isEmpty()) return List.of();

        BrandProfile active = profile == null ? BrandProfile.DEFAULT : profile;
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (String id : active.slotOrder()) {
            if (present.contains(id)) ordered.add(id);
        }
        ordered.addAll(present);

        List<String> visible = new ArrayList<>(ordered.size());
        for (String id : ordered) {
            if (!active.hiddenActions().contains(id)) {
                visible.add(id);
            }
        }
        // Safety guard: never collapse a non-empty widget mapping to 0 slots if everything was unchecked.
        if (visible.isEmpty()) {
            visible.add(ordered.iterator().next());
        }
        int limit = maxAllowedSlots(brandId, active);
        return visible.size() > limit ? List.copyOf(visible.subList(0, limit)) : List.copyOf(visible);
    }

    static Integer effectiveTotalKm(Integer totalKm, Integer electricKm, Integer fuelKm) {
        if (totalKm != null && totalKm >= 0) return totalKm;
        if (electricKm != null && electricKm >= 0 && fuelKm != null && fuelKm >= 0) {
            return electricKm + fuelKm;
        }
        return null;
    }

    /**
     * Pre-computes normalized perimeter gauge telemetry ({@code 0..100} primary/secondary arcs/rails +
     * charging / low-energy alert states) from {@code rawVehicle} BEFORE {@link #compileVehicleJson}
     * strips secondary energy fields when {@code showEnergyBars == false}.
     */
    static int estimateElectricGaugePercent(int electricKm, boolean twoWheel) {
        if (electricKm <= 0) return 0;
        float refSpan = twoWheel ? 100f : 500f;
        return Math.max(1, clampPercent(Math.round(electricKm * 100f / Math.max(electricKm, refSpan))));
    }

    static int estimateFuelGaugePercent(int fuelKm) {
        if (fuelKm <= 0) return 0;
        return Math.max(1, clampPercent(Math.round(fuelKm * 100f / Math.max(fuelKm, 800f))));
    }

    static RingTelemetry resolveRingTelemetry(
            JSONObject rawVehicle,
            BrandProfile profile,
            VehicleType vehicleType) {
        if (rawVehicle == null) return null;
        BrandProfile active = profile == null ? BrandProfile.DEFAULT : profile;
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();

        Integer totalKm = readNonNegativeInt(rawVehicle, "totalKm");
        Integer electricKm = readNonNegativeInt(rawVehicle, "electricKm");
        Integer fuelKm = twoWheel ? null : readNonNegativeInt(rawVehicle, "fuelKm");
        Integer electricPct = readValidPercent(rawVehicle, "electricPercent");
        Integer fuelPct = twoWheel ? null : readValidPercent(rawVehicle, "fuelPercent");
        boolean hasDedicatedFuel = fuelKm != null || fuelPct != null;

        // Honor single-channel pure-fuel normalization (86UA): when user chose FUEL_KM on a single-slot widget,
        // single-channel electricPercent / totalKm actually represent fuel telemetry.
        if (!twoWheel && active.heroMetric() == HeroMetric.FUEL_KM && !hasDedicatedFuel) {
            if (fuelKm == null) {
                fuelKm = totalKm != null ? totalKm : electricKm;
            }
            if (fuelPct == null && electricPct != null) {
                fuelPct = electricPct;
            }
            electricKm = null;
            electricPct = null;
        }

        // Fallback gauge estimation when an official widget exposes *Km without *Percent (e.g. Deepal fuelKm=620)
        if (electricPct == null && electricKm != null) {
            electricPct = estimateElectricGaugePercent(electricKm, twoWheel);
        }
        if (!twoWheel && fuelPct == null && fuelKm != null) {
            fuelPct = estimateFuelGaugePercent(fuelKm);
        }
        if (electricPct == null && fuelPct == null && totalKm != null) {
            boolean treatAsFuel = !twoWheel && (active.heroMetric() == HeroMetric.FUEL_KM
                    || active.ringMetric() == RingMetric.FUEL_PCT);
            float refSpan = twoWheel ? 100f : (treatAsFuel ? 800f : 500f);
            int estimated = clampPercent(Math.round(totalKm * 100f / Math.max(totalKm, refSpan)));
            if (treatAsFuel) fuelPct = estimated;
            else electricPct = estimated;
        }

        if (electricPct == null && fuelPct == null) {
            return null;
        }

        RingMetric wantedMetric = twoWheel && (active.ringMetric() == RingMetric.FUEL_PCT
                || active.ringMetric() == RingMetric.DUAL_ENERGY)
                ? RingMetric.AUTO
                : active.ringMetric();

        boolean stylePrefersDual = active.ringStyle() == RingStyle.DUAL_SPLIT
                || active.squareStyle().isEnabled()
                || active.rectStyle().isEnabled()
                || active.capsuleStyle().isEnabled();

        boolean explicitSingleMetric = wantedMetric == RingMetric.ELEC_PCT
                || wantedMetric == RingMetric.FUEL_PCT;
        boolean wantsDual = !twoWheel
                && !explicitSingleMetric
                && (stylePrefersDual || wantedMetric == RingMetric.DUAL_ENERGY)
                && electricPct != null
                && fuelPct != null;

        String motion = rawVehicle.optString("motion", "").trim();
        boolean charging = isChargingMotion(motion);
        Integer combinedKm = effectiveTotalKm(totalKm, electricKm, fuelKm);

        if (wantsDual) {
            boolean evLow = electricPct < LOW_ELECTRIC_PERCENT_THRESHOLD;
            boolean fuelLow = fuelPct < LOW_FUEL_PERCENT_THRESHOLD;
            boolean overallLow = !charging && ((evLow && fuelLow)
                    || (combinedKm != null && combinedKm < LOW_COMBINED_RANGE_KM_THRESHOLD));
            RingState state = charging ? RingState.CHARGING : (overallLow ? RingState.LOW : RingState.NORMAL);
            return tagEstimatedRingTelemetry(
                    new RingTelemetry(RingChannel.DUAL, electricPct, fuelPct, state, evLow, fuelLow),
                    rawVehicle, active, twoWheel);
        }

        boolean useFuel = !twoWheel
                && ((wantedMetric == RingMetric.FUEL_PCT && fuelPct != null)
                || (electricPct == null && fuelPct != null)
                || (wantedMetric == RingMetric.AUTO && active.heroMetric() == HeroMetric.FUEL_KM && fuelPct != null));

        if (useFuel) {
            boolean low = fuelPct < LOW_FUEL_PERCENT_THRESHOLD
                    || (fuelKm != null && electricKm == null && fuelKm < LOW_COMBINED_RANGE_KM_THRESHOLD);
            RingState state = charging ? RingState.CHARGING : (low ? RingState.LOW : RingState.NORMAL);
            return tagEstimatedRingTelemetry(
                    new RingTelemetry(RingChannel.FUEL, fuelPct, -1, state, low, false),
                    rawVehicle, active, twoWheel);
        }

        int resolvedEv = electricPct != null ? electricPct : fuelPct;
        int lowKmFloor = twoWheel ? LOW_TWO_WHEEL_RANGE_KM_THRESHOLD : 60;
        boolean evLow = resolvedEv < LOW_ELECTRIC_PERCENT_THRESHOLD
                || (fuelPct == null && electricKm != null && electricKm < lowKmFloor)
                || (fuelPct == null && electricKm == null && totalKm != null && totalKm < lowKmFloor);
        RingState state = charging ? RingState.CHARGING : (evLow ? RingState.LOW : RingState.NORMAL);
        return tagEstimatedRingTelemetry(
                new RingTelemetry(RingChannel.EV, resolvedEv, -1, state, evLow, false),
                rawVehicle, active, twoWheel);
    }

    private static RingTelemetry tagEstimatedRingTelemetry(
            RingTelemetry base,
            JSONObject rawVehicle,
            BrandProfile active,
            boolean twoWheel) {
        if (base == null || rawVehicle == null) return base;
        Integer exactEv = readValidPercent(rawVehicle, "electricPercent");
        Integer exactFuel = twoWheel ? null : readValidPercent(rawVehicle, "fuelPercent");
        Integer rawFuelKm = twoWheel ? null : readNonNegativeInt(rawVehicle, "fuelKm");
        boolean hasDedicatedFuel = rawFuelKm != null || exactFuel != null;
        if (!twoWheel && active.heroMetric() == HeroMetric.FUEL_KM && !hasDedicatedFuel) {
            if (exactFuel == null && exactEv != null) {
                exactFuel = exactEv;
            }
            exactEv = null;
        }
        boolean primaryEst;
        boolean secondaryEst = false;
        if (base.channel() == RingChannel.DUAL) {
            primaryEst = exactEv == null;
            secondaryEst = exactFuel == null;
        } else if (base.channel() == RingChannel.FUEL) {
            primaryEst = exactFuel == null;
        } else {
            boolean fellBackToExactFuel = exactEv == null
                    && readNonNegativeInt(rawVehicle, "electricKm") == null
                    && exactFuel != null;
            primaryEst = exactEv == null && !fellBackToExactFuel;
        }
        if (!primaryEst && !secondaryEst) return base;
        return new RingTelemetry(
                base.channel(),
                base.primaryPct(),
                base.secondaryPct(),
                base.state(),
                base.primaryLow(),
                base.secondaryLow(),
                primaryEst,
                secondaryEst);
    }

    static VehicleStatus normalizeStatusForHero(
            VehicleStatus status, HeroMetric heroMetric, VehicleType vehicleType) {
        if (status == null || vehicleType == VehicleType.TWO_WHEEL) {
            return status;
        }
        boolean hasDedicatedFuel = status.fuelKm() != null || status.fuelPercent() != null;
        if (heroMetric == HeroMetric.ELEC_PCT) {
            if (!hasDedicatedFuel
                    && status.electricKm() == null
                    && status.totalKm() != null
                    && status.electricPercent() != null) {
                return new VehicleStatus(
                        status.totalKm(),
                        status.totalKm(),
                        null,
                        status.electricPercent(),
                        null,
                        status.motion(),
                        status.updatedAt(),
                        status.updatedLabel());
            }
            return status;
        }
        if (heroMetric != HeroMetric.FUEL_KM || hasDedicatedFuel) {
            return status;
        }
        Integer resolvedTotalKm = status.totalKm() != null ? status.totalKm() : status.electricKm();
        Integer resolvedFuelPct = status.electricPercent();
        return new VehicleStatus(
                resolvedTotalKm,
                null,
                null,
                null,
                resolvedFuelPct,
                status.motion(),
                status.updatedAt(),
                status.updatedLabel());
    }

    static JSONObject compileVehicleJson(JSONObject rawVehicle, BrandProfile profile) throws JSONException {
        if (rawVehicle == null) return null;
        BrandProfile active = profile == null ? BrandProfile.DEFAULT : profile;
        JSONObject out = WearJson.copy(rawVehicle);

        Integer totalKm = readNonNegativeInt(rawVehicle, "totalKm");
        Integer electricKm = readNonNegativeInt(rawVehicle, "electricKm");
        Integer fuelKm = readNonNegativeInt(rawVehicle, "fuelKm");
        Integer electricPct = readValidPercent(rawVehicle, "electricPercent");
        Integer fuelPct = readValidPercent(rawVehicle, "fuelPercent");
        boolean hasFuel = fuelKm != null || fuelPct != null;

        switch (active.heroMetric()) {
            case AUTO -> {
                Integer synthesized = effectiveTotalKm(totalKm, electricKm, fuelKm);
                if (totalKm == null && synthesized != null) {
                    out.put("totalKm", synthesized);
                }
            }
            case TOTAL_KM -> {
                if (totalKm == null) {
                    if (electricKm != null && fuelKm != null) out.put("totalKm", electricKm + fuelKm);
                    else if (electricKm != null) out.put("totalKm", electricKm);
                    else if (fuelKm != null) out.put("totalKm", fuelKm);
                }
            }
            case ELEC_KM -> {
                if (electricKm != null) {
                    out.put("totalKm", electricKm);
                }
            }
            case FUEL_KM -> {
                if (fuelKm != null) {
                    out.put("totalKm", fuelKm);
                } else if (!hasFuel) {
                    if (totalKm == null && electricKm != null) {
                        out.put("totalKm", electricKm);
                        totalKm = electricKm;
                    }
                    out.remove("electricKm");
                    electricKm = null;
                    if (electricPct != null) {
                        out.put("fuelPercent", electricPct);
                        out.remove("electricPercent");
                        fuelPct = electricPct;
                        electricPct = null;
                        hasFuel = true;
                    }
                }
            }
            case ELEC_PCT -> {
                if (electricPct != null) {
                    if (!active.showEnergyBars() || !hasFuel) {
                        out.remove("totalKm");
                        out.remove("electricKm");
                    }
                }
            }
        }

        if (!active.showEnergyBars()) {
            boolean wantsPercentHero = active.heroMetric() == HeroMetric.ELEC_PCT && electricPct != null;
            if (wantsPercentHero) {
                out.remove("totalKm");
                out.remove("electricKm");
                out.remove("fuelKm");
                out.remove("fuelPercent");
                out.put("electricPercent", electricPct);
            } else {
                Integer heroKm = readNonNegativeInt(out, "totalKm");
                if (heroKm == null) {
                    Integer synthesized = effectiveTotalKm(null, electricKm, fuelKm);
                    heroKm = synthesized != null ? synthesized : (electricKm != null ? electricKm : fuelKm);
                }
                if (heroKm != null) {
                    out.put("totalKm", heroKm);
                    out.remove("electricKm");
                    out.remove("fuelKm");
                    out.remove("electricPercent");
                    out.remove("fuelPercent");
                } else if (electricPct != null) {
                    out.remove("totalKm");
                    out.remove("electricKm");
                    out.remove("fuelKm");
                    out.remove("fuelPercent");
                    out.put("electricPercent", electricPct);
                }
            }
        }

        if (active.minimalMeta()) {
            String motion = out.optString("motion", "").trim();
            if (!motion.isEmpty() && !isAlertMotion(motion)) {
                out.put("motion", "");
            }
        }
        return out;
    }

    private static final Pattern NON_ALERT_CHARGING_DONE = Pattern.compile(
            "未充电|未插枪|已充满|充电完成|充电结束|补能完成");

    static boolean isAlertMotion(String motion) {
        if (motion == null) return false;
        String cleaned = NON_ALERT_CHARGING_DONE.matcher(motion.trim()).replaceAll("");
        return !cleaned.isEmpty() && ALERT_MOTION_PATTERN.matcher(cleaned).find();
    }

    static boolean isChargingMotion(String motion) {
        if (motion == null) return false;
        String cleaned = NON_ALERT_CHARGING_DONE.matcher(motion.trim()).replaceAll("");
        return !cleaned.isEmpty() && CHARGING_ACTIVE_PATTERN.matcher(cleaned).find();
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private static boolean isVerifiedLynkSlot(JSONObject labels, JSONObject states, String actionId) {
        if (labels == null) return false;
        if (states != null && "unknown".equals(states.optString(actionId))) return false;
        String current = labels.optString(actionId, "").trim();
        return !isReservedPlaceholderLabel(current);
    }

    private static Integer readNonNegativeInt(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        int val = obj.optInt(key, -1);
        return val >= 0 ? val : null;
    }

    private static Integer readValidPercent(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        int val = obj.optInt(key, -1);
        return (val >= 0 && val <= 100) ? val : null;
    }

    private static List<String> readJsonActionList(JSONArray array) {
        if (array == null || array.length() == 0) return List.of();
        List<String> list = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            String id = array.optString(i, "");
            if (CarAction.fromId(id) != null && !list.contains(id)) {
                list.add(id);
            }
        }
        return list;
    }

    private static List<String> sanitizeActionList(List<String> input) {
        if (input == null || input.isEmpty()) return List.of();
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String id : input) {
            if (id != null && CarAction.fromId(id) != null) set.add(id);
        }
        return List.copyOf(set);
    }

    private static Set<String> sanitizeActionSet(Set<String> input) {
        if (input == null || input.isEmpty()) return Set.of();
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String id : input) {
            if (id != null && CarAction.fromId(id) != null) set.add(id);
        }
        return Collections.unmodifiableSet(set);
    }

    private static Map<String, String> sanitizeCustomLabels(Map<String, String> input) {
        if (input == null || input.isEmpty()) return Map.of();
        Map<String, String> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : input.entrySet()) {
            String key = entry.getKey();
            if (key == null || CarAction.fromId(key) == null) continue;
            String label = normalizeCustomLabel(entry.getValue());
            if (!label.isEmpty()) cleaned.put(key, label);
        }
        return Collections.unmodifiableMap(cleaned);
    }
}
