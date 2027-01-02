package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure, deterministic JVM view-model &amp; interaction policy for {@link WearDialStudioDialog} 2.0.
 *
 * <p>Centralizes top-level {@link StudioScope} ({@code 手机座舱} | {@code 穿戴表盘} | {@code 妙享背屏})
 * separation, 2nd-tier {@link StudioTab} ({@code 画面与读数} | {@code 按键与车名}) progressive card
 * filtering, auto-matched 4-form-factor wearable bezel routing ({@code 圆表 / 方表 / 窄矩手环 / 胶囊手环}),
 * side-by-side dual-screen wearable preview compilation ({@code 第 1 屏 · 车况主屏} + {@code 第 2 屏 · 车控副屏}),
 * circular outer-ring / square G2 squircle halo / smart band twin-rail &amp; headlight crop schemes,
 * 3-state rehearsal, interactive canvas hotspot targeting, preset matching, custom-car-image protection,
 * two-wheel/four-wheel metric filtering, Lynk unverified-slot sanitization, and honest sync receipts.
 */
final class WearDialStudioModel {

    static final String PHONE_TO_WEAR_SYNC_HINT = "车图、主指标与按键排序将同步应用至穿戴端";
    static final String INTERACTIVE_HOTSPOT_CAPTION = "轻点画面元素可快速跳转对应设置";
    static final int MAX_ORBITAL_DOCK_BUTTONS = 4;
    static final int MAX_SQUARE_BENTO_BUTTONS = 4;
    static final int MAX_SQUARE_HUD_DOCK_BUTTONS = 3;

    enum EntrySource {
        COCKPIT,
        WEARABLE,
        REAR_CARD
    }

    enum StudioScope {
        PHONE_COCKPIT("手机座舱"),
        WEARABLE_DIAL("穿戴表盘"),
        REAR_SCREEN("妙享背屏");

        final String title;

        StudioScope(String title) {
            this.title = title;
        }

        static StudioScope defaultFor(EntrySource source) {
            return defaultFor(source, true);
        }

        static StudioScope defaultFor(EntrySource source, boolean rearScreenSupported) {
            if (source == EntrySource.REAR_CARD) {
                return rearScreenSupported ? REAR_SCREEN : PHONE_COCKPIT;
            }
            return source == EntrySource.WEARABLE ? WEARABLE_DIAL : PHONE_COCKPIT;
        }

        static List<StudioScope> visibleScopes(boolean rearScreenSupported) {
            if (rearScreenSupported) {
                return List.of(PHONE_COCKPIT, WEARABLE_DIAL, REAR_SCREEN);
            }
            return List.of(PHONE_COCKPIT, WEARABLE_DIAL);
        }
    }

    enum HotspotTarget {
        VEHICLE_NAME,
        HERO_METRIC,
        CAR_IMAGE,
        OUTER_RING,
        CONTROL_SLOTS,
        WEAR_SETTINGS,
        REAR_SLOT_0,
        REAR_SLOT_1,
        REAR_SLOT_2,
        REAR_SLOT_3,
        REAR_LENS_RINGS
    }

    enum PreviewSimState {
        LIVE("实时车况"),
        FAST_CHARGE("⚡ 快充态"),
        LOW_BATTERY("⚠ 低电 15%");

        final String label;

        PreviewSimState(String label) {
            this.label = label;
        }
    }

    enum PreviewFrame {
        PHONE_COCKPIT("手机座舱"),
        ROUND("圆表"),
        SQUARE("方表"),
        RECT("窄矩手环"),
        CAPSULE("胶囊手环");

        final String label;

        PreviewFrame(String label) {
            this.label = label;
        }

        static PreviewFrame defaultFor(EntrySource source, WearDeviceMode mode) {
            if (source == EntrySource.COCKPIT) {
                return PHONE_COCKPIT;
            }
            if (mode == WearDeviceMode.XIAOMI_VELA) {
                return RECT;
            }
            return ROUND;
        }

        static List<PreviewFrame> wearableBezels() {
            return List.of(ROUND, SQUARE, RECT, CAPSULE);
        }

        String wireToken() {
            return switch (this) {
                case ROUND -> WearDeviceClassifier.ScreenFormFactor.ROUND.wireToken;
                case SQUARE -> WearDeviceClassifier.ScreenFormFactor.SQUARE.wireToken;
                case RECT -> WearDeviceClassifier.ScreenFormFactor.RECT.wireToken;
                case CAPSULE -> WearDeviceClassifier.ScreenFormFactor.CAPSULE.wireToken;
                case PHONE_COCKPIT -> "";
            };
        }

        static PreviewFrame fromScreenFormFactor(WearDeviceClassifier.ScreenFormFactor form) {
            if (form == null) return null;
            return switch (form) {
                case ROUND -> ROUND;
                case SQUARE -> SQUARE;
                case RECT -> RECT;
                case CAPSULE -> CAPSULE;
                case UNKNOWN -> null;
            };
        }

        static PreviewFrame resolveWearableBezel(WearDeviceMode mode, List<String> connectedDevices) {
            return resolveWearableBezel(mode, connectedDevices, "", "", "");
        }

        static PreviewFrame resolveWearableBezel(
                WearDeviceMode mode,
                List<String> connectedDevices,
                String reportedScreenForm,
                String fallbackDeviceHint) {
            return resolveWearableBezel(mode, connectedDevices, reportedScreenForm, fallbackDeviceHint, "");
        }

        static PreviewFrame resolveWearableBezel(
                WearDeviceMode mode,
                List<String> connectedDevices,
                String reportedScreenForm,
                String fallbackDeviceHint,
                String manualBezelOverride) {
            // Tier 0: Explicit user-saved manual bezel override from 表盘定制
            PreviewFrame fromManual = fromScreenFormFactor(
                    WearDeviceClassifier.ScreenFormFactor.fromWireToken(manualBezelOverride));
            if (fromManual != null) {
                return fromManual;
            }
            // Tier 1a: Concrete model fingerprint from connected device or paired/installer fallback hint
            // (prevents legacy misreported hello.screen="rect"/"capsule" on REDMI Watch 5/6 from overriding
            // known square hardware, while leaving generic labels like "Android Watch · 蓝牙直连" to Tier 1b)
            if (connectedDevices != null) {
                for (String raw : connectedDevices) {
                    if (raw == null || raw.isBlank()) continue;
                    PreviewFrame modelMatched = fromScreenFormFactor(
                            WearDeviceClassifier.resolveModelSpecificScreenFormFactor(raw));
                    if (modelMatched != null) {
                        return modelMatched;
                    }
                }
            }
            if (fallbackDeviceHint != null && !fallbackDeviceHint.isBlank()) {
                PreviewFrame fallbackModelMatched = fromScreenFormFactor(
                        WearDeviceClassifier.resolveModelSpecificScreenFormFactor(fallbackDeviceHint));
                if (fallbackModelMatched != null) {
                    return fallbackModelMatched;
                }
            }
            // Tier 1b: Explicit hello.screen wire token reported by wrist app (online or persisted)
            PreviewFrame fromWire = fromScreenFormFactor(
                    WearDeviceClassifier.ScreenFormFactor.fromWireToken(reportedScreenForm));
            if (fromWire != null) {
                return fromWire;
            }
            // Tier 2: Connected device labels classified via shared hardware & generic keyword engine
            if (connectedDevices != null) {
                for (String raw : connectedDevices) {
                    if (raw == null || raw.isBlank()) continue;
                    String lower = raw.toLowerCase(Locale.ROOT);
                    if (mode == WearDeviceMode.HUAWEI || lower.contains("huawei") || lower.contains("华为")) {
                        if (lower.contains("fit") || lower.contains("watch d") || lower.contains("方表")) {
                            return SQUARE;
                        }
                        if (!lower.contains("手环") && !lower.contains("band")) return ROUND;
                    }
                    PreviewFrame matched = fromScreenFormFactor(
                            WearDeviceClassifier.resolveScreenFormFactorFromLabel(raw));
                    if (matched != null) {
                        return matched;
                    }
                }
            }
            // Tier 3: Auto-detected / paired / pending-install device hint (supports offline customization)
            if (fallbackDeviceHint != null && !fallbackDeviceHint.isBlank()) {
                PreviewFrame fromFallback = fromScreenFormFactor(
                        WearDeviceClassifier.resolveScreenFormFactorFromLabel(fallbackDeviceHint));
                if (fromFallback != null) {
                    return fromFallback;
                }
            }
            // Tier 4: Mode default
            return defaultFor(EntrySource.WEARABLE, mode);
        }

        String viewportCaption() {
            return switch (this) {
                case PHONE_COCKPIT -> "预览视口：手机原生座舱（仅切换预览画框）";
                case ROUND -> "预览视口：圆表（表端按真机屏幕自动适配）";
                case SQUARE -> "预览视口：方表（表端按真机屏幕自动适配）";
                case RECT -> "预览视口：窄矩手环（手环 Pro 336×480 · 表端按真机屏幕自动适配）";
                case CAPSULE -> "预览视口：胶囊手环（标准跑道屏 · 表端按真机屏幕自动适配）";
            };
        }
    }

    enum StudioTab {
        VISUAL("画面与读数"),
        CONTROLS("按键与车名");

        final String title;

        StudioTab(String title) {
            this.title = title;
        }
    }

    enum StudioCardKind {
        PHONE_SYNC_HINT,
        REAR_SCREEN_VISUAL,
        REAR_QUICK_SLOTS,
        WEAR_PRESET_TYPOGRAPHY,
        WEAR_CIRCULAR_RING,
        WEAR_SPACE_LAYOUT,
        CAR_IMAGE,
        HERO_METRIC,
        CONTROL_SLOTS,
        VEHICLE_TITLE,
        REAR_SCOPE_SHORTCUT
    }

    enum SlotScreenGroup {
        WEAR_SCREEN_1_QUICK("穿戴第 1 屏 · 首屏快捷", "首屏"),
        WEAR_SCREEN_2_CONTROLS("穿戴第 2 屏 · 控车副屏", "第2屏"),
        PHONE_COCKPIT_ONLY("仅手机座舱展示（超出表端 5 项上限）", "仅座舱"),
        HIDDEN("已隐藏按键", "已隐藏");

        final String headerTitle;
        final String rowBadge;

        SlotScreenGroup(String headerTitle, String rowBadge) {
            this.headerTitle = headerTitle;
            this.rowBadge = rowBadge;
        }
    }

    record DualScreenPreviewSpec(
            boolean twoPageLayout,
            String screen1Title,
            String screen2Title,
            String relationCaption,
            List<String> screen1QuickButtons,
            List<String> screen2ControlButtons) {}

    private static final int MAX_COCKPIT_PREVIEW_BUTTONS = 6;
    private static final int MAX_CAPSULE_TWO_PAGE_BUTTONS = 4;

    private WearDialStudioModel() {}

    static StudioScope sanitizeScope(StudioScope scope, boolean rearScreenSupported) {
        if (scope == null) {
            return StudioScope.PHONE_COCKPIT;
        }
        if (!rearScreenSupported && scope == StudioScope.REAR_SCREEN) {
            return StudioScope.PHONE_COCKPIT;
        }
        return scope;
    }

    static String dialogTitleFor(StudioScope scope, boolean rearScreenSupported) {
        StudioScope safe = sanitizeScope(scope, rearScreenSupported);
        return switch (safe) {
            case PHONE_COCKPIT -> "自定义 · 手机座舱";
            case WEARABLE_DIAL -> "自定义 · 穿戴表盘";
            case REAR_SCREEN -> "自定义 · 妙享背屏";
        };
    }

    static StudioTab resolveSubTabForHotspot(HotspotTarget target) {
        if (target == null) {
            return StudioTab.VISUAL;
        }
        return switch (target) {
            case VEHICLE_NAME, CONTROL_SLOTS, REAR_SLOT_0, REAR_SLOT_1, REAR_SLOT_2, REAR_SLOT_3 -> StudioTab.CONTROLS;
            case HERO_METRIC, CAR_IMAGE, OUTER_RING, WEAR_SETTINGS, REAR_LENS_RINGS -> StudioTab.VISUAL;
        };
    }

    static boolean isCardVisible(
            StudioScope scope,
            StudioTab tab,
            StudioCardKind card,
            boolean rearScreenSupported) {
        if (card == null) {
            return false;
        }
        StudioScope safeScope = sanitizeScope(scope, rearScreenSupported);
        StudioTab safeTab = tab == null ? StudioTab.VISUAL : tab;
        if (safeTab == StudioTab.VISUAL) {
            return switch (card) {
                case PHONE_SYNC_HINT -> safeScope == StudioScope.PHONE_COCKPIT;
                case REAR_SCREEN_VISUAL -> rearScreenSupported && safeScope == StudioScope.REAR_SCREEN;
                case WEAR_PRESET_TYPOGRAPHY, WEAR_CIRCULAR_RING, WEAR_SPACE_LAYOUT ->
                        safeScope == StudioScope.WEARABLE_DIAL;
                case CAR_IMAGE, HERO_METRIC -> true;
                case REAR_QUICK_SLOTS, CONTROL_SLOTS, VEHICLE_TITLE, REAR_SCOPE_SHORTCUT -> false;
            };
        }
        return switch (card) {
            case REAR_QUICK_SLOTS -> rearScreenSupported && safeScope == StudioScope.REAR_SCREEN;
            case CONTROL_SLOTS -> safeScope == StudioScope.PHONE_COCKPIT || safeScope == StudioScope.WEARABLE_DIAL;
            case VEHICLE_TITLE -> true;
            case REAR_SCOPE_SHORTCUT -> rearScreenSupported && safeScope != StudioScope.REAR_SCREEN;
            case PHONE_SYNC_HINT, REAR_SCREEN_VISUAL, WEAR_PRESET_TYPOGRAPHY, WEAR_CIRCULAR_RING,
                    WEAR_SPACE_LAYOUT, CAR_IMAGE, HERO_METRIC -> false;
        };
    }

    static StudioTab resolveTabOnRearShortcutJump(boolean rearEnabled) {
        return rearEnabled ? StudioTab.CONTROLS : StudioTab.VISUAL;
    }

    static String formatRearScopeShortcutSubtitle(boolean rearEnabled) {
        return rearEnabled
                ? "背屏车控已开启 · 切换至背屏栏调整槽位"
                : "背屏车控未开启 · 点此切换至「妙享背屏」";
    }

    static String formatPhonePreviewBadge(int enabledSlotCount, boolean readOnly) {
        if (readOnly) {
            return "只读车况模式 · 保存后实时生效";
        }
        if (enabledSlotCount <= 0) {
            return "原生图形座舱 · 待绑定小组件";
        }
        return "原生图形座舱 · 已启用 " + enabledSlotCount + " 项快捷控车";
    }

    static String formatSlotsHint(StudioScope scope, boolean twoPage, int quickCap) {
        if (scope == StudioScope.PHONE_COCKPIT) {
            return "按住右侧把手拖动排序：手机原生座舱按此顺序全量展示，前 5 项同步至穿戴表盘。";
        }
        if (twoPage && quickCap > 0) {
            return "按住右侧把手拖动排序：首屏快捷模式下，前 " + quickCap
                    + " 项在「第 1 屏」支持一屏盲操，前 5 项同步展示于「第 2 屏 · 控车副屏」。";
        }
        if (twoPage) {
            return "按住右侧把手拖动排序：穿戴双屏模式下，前 5 项展示在「第 2 屏 · 控车副屏」，手机座舱同步全量展示。";
        }
        return "按住右侧把手拖动排序：穿戴单屏模式下，前 " + quickCap
                + " 项在「第 1 屏 · 首屏快捷」，第 " + (quickCap + 1) + "~5 项在「第 2 屏 · 下滑控车」。";
    }

    static boolean supportsPhoneSyncedTwoPageToggle(WearDeviceMode mode) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        return effective.showsVelaBandControls();
    }

    static boolean effectiveWearTwoPageLayout(
            WearDeviceMode mode,
            PreviewFrame bezel,
            boolean bandTwoPage) {
        if (mode == WearDeviceMode.ANDROID_WATCH) {
            return true;
        }
        return bandTwoPage;
    }

    static boolean presetRequiresTwoPageLayout(WearDialConfig.Preset preset) {
        if (preset == null) {
            return false;
        }
        return preset.group != WearDialConfig.PresetGroup.UNIVERSAL;
    }

    static boolean isSquareOrBandPerimeterSuppressedOnSinglePage(
            PreviewFrame bezel,
            boolean twoPageLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.BandStyle rectStyle,
            WearDialConfig.BandStyle capsuleStyle) {
        if (twoPageLayout || bezel == null) {
            return false;
        }
        return switch (bezel) {
            case SQUARE -> squareStyle != null && squareStyle.isEnabled();
            case RECT -> rectStyle != null && rectStyle.isEnabled();
            case CAPSULE -> capsuleStyle != null && capsuleStyle.isEnabled();
            default -> false;
        };
    }

    static String formatWearPageLayoutHint(boolean twoPage, boolean singlePageSuppressesGauge) {
        if (twoPage) {
            return "第 1 屏清爽展示续航、外圈光轨与车图，上下滑切到第 2 屏集中控车（与手环/手表实时同步）";
        }
        if (singlePageSuppressesGauge) {
            return "当前为单屏滚动模式：新增贴边外圈、上下天际弧、双翼侧轨与液态立柱仅在「双屏分页」生效，单屏已自动隐藏以防遮挡按键";
        }
        return "车况与快捷按键同屏上下滚动浏览，前排按键在首屏即可触达";
    }

    static int firstScreenQuickSlotCapacity(
            PreviewFrame bezel,
            boolean twoPageLayout,
            boolean showCar,
            boolean showBars) {
        return firstScreenQuickSlotCapacity(
                bezel, twoPageLayout, showCar, showBars,
                WearDialConfig.RingStyle.NONE, WearDialConfig.RoundLayout.CLASSIC_STACK,
                WearDialConfig.SquareLayout.CLASSIC);
    }

    static int firstScreenQuickSlotCapacity(
            PreviewFrame bezel,
            boolean twoPageLayout,
            boolean showCar,
            boolean showBars,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout) {
        return firstScreenQuickSlotCapacity(
                bezel, twoPageLayout, showCar, showBars, ringStyle, roundLayout,
                WearDialConfig.SquareLayout.CLASSIC);
    }

    /**
     * Computes how many quick-action buttons fit on Wearable Screen 1 above the fold.
     */
    static int firstScreenQuickSlotCapacity(
            PreviewFrame bezel,
            boolean twoPageLayout,
            boolean showCar,
            boolean showBars,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareLayout squareLayout) {
        PreviewFrame target = (bezel == null || bezel == PreviewFrame.PHONE_COCKPIT)
                ? PreviewFrame.RECT : bezel;
        if (target == PreviewFrame.ROUND && roundLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK) {
            return MAX_ORBITAL_DOCK_BUTTONS;
        }
        if (target == PreviewFrame.SQUARE && squareLayout == WearDialConfig.SquareLayout.BENTO_2X2) {
            return MAX_SQUARE_BENTO_BUTTONS;
        }
        if (target == PreviewFrame.SQUARE && squareLayout == WearDialConfig.SquareLayout.HUD_DOCK) {
            return MAX_SQUARE_HUD_DOCK_BUTTONS;
        }
        if (twoPageLayout) {
            return 0;
        }
        return switch (target) {
            case CAPSULE -> 1;
            case ROUND -> showCar ? 2 : 3;
            case SQUARE, RECT, PHONE_COCKPIT -> (!showCar && !showBars) ? 4 : 2;
        };
    }

    static SlotScreenGroup classifySlotScreenGroup(
            boolean enabled,
            int visibleRank1Based,
            int firstScreenQuickCapacity) {
        if (!enabled || visibleRank1Based <= 0) {
            return SlotScreenGroup.HIDDEN;
        }
        if (visibleRank1Based > WearDialConfig.MAX_HOME_SLOTS) {
            return SlotScreenGroup.PHONE_COCKPIT_ONLY;
        }
        if (firstScreenQuickCapacity > 0 && visibleRank1Based <= firstScreenQuickCapacity) {
            return SlotScreenGroup.WEAR_SCREEN_1_QUICK;
        }
        return SlotScreenGroup.WEAR_SCREEN_2_CONTROLS;
    }

    static DualScreenPreviewSpec compileDualScreenPreviewSpec(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            WearDeviceMode deviceMode,
            PreviewFrame bezel,
            boolean bandTwoPage,
            boolean showCar,
            boolean showBars) {
        return compileDualScreenPreviewSpec(
                brand, order, hiddenIds, customLabels, liveControls,
                deviceMode, bezel, bandTwoPage, showCar, showBars,
                WearDialConfig.RingStyle.NONE, WearDialConfig.RoundLayout.CLASSIC_STACK,
                WearDialConfig.SquareStyle.NONE, WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE, WearDialConfig.BandCarView.STANDARD);
    }

    static DualScreenPreviewSpec compileDualScreenPreviewSpec(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            WearDeviceMode deviceMode,
            PreviewFrame bezel,
            boolean bandTwoPage,
            boolean showCar,
            boolean showBars,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout) {
        return compileDualScreenPreviewSpec(
                brand, order, hiddenIds, customLabels, liveControls,
                deviceMode, bezel, bandTwoPage, showCar, showBars,
                ringStyle, roundLayout,
                WearDialConfig.SquareStyle.NONE, WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE, WearDialConfig.BandCarView.STANDARD);
    }

    static DualScreenPreviewSpec compileDualScreenPreviewSpec(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            WearDeviceMode deviceMode,
            PreviewFrame bezel,
            boolean bandTwoPage,
            boolean showCar,
            boolean showBars,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle bandStyle,
            WearDialConfig.BandCarView bandCarView) {
        return compileDualScreenPreviewSpec(
                brand, order, hiddenIds, customLabels, liveControls,
                deviceMode, bezel, bandTwoPage, showCar, showBars,
                ringStyle, roundLayout, squareStyle, squareLayout,
                bandStyle, bandCarView, bandStyle, bandCarView);
    }

    static DualScreenPreviewSpec compileDualScreenPreviewSpec(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            WearDeviceMode deviceMode,
            PreviewFrame bezel,
            boolean bandTwoPage,
            boolean showCar,
            boolean showBars,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle rectStyle,
            WearDialConfig.BandCarView rectCarView,
            WearDialConfig.BandStyle capsuleStyle,
            WearDialConfig.BandCarView capsuleCarView) {
        PreviewFrame safeBezel = (bezel == null || bezel == PreviewFrame.PHONE_COCKPIT)
                ? PreviewFrame.RECT : bezel;
        WearDialConfig.RingStyle safeRing = ringStyle == null
                ? WearDialConfig.RingStyle.NONE : ringStyle;
        WearDialConfig.RoundLayout safeLayout = roundLayout == null
                ? WearDialConfig.RoundLayout.CLASSIC_STACK : roundLayout;
        WearDialConfig.SquareStyle safeSqStyle = squareStyle == null
                ? WearDialConfig.SquareStyle.NONE : squareStyle;
        WearDialConfig.SquareLayout safeSqLayout = squareLayout == null
                ? WearDialConfig.SquareLayout.CLASSIC : squareLayout;
        WearDialConfig.BandStyle safeRectStyle = rectStyle == null
                ? WearDialConfig.BandStyle.NONE : rectStyle;
        WearDialConfig.BandCarView safeRectCar = rectCarView == null
                ? WearDialConfig.BandCarView.STANDARD : rectCarView;
        WearDialConfig.BandStyle safeCapStyle = capsuleStyle == null
                ? WearDialConfig.BandStyle.NONE : capsuleStyle;
        WearDialConfig.BandCarView safeCapCar = capsuleCarView == null
                ? WearDialConfig.BandCarView.STANDARD : capsuleCarView;
        WearDialConfig.BandStyle safeBandStyle = safeBezel == PreviewFrame.CAPSULE
                ? safeCapStyle : safeRectStyle;
        WearDialConfig.BandCarView safeBandCar = safeBezel == PreviewFrame.CAPSULE
                ? safeCapCar : safeRectCar;

        boolean twoPage = effectiveWearTwoPageLayout(deviceMode, safeBezel, bandTwoPage);
        List<String> fullWearButtons = buildWearableScreenButtonLabels(
                brand,
                order,
                hiddenIds,
                customLabels,
                liveControls,
                safeBezel == PreviewFrame.CAPSULE ? MAX_CAPSULE_TWO_PAGE_BUTTONS : WearDialConfig.MAX_HOME_SLOTS);

        // 1. Round Watch Orbital Dock
        boolean roundOrbital = safeBezel == PreviewFrame.ROUND
                && safeLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK;
        if (roundOrbital) {
            int orbitalCount = Math.min(MAX_ORBITAL_DOCK_BUTTONS, fullWearButtons.size());
            List<String> orbitalQuick = List.copyOf(fullWearButtons.subList(0, orbitalCount));
            String s1Title = safeRing.isEnabled() ? "第 1 屏 · 环岛外圈" : "第 1 屏 · 环岛盲操";
            if (twoPage) {
                return new DualScreenPreviewSpec(
                        true,
                        s1Title,
                        "第 2 屏 · 车控副屏",
                        "环岛直控 · 首屏下弧圆钮盲操，下滑展开副屏全量车控",
                        orbitalQuick,
                        fullWearButtons);
            }
            List<String> rest = orbitalCount < fullWearButtons.size()
                    ? List.copyOf(fullWearButtons.subList(orbitalCount, fullWearButtons.size()))
                    : fullWearButtons;
            return new DualScreenPreviewSpec(
                    false,
                    s1Title,
                    "第 2 屏 · 下滑控车",
                    "环岛单屏 · 360° 外圈与下弧圆钮一屏直控",
                    orbitalQuick,
                    rest);
        }

        boolean singlePageSuppressed = isSquareOrBandPerimeterSuppressedOnSinglePage(
                safeBezel, twoPage, safeSqStyle, safeRectStyle, safeCapStyle);

        // 2. Square Watch 2x2 Frosted Bento or Panoramic HUD Dock
        if (safeBezel == PreviewFrame.SQUARE && safeSqLayout != WearDialConfig.SquareLayout.CLASSIC) {
            int cap = safeSqLayout == WearDialConfig.SquareLayout.BENTO_2X2
                    ? MAX_SQUARE_BENTO_BUTTONS : MAX_SQUARE_HUD_DOCK_BUTTONS;
            int shown = Math.min(cap, fullWearButtons.size());
            List<String> sqQuick = List.copyOf(fullWearButtons.subList(0, shown));
            String sqPrefix = (twoPage && safeSqStyle.isEnabled()) ? (safeSqStyle.shortLabel + " · ") : "";
            String s1Title = safeSqLayout == WearDialConfig.SquareLayout.BENTO_2X2
                    ? "第 1 屏 · 毛玻璃方格"
                    : "第 1 屏 · 全景 HUD";
            String baseCaption = safeSqLayout == WearDialConfig.SquareLayout.BENTO_2X2
                    ? (sqPrefix + "2×2 毛玻璃方格 · 首屏车况与四键直控同屏触达")
                    : (sqPrefix + "全景车图 HUD · 居中大车图配底部快捷控车坞");
            String caption = singlePageSuppressed
                    ? (baseCaption + "（单屏已自动隐藏外圈框）")
                    : baseCaption;
            return new DualScreenPreviewSpec(
                    twoPage,
                    s1Title,
                    twoPage ? "第 2 屏 · 车控副屏" : "第 2 屏 · 下滑控车",
                    caption,
                    sqQuick,
                    fullWearButtons);
        }

        // 3. Form-factor gauge caption prefix
        String stylePrefix = "";
        if (safeBezel == PreviewFrame.ROUND && safeRing.isEnabled()) {
            stylePrefix = safeRing.shortLabel + "外圈 · ";
        } else if (safeBezel == PreviewFrame.SQUARE && twoPage && safeSqStyle.isEnabled()) {
            stylePrefix = safeSqStyle.shortLabel + " · ";
        } else if (safeBezel == PreviewFrame.RECT || safeBezel == PreviewFrame.CAPSULE) {
            List<String> bandTags = new ArrayList<>(3);
            bandTags.add(safeBezel == PreviewFrame.CAPSULE ? "胶囊手环" : "窄矩手环");
            if (twoPage && safeBandStyle.isEnabled()) bandTags.add(safeBandStyle.shortLabel);
            if (safeBandCar != WearDialConfig.BandCarView.STANDARD && showCar) {
                bandTags.add(safeBandCar.shortLabel);
            }
            stylePrefix = String.join(" · ", bandTags) + " · ";
        }

        if (twoPage) {
            String s1Title = ((safeBezel == PreviewFrame.CAPSULE || safeBezel == PreviewFrame.RECT)
                    && safeBandStyle == WearDialConfig.BandStyle.SIDE_PILLAR)
                    ? "第 1 屏 · 液态立柱"
                    : (((safeBezel == PreviewFrame.CAPSULE || safeBezel == PreviewFrame.RECT)
                    && safeBandCar == WearDialConfig.BandCarView.HEADLIGHT_CROP && showCar)
                    ? "第 1 屏 · 前脸特写"
                    : "第 1 屏 · 车况主屏");
            return new DualScreenPreviewSpec(
                    true,
                    s1Title,
                    "第 2 屏 · 车控副屏",
                    stylePrefix + "双屏分页 · 上下滑动切换车况与车控",
                    List.of(),
                    fullWearButtons);
        }

        int quickCap = firstScreenQuickSlotCapacity(
                safeBezel, false, showCar, showBars, safeRing, safeLayout, safeSqLayout);
        int splitIndex = Math.min(quickCap, fullWearButtons.size());
        List<String> screen1Quick = List.copyOf(fullWearButtons.subList(0, splitIndex));
        List<String> screen2Controls = splitIndex < fullWearButtons.size()
                ? List.copyOf(fullWearButtons.subList(splitIndex, fullWearButtons.size()))
                : fullWearButtons;
        String singleCaption = singlePageSuppressed
                ? (stylePrefix + "单屏滚动 · 外圈光轨已自动隐藏（双屏分页生效）")
                : (stylePrefix + "单屏滚动 · 首屏看车况与快捷，下滑展开副屏按键");
        return new DualScreenPreviewSpec(
                false,
                "第 1 屏 · 首屏快捷",
                "第 2 屏 · 下滑控车",
                singleCaption,
                screen1Quick,
                screen2Controls);
    }

    private static List<String> buildWearableScreenButtonLabels(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            int maxButtons) {
        return buildScreenButtonLabels(brand, order, hiddenIds, customLabels, liveControls, maxButtons, true);
    }

    private static List<String> buildScreenButtonLabels(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            int maxButtons,
            boolean compactForWearable) {
        Set<String> hidden = hiddenIds == null ? Set.of() : hiddenIds;
        Map<String, String> customs = customLabels == null ? Map.of() : customLabels;
        boolean hasAnyVerifiedEnabled = false;
        if (order != null) {
            for (CarAction action : order) {
                if (action == null || hidden.contains(action.id)) continue;
                if (!isUnverifiedLynkAction(action, liveControls)) {
                    hasAnyVerifiedEnabled = true;
                    break;
                }
            }
        }
        List<String> labels = new ArrayList<>(maxButtons);
        if (order != null) {
            for (CarAction action : order) {
                if (action == null || hidden.contains(action.id)) continue;
                boolean unverified = isUnverifiedLynkAction(action, liveControls);
                if (unverified && hasAnyVerifiedEnabled) continue;
                if (unverified) {
                    labels.add("待标记");
                } else {
                    String custom = WearDialConfig.normalizeCustomLabel(customs.get(action.id));
                    String resolved = compactForWearable
                            ? resolveWearableActionLabel(brand, action, liveControls)
                            : resolveBaseActionLabel(brand, action, liveControls);
                    labels.add(!custom.isEmpty() ? custom : resolved);
                }
                if (labels.size() >= maxButtons) break;
            }
        }
        if (labels.isEmpty()) {
            VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
            List<String> defaults = vType.isTwoWheel()
                    ? List.of("车锁", "电驱启停", "开座桶", "寻车")
                    : (compactForWearable
                            ? List.of("车锁", "空调", "窗微开", "后备箱")
                            : List.of("车锁", "空调", "车窗微开", "后备箱"));
            for (int i = 0; i < Math.min(maxButtons, defaults.size()); i++) {
                labels.add(defaults.get(i));
            }
        }
        return List.copyOf(labels);
    }

    static List<WearDialConfig.Preset> formFactorPresetsForBezel(PreviewFrame bezel) {
        PreviewFrame safe = bezel == null ? PreviewFrame.ROUND : bezel;
        return switch (safe) {
            case SQUARE -> WearDialConfig.Preset.squareWatchPresets();
            case RECT -> WearDialConfig.Preset.rectBandPresets();
            case CAPSULE -> WearDialConfig.Preset.capsuleBandPresets();
            case ROUND, PHONE_COCKPIT -> WearDialConfig.Preset.circularOuterRingPresets();
        };
    }

    static String formFactorPresetSectionTitle(PreviewFrame bezel) {
        PreviewFrame safe = bezel == null ? PreviewFrame.ROUND : bezel;
        return switch (safe) {
            case SQUARE -> "方表流光一键方案";
            case RECT -> "窄矩手环一键方案";
            case CAPSULE -> "胶囊手环一键方案";
            case ROUND, PHONE_COCKPIT -> "圆表外圈一键方案";
        };
    }

    static String formFactorGaugeCardTitle(PreviewFrame bezel) {
        PreviewFrame safe = bezel == null ? PreviewFrame.ROUND : bezel;
        return switch (safe) {
            case SQUARE -> "方表流光边框与布局";
            case RECT -> "窄矩手环光轨与车图";
            case CAPSULE -> "胶囊手环光轨与特写";
            case ROUND, PHONE_COCKPIT -> "圆表外圈电量环";
        };
    }

    static String bandCarViewSectionTitle(PreviewFrame bezel) {
        return bezel == PreviewFrame.CAPSULE ? "胶囊手环车图特写" : "窄矩手环车图视角";
    }

    static String bandStylePillLabel(PreviewFrame bezel, WearDialConfig.BandStyle style) {
        if (style == null) return "";
        if (style == WearDialConfig.BandStyle.PERIMETER_RING) {
            return bezel == PreviewFrame.CAPSULE ? "跑道外圈环" : "贴边外圈环";
        }
        if (style == WearDialConfig.BandStyle.SIDE_PILLAR) {
            return bezel == PreviewFrame.RECT ? "窄矩液态立柱" : "胶囊液态立柱";
        }
        return style.label;
    }

    static PreviewFrame targetBezelForPreset(WearDialConfig.Preset preset, PreviewFrame currentBezel) {
        if (preset == null) {
            return currentBezel == null ? PreviewFrame.ROUND : currentBezel;
        }
        return switch (preset.group) {
            case ROUND -> PreviewFrame.ROUND;
            case SQUARE -> PreviewFrame.SQUARE;
            case RECT_BAND -> PreviewFrame.RECT;
            case CAPSULE_BAND -> PreviewFrame.CAPSULE;
            case UNIVERSAL -> currentBezel == null ? PreviewFrame.ROUND : currentBezel;
        };
    }

    static WearDialConfig.Preset matchingPreset(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta) {
        return matchingPreset(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta,
                WearDialConfig.RingStyle.NONE,
                WearDialConfig.RingMetric.AUTO,
                WearDialConfig.RoundLayout.CLASSIC_STACK,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandCarView.STANDARD,
                PreviewFrame.ROUND);
    }

    static WearDialConfig.Preset matchingPreset(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout) {
        return matchingPreset(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta,
                ringStyle, ringMetric, roundLayout,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandCarView.STANDARD,
                PreviewFrame.ROUND);
    }

    /**
     * Resolves which {@link WearDialConfig.Preset} matches the current draft parameters under the
     * active {@link PreviewFrame}, or {@code null} when the user has customized an arbitrary combination.
     */
    static WearDialConfig.Preset matchingPreset(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle bandStyle,
            WearDialConfig.BandCarView bandCarView,
            PreviewFrame bezel) {
        return matchingPreset(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta,
                ringStyle, ringMetric, roundLayout, squareStyle, squareLayout,
                bandStyle, bandCarView, bandStyle, bandCarView, bezel);
    }

    static WearDialConfig.Preset matchingPreset(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle rectStyle,
            WearDialConfig.BandCarView rectCarView,
            WearDialConfig.BandStyle capsuleStyle,
            WearDialConfig.BandCarView capsuleCarView,
            PreviewFrame bezel) {
        WearDialConfig.TextScale s = scale == null ? WearDialConfig.TextScale.MEDIUM : scale;
        WearDialConfig.CarMode car = carMode == null ? WearDialConfig.CarMode.AUTO : carMode;
        WearDialConfig.HeroMetric hero = heroMetric == null ? WearDialConfig.HeroMetric.AUTO : heroMetric;
        WearDialConfig.RingStyle ring = ringStyle == null ? WearDialConfig.RingStyle.NONE : ringStyle;
        WearDialConfig.RingMetric rMetric = ringMetric == null ? WearDialConfig.RingMetric.AUTO : ringMetric;
        WearDialConfig.RoundLayout rLayout = roundLayout == null ? WearDialConfig.RoundLayout.CLASSIC_STACK : roundLayout;
        WearDialConfig.SquareStyle sqStyle = squareStyle == null ? WearDialConfig.SquareStyle.NONE : squareStyle;
        WearDialConfig.SquareLayout sqLayout = squareLayout == null ? WearDialConfig.SquareLayout.CLASSIC : squareLayout;
        WearDialConfig.BandStyle safeRectStyle = rectStyle == null ? WearDialConfig.BandStyle.NONE : rectStyle;
        WearDialConfig.BandCarView safeRectCar = rectCarView == null ? WearDialConfig.BandCarView.STANDARD : rectCarView;
        WearDialConfig.BandStyle safeCapStyle = capsuleStyle == null ? WearDialConfig.BandStyle.NONE : capsuleStyle;
        WearDialConfig.BandCarView safeCapCar = capsuleCarView == null ? WearDialConfig.BandCarView.STANDARD : capsuleCarView;
        PreviewFrame activeBezel = bezel == null ? PreviewFrame.ROUND : bezel;

        if (hero != WearDialConfig.HeroMetric.AUTO) {
            return null;
        }
        boolean noFormSpecials = ring == WearDialConfig.RingStyle.NONE
                && rMetric == WearDialConfig.RingMetric.AUTO
                && rLayout == WearDialConfig.RoundLayout.CLASSIC_STACK
                && sqStyle == WearDialConfig.SquareStyle.NONE
                && sqLayout == WearDialConfig.SquareLayout.CLASSIC
                && safeRectStyle == WearDialConfig.BandStyle.NONE
                && safeRectCar == WearDialConfig.BandCarView.STANDARD
                && safeCapStyle == WearDialConfig.BandStyle.NONE
                && safeCapCar == WearDialConfig.BandCarView.STANDARD;
        if (noFormSpecials) {
            if (s == WearDialConfig.TextScale.MEDIUM && !car.disablesCarImage() && showBars && showTitle && !minimalMeta) {
                return WearDialConfig.Preset.CLASSIC;
            }
            if (s == WearDialConfig.TextScale.LARGE && car == WearDialConfig.CarMode.OFF && showBars && showTitle && minimalMeta) {
                return WearDialConfig.Preset.BIG_NUMERAL;
            }
            if (s == WearDialConfig.TextScale.MEDIUM && car == WearDialConfig.CarMode.OFF && !showBars && !showTitle && minimalMeta) {
                return WearDialConfig.Preset.COMPACT_KEYS;
            }
            return null;
        }

        if (activeBezel == PreviewFrame.SQUARE) {
            if (sqStyle == WearDialConfig.SquareStyle.SQUIRCLE_HALO
                    && sqLayout == WearDialConfig.SquareLayout.BENTO_2X2
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.SQUIRCLE_BENTO;
            }
            if (sqStyle == WearDialConfig.SquareStyle.DUAL_RAIL
                    && (rMetric == WearDialConfig.RingMetric.DUAL_ENERGY || rMetric == WearDialConfig.RingMetric.AUTO)
                    && sqLayout == WearDialConfig.SquareLayout.HUD_DOCK
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.SQUARE_HUD;
            }
            return null;
        }

        if (activeBezel == PreviewFrame.RECT) {
            if (safeRectStyle == WearDialConfig.BandStyle.PERIMETER_RING
                    && safeRectCar == WearDialConfig.BandCarView.STANDARD
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.PRO_PERIMETER_RING;
            }
            if (safeRectStyle == WearDialConfig.BandStyle.TWIN_RAIL
                    && safeRectCar == WearDialConfig.BandCarView.STANDARD
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.PRO_TWIN_RAIL;
            }
            if (safeRectStyle == WearDialConfig.BandStyle.CROWN_ARC
                    && safeRectCar == WearDialConfig.BandCarView.TOPDOWN_AERO
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.PRO_CROWN_AERO;
            }
            if (safeRectStyle == WearDialConfig.BandStyle.SIDE_PILLAR
                    && s == WearDialConfig.TextScale.LARGE
                    && car == WearDialConfig.CarMode.OFF
                    && !showBars
                    && !showTitle
                    && minimalMeta) {
                return WearDialConfig.Preset.PRO_PILLAR_HUD;
            }
            return null;
        }

        if (activeBezel == PreviewFrame.CAPSULE) {
            if (safeCapStyle == WearDialConfig.BandStyle.PERIMETER_RING
                    && safeCapCar == WearDialConfig.BandCarView.HEADLIGHT_CROP
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.CAPSULE_PERIMETER_RING;
            }
            if (safeCapStyle == WearDialConfig.BandStyle.CROWN_ARC
                    && safeCapCar == WearDialConfig.BandCarView.HEADLIGHT_CROP
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.CAPSULE_HEADLIGHT;
            }
            if (safeCapStyle == WearDialConfig.BandStyle.TWIN_RAIL
                    && safeCapCar == WearDialConfig.BandCarView.HEADLIGHT_CROP
                    && s == WearDialConfig.TextScale.MEDIUM
                    && !car.disablesCarImage()
                    && !showBars
                    && showTitle
                    && !minimalMeta) {
                return WearDialConfig.Preset.CAPSULE_TWIN_RAIL;
            }
            if (safeCapStyle == WearDialConfig.BandStyle.SIDE_PILLAR
                    && s == WearDialConfig.TextScale.LARGE
                    && car == WearDialConfig.CarMode.OFF
                    && !showBars
                    && !showTitle
                    && minimalMeta) {
                return WearDialConfig.Preset.CAPSULE_PILLAR;
            }
            return null;
        }

        if (ring == WearDialConfig.RingStyle.ARC_270
                && rMetric == WearDialConfig.RingMetric.AUTO
                && rLayout == WearDialConfig.RoundLayout.COCKPIT_CARD
                && s == WearDialConfig.TextScale.MEDIUM
                && !car.disablesCarImage()
                && !showBars
                && showTitle
                && !minimalMeta) {
            return WearDialConfig.Preset.STAR_RING;
        }
        if (ring == WearDialConfig.RingStyle.DUAL_SPLIT
                && (rMetric == WearDialConfig.RingMetric.DUAL_ENERGY || rMetric == WearDialConfig.RingMetric.AUTO)
                && rLayout == WearDialConfig.RoundLayout.CHRONO_NUMERAL
                && s == WearDialConfig.TextScale.MEDIUM
                && !car.disablesCarImage()
                && !showBars
                && showTitle
                && !minimalMeta) {
            return WearDialConfig.Preset.DUAL_ORBIT;
        }
        if (ring == WearDialConfig.RingStyle.TICKS_360
                && rMetric == WearDialConfig.RingMetric.AUTO
                && rLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK
                && s == WearDialConfig.TextScale.LARGE
                && car == WearDialConfig.CarMode.OFF
                && !showBars
                && !showTitle
                && minimalMeta) {
            return WearDialConfig.Preset.CHRONO_TICKS;
        }
        return null;
    }

    static String presetStatusText(WearDialConfig.Preset matched) {
        if (matched == null) return "当前：自定义组合";
        return switch (matched.group) {
            case ROUND -> "当前：" + matched.title + "（圆表外圈）";
            case SQUARE -> "当前：" + matched.title + "（方表专属）";
            case RECT_BAND -> "当前：" + matched.title + "（窄矩手环）";
            case CAPSULE_BAND -> "当前：" + matched.title + "（胶囊手环）";
            case UNIVERSAL -> "当前：" + matched.title;
        };
    }

    static WearDialConfig.Snapshot applyPresetPreservingCustomCar(
            WearDialConfig.Snapshot current,
            WearDialConfig.Preset preset,
            boolean hasActiveCustomImage) {
        WearDialConfig.Snapshot base = current == null ? WearDialConfig.Snapshot.DEFAULT : current;
        if (preset == null) return base;
        WearDialConfig.Snapshot updated = base.applyPreset(preset);
        WearDialConfig.BrandProfile p = updated.brandProfile();
        if (!p.carMode().disablesCarImage() && hasActiveCustomImage) {
            return new WearDialConfig.Snapshot(
                    updated.textScale(),
                    updated.revision(),
                    new WearDialConfig.BrandProfile(
                            WearDialConfig.CarMode.CUSTOM,
                            p.heroMetric(),
                            p.showEnergyBars(),
                            p.showTitle(),
                            p.minimalMeta(),
                            p.slotOrder(),
                            p.hiddenActions(),
                            p.customLabels(),
                            p.showSettings(),
                            p.ringStyle(),
                            p.ringMetric(),
                            p.roundLayout(),
                            p.squareStyle(),
                            p.squareLayout(),
                            p.rectStyle(),
                            p.rectCarView(),
                            p.capsuleStyle(),
                            p.capsuleCarView()));
        }
        return updated;
    }

    static List<WearDialConfig.RingMetric> availableRingMetrics(VehicleType vehicleType) {
        if (vehicleType != null && vehicleType.isTwoWheel()) {
            return List.of(
                    WearDialConfig.RingMetric.AUTO,
                    WearDialConfig.RingMetric.ELEC_PCT);
        }
        return List.of(
                WearDialConfig.RingMetric.AUTO,
                WearDialConfig.RingMetric.ELEC_PCT,
                WearDialConfig.RingMetric.FUEL_PCT,
                WearDialConfig.RingMetric.DUAL_ENERGY);
    }

    static WearDialConfig.RingMetric sanitizeRingMetric(
            WearDialConfig.RingMetric metric,
            VehicleType vehicleType) {
        WearDialConfig.RingMetric resolved = metric == null ? WearDialConfig.RingMetric.AUTO : metric;
        if (vehicleType != null && vehicleType.isTwoWheel()
                && (resolved == WearDialConfig.RingMetric.FUEL_PCT
                || resolved == WearDialConfig.RingMetric.DUAL_ENERGY)) {
            return WearDialConfig.RingMetric.AUTO;
        }
        return resolved;
    }

    static String describeCircularRingHint(
            PreviewFrame bezel,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RoundLayout roundLayout,
            VehicleType vehicleType) {
        WearDialConfig.RingStyle safeRing = ringStyle == null ? WearDialConfig.RingStyle.NONE : ringStyle;
        if (!safeRing.isEnabled()) {
            return "默认关闭外圈（与现有正式版 100% 一致）；开启后圆形表盘最外侧渲染动态电量/油量环。";
        }
        if (bezel != null && bezel != PreviewFrame.ROUND && bezel != PreviewFrame.PHONE_COCKPIT) {
            return "当前预览画框为「" + bezel.label + "」：圆表外圈仅在圆形手表生效，方表与手环自动应用各自的专属样式。";
        }
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();
        return switch (safeRing) {
            case ARC_270 -> "270° 开口星环：底部 90° 留白承接电量%与滑动提示；充电自动切换青绿快充态，<20% 切换琥珀预警色。";
            case DUAL_SPLIT -> twoWheel
                    ? "对称双翼电弧：两轮纯电自动映射对称双侧电量环；<20% 自动切换琥珀预警色。"
                    : "增程/插混左右双弧：左侧翡翠绿映射纯电%，右侧冰晶蓝映射燃油%（纯电车型自动对称双翼展示）。";
            case TICKS_360 -> roundLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK
                    ? "360° 精密 36 刻度环 + 首屏下弧 4 圆钮盲操（Vela Lite 轻量圆表自动平滑降级为单环保障流畅度）。"
                    : "360° 精密 36 刻度电量环（Vela Lite 轻量圆表自动平滑降级为单环以保障内存余量）。";
            case NONE -> "";
        };
    }

    static String describeSquareDialHint(
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            VehicleType vehicleType) {
        WearDialConfig.SquareStyle safeStyle = squareStyle == null ? WearDialConfig.SquareStyle.NONE : squareStyle;
        WearDialConfig.SquareLayout safeLayout = squareLayout == null ? WearDialConfig.SquareLayout.CLASSIC : squareLayout;
        if (!safeStyle.isEnabled() && safeLayout == WearDialConfig.SquareLayout.CLASSIC) {
            return "默认关闭方表流光框（与现有正式版一致）；适配 REDMI Watch 5/6、vivo WATCH GT 与华米 Bip/Active 方表。";
        }
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();
        String stylePart = switch (safeStyle) {
            case SQUIRCLE_HALO -> twoWheel
                    ? "澎湃 G2 圆角贴边外圈进度环按真实电量%顺时针环绕四边，Wear OS 息屏自动降为 1.5dp 防烧屏细框；"
                    : "澎湃 G2 圆角贴边外圈进度环（油电双能自动左电右油双 C 贴边环抱，纯电/纯油 360° 顺时针环绕），Wear OS 息屏降为 1.5dp 细框；";
            case DUAL_RAIL -> twoWheel
                    ? "左右对称双侧能量立轨映射实时电量%，低电量自动切换琥珀预警色；"
                    : "左翼翡翠绿纯电轨 + 右翼冰晶蓝燃油轨对称夹持，一眼读清增程/插混双能余量；";
            case NONE -> "保持无外框清爽边缘；";
        };
        String layoutPart = switch (safeLayout) {
            case BENTO_2X2 -> "内盘采用「上部车况 + 2×2 毛玻璃方格」首屏直控布局。";
            case HUD_DOCK -> "内盘采用「居中全景大车图 + 底部 3 键 HUD 快捷坞」座舱布局。";
            case CLASSIC -> "内盘保持经典上下分页/滚动座舱层次。";
        };
        return stylePart + layoutPart;
    }

    static String describeBandDialHint(
            PreviewFrame bezel,
            WearDialConfig.BandStyle bandStyle,
            WearDialConfig.BandCarView bandCarView,
            VehicleType vehicleType) {
        WearDialConfig.BandStyle safeStyle = bandStyle == null ? WearDialConfig.BandStyle.NONE : bandStyle;
        WearDialConfig.BandCarView safeCar = bandCarView == null ? WearDialConfig.BandCarView.STANDARD : bandCarView;
        boolean capsule = bezel == PreviewFrame.CAPSULE;
        String scopePrefix = capsule ? "【胶囊手环独立配置】" : "【窄矩手环独立配置】";
        if (!safeStyle.isEnabled() && safeCar == WearDialConfig.BandCarView.STANDARD) {
            return capsule
                    ? scopePrefix + "默认标准胶囊布局；推荐「跑道外圈环」或「上下天际弧」搭配前脸大灯特写（与窄矩手环配置互不干扰）。"
                    : scopePrefix + "默认标准窄矩布局；推荐「贴边外圈环」、「双翼能量侧轨」或「上下天际弧」（与胶囊手环配置互不干扰）。";
        }
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();
        String stylePart = switch (safeStyle) {
            case PERIMETER_RING -> capsule
                    ? (twoWheel
                            ? "贴合跑道屏上下半圆穹顶与双侧直轨的 360° 跑道外圈进度条展示实时电量%；"
                            : "贴合跑道屏上下半圆穹顶与双侧直轨的外圈进度条（油电双能自动左电右油双 C 跑道环抱，纯电/纯油 360° 顺时针环绕）；")
                    : (twoWheel
                            ? "贴合窄矩四角的 360° 圆角贴边外圈进度条展示实时电量%；"
                            : "贴合窄矩四角的圆角贴边外圈进度条（油电双能自动左电右油双 C 贴边环抱，纯电/纯油 360° 顺时针环绕）；");
            case TWIN_RAIL -> twoWheel
                    ? "加宽左右双翼纵向光轨同步映射电量%，搭配居中车名与高对比胶囊读数；"
                    : "加宽左右双翼纵向光轨（左翡翠绿纯电 + 右冰晶蓝燃油），搭配居中车名与高对比分色油电胶囊；";
            case CROWN_ARC -> twoWheel
                    ? "贴合顶部弧面的真实天际圆弧展示实时电量/快充态；"
                    : "上下对称天际圆弧（油电双能车型自动上弧翡翠绿纯电 + 下弧冰晶蓝燃油，纯电/纯油展示顶部天际圆弧）；";
            case SIDE_PILLAR -> twoWheel
                    ? "纵向液态能量立柱搭配巨字续航，零车图传输；"
                    : "纵向液态能量立柱（油电双能车型并列双柱区分电与油）搭配巨字续航；";
            case NONE -> "";
        };
        String carPart = switch (safeCar) {
            case HEADLIGHT_CROP -> "车图自动裁切前 58% 前脸与日行灯特写并柔化尾缘，窄屏辨识度提升约 1.8 倍。";
            case TOPDOWN_AERO -> "车图舞台叠加强对比流线导轨衬底，突出车身轮廓。";
            case STANDARD -> "保持完整 3/4 整车比例展示。";
        };
        return scopePrefix + stylePart + carPart;
    }

    static String carModeSegmentLabel(WearDialConfig.CarMode mode) {
        if (mode == null) return "官方车图";
        return switch (mode) {
            case AUTO -> "官方车图";
            case CUSTOM -> "相册爱车";
            case OFF -> "无车图";
        };
    }

    static WearDeviceMode resolveCarImageTransportFamily(
            WearDeviceMode deviceMode,
            List<String> connectedDevices) {
        if (deviceMode == WearDeviceMode.BLUEOS || deviceMode == WearDeviceMode.ZEPP_OS) {
            return deviceMode;
        }
        if ((deviceMode == null || deviceMode == WearDeviceMode.AUTO)
                && connectedDevices != null && !connectedDevices.isEmpty()) {
            boolean sawAny = false;
            boolean allBlueOs = true;
            boolean allZepp = true;
            for (int i = 0; i < connectedDevices.size(); i++) {
                String raw = connectedDevices.get(i);
                if (raw == null || raw.trim().isEmpty()) continue;
                sawAny = true;
                String lower = raw.toLowerCase(Locale.ROOT);
                boolean isBlueOs = lower.contains("蓝河")
                        || lower.contains("blueos")
                        || lower.contains("vivo watch")
                        || lower.contains("iqoo watch");
                boolean isZepp = lower.contains("华米")
                        || lower.contains("zepp")
                        || lower.contains("amazfit");
                if (!isBlueOs) allBlueOs = false;
                if (!isZepp) allZepp = false;
            }
            if (sawAny && allBlueOs) return WearDeviceMode.BLUEOS;
            if (sawAny && allZepp) return WearDeviceMode.ZEPP_OS;
        }
        return deviceMode == null ? WearDeviceMode.AUTO : deviceMode;
    }

    static boolean supportsWearableCarImage(
            WearDeviceMode deviceMode,
            List<String> connectedDevices) {
        return resolveCarImageTransportFamily(deviceMode, connectedDevices).supportsWearableCarImage();
    }

    static String phoneToWearSyncHint(
            WearDeviceMode deviceMode,
            List<String> connectedDevices) {
        WearDeviceMode family = resolveCarImageTransportFamily(deviceMode, connectedDevices);
        if (family == WearDeviceMode.BLUEOS) {
            return "主指标、外圈能量环与按键排序将同步至蓝河手表（车图仅在手机座舱生效）";
        }
        if (family == WearDeviceMode.ZEPP_OS) {
            return "主指标、外圈能量环与按键排序将同步至华米手表（车图仅在手机座舱生效）";
        }
        return PHONE_TO_WEAR_SYNC_HINT;
    }

    static String describeCarModeHint(WearDialConfig.CarMode mode, String brandName, boolean hasCustomImage) {
        String safeBrand = (brandName == null || brandName.isBlank()) ? "当前车型" : brandName.trim();
        WearDialConfig.CarMode active = mode == null ? WearDialConfig.CarMode.AUTO : mode;
        return switch (active) {
            case OFF -> "关闭车图后切换居中大数字仪表，并省去穿戴蓝牙车图传输。";
            case CUSTOM -> hasCustomImage
                    ? ("已启用「" + safeBrand + "」专属相册抠底车图，手机座舱与表盘同步生效。")
                    : "从相册导入爱车照片（支持透明 PNG 与纯色背景官图自动抠底）。";
            case AUTO -> "自动提取官方小组件车图；若官方原卡无车图，自动回退大数字仪表。";
        };
    }

    static String describeCarModeHint(
            StudioScope scope,
            WearDeviceMode deviceMode,
            List<String> connectedDevices,
            WearDialConfig.CarMode mode,
            String brandName,
            boolean hasCustomImage) {
        WearDeviceMode family = resolveCarImageTransportFamily(deviceMode, connectedDevices);
        if (family.supportsWearableCarImage()) {
            return describeCarModeHint(mode, brandName, hasCustomImage);
        }
        String safeBrand = (brandName == null || brandName.trim().isEmpty()) ? "当前车型" : brandName.trim();
        WearDialConfig.CarMode active = mode == null ? WearDialConfig.CarMode.AUTO : mode;
        boolean blueOs = family == WearDeviceMode.BLUEOS;
        if (scope == StudioScope.WEARABLE_DIAL) {
            return blueOs
                    ? "蓝河手表为保障与「vivo 运动健康」20B 低功耗蓝牙稳定双连，表端固定采用大数字与外圈能量环仪表（不下发车图）；此处车图设置仅在手机座舱生效。"
                    : "华米 Zepp 手表采用轻量本地伴生链路，表端固定采用大数字与外圈能量环仪表（不下发车图）；此处车图设置仅在手机座舱生效。";
        }
        if (active == WearDialConfig.CarMode.OFF) {
            return describeCarModeHint(active, brandName, hasCustomImage);
        }
        if (active == WearDialConfig.CarMode.CUSTOM) {
            if (hasCustomImage) {
                return blueOs
                        ? ("已启用「" + safeBrand + "」专属相册抠底车图（手机座舱实时生效；蓝河手表保持纯数字与能量环仪表）。")
                        : ("已启用「" + safeBrand + "」专属相册抠底车图（手机座舱实时生效；华米手表保持纯数字与能量环仪表）。");
            }
            return blueOs
                    ? "从相册导入爱车照片（支持透明 PNG 与纯色背景官图自动抠底；仅手机座舱展示，蓝河手表保持纯数字仪表）。"
                    : "从相册导入爱车照片（支持透明 PNG 与纯色背景官图自动抠底；仅手机座舱展示，华米手表保持纯数字仪表）。";
        }
        return blueOs
                ? "自动提取官方小组件车图用于手机座舱（蓝河手表为保障 20B 蓝牙稳定双连，表端固定显示大数字与外圈能量环）。"
                : "自动提取官方小组件车图用于手机座舱（华米手表固定显示大数字与外圈能量环）。";
    }

    static List<WearDialConfig.HeroMetric> availableHeroMetrics(VehicleType vehicleType) {
        if (vehicleType != null && vehicleType.isTwoWheel()) {
            return List.of(
                    WearDialConfig.HeroMetric.AUTO,
                    WearDialConfig.HeroMetric.TOTAL_KM,
                    WearDialConfig.HeroMetric.ELEC_KM,
                    WearDialConfig.HeroMetric.ELEC_PCT);
        }
        return List.of(
                WearDialConfig.HeroMetric.AUTO,
                WearDialConfig.HeroMetric.TOTAL_KM,
                WearDialConfig.HeroMetric.ELEC_PCT,
                WearDialConfig.HeroMetric.ELEC_KM,
                WearDialConfig.HeroMetric.FUEL_KM);
    }

    static WearDialConfig.HeroMetric sanitizeHeroMetric(
            WearDialConfig.HeroMetric metric,
            VehicleType vehicleType) {
        WearDialConfig.HeroMetric resolved = metric == null ? WearDialConfig.HeroMetric.AUTO : metric;
        if (vehicleType != null && vehicleType.isTwoWheel() && resolved == WearDialConfig.HeroMetric.FUEL_KM) {
            return WearDialConfig.HeroMetric.AUTO;
        }
        return resolved;
    }

    static String heroMetricPillLabel(WearDialConfig.HeroMetric metric) {
        if (metric == null) return "自动默认";
        return switch (metric) {
            case AUTO -> "自动默认";
            case TOTAL_KM -> "综合 km";
            case ELEC_KM -> "纯电 km";
            case ELEC_PCT -> "电量 %";
            case FUEL_KM -> "燃油 km";
        };
    }

    static String describeHeroMetricHint(
            WearDialConfig.HeroMetric metric,
            VehicleStatus live,
            String brandName,
            VehicleType vehicleType) {
        if (metric == null || live == null || (vehicleType != null && vehicleType.isTwoWheel())) {
            return "";
        }
        boolean hasElectric = live.electricKm() != null || live.electricPercent() != null;
        boolean hasFuel = live.fuelKm() != null || live.fuelPercent() != null;
        if (!hasElectric || !hasFuel || live.totalKm() == null) {
            return "";
        }
        String safeBrand = (brandName == null || brandName.isBlank()) ? "当前车型" : brandName.trim();
        if (metric == WearDialConfig.HeroMetric.ELEC_KM && live.electricKm() == null) {
            return "当前" + safeBrand + "官方小组件仅提供综合续航与电量%，未开放独立纯电续航里程，已自动回退显示综合续航（可改选「电量 %」主显纯电剩余）。";
        }
        if (metric == WearDialConfig.HeroMetric.FUEL_KM && live.fuelKm() == null) {
            return "当前" + safeBrand + "官方小组件仅提供综合续航与油量%，未开放独立燃油续航里程，已自动回退显示综合续航。";
        }
        return "";
    }

    static boolean isUnverifiedLynkAction(
            CarAction action,
            Map<CarAction, BrandAdapter.Control> liveControls) {
        if (action == null || !action.id.startsWith("lynk_")) return false;
        BrandAdapter.Control ctrl = liveControls == null ? null : liveControls.get(action);
        if (ctrl == null || "unknown".equals(ctrl.slotState())) return true;
        String slotLabel = ctrl.slotLabel() == null ? "" : ctrl.slotLabel().trim();
        return WearDialConfig.isReservedPlaceholderLabel(slotLabel);
    }

    static String lynkSlotOrdinalName(CarAction action) {
        if (action == null) return "槽位";
        return switch (action) {
            case LYNK_UNLOCK -> "槽位 1";
            case LYNK_WINDOW -> "槽位 2";
            case LYNK_KJCK -> "槽位 3";
            case LYNK_CCQK -> "槽位 4";
            default -> "槽位";
        };
    }

    static String resolveBaseActionLabel(
            BrandConfig brand,
            CarAction action,
            Map<CarAction, BrandAdapter.Control> liveControls) {
        if (action == null) return "";
        if (isUnverifiedLynkAction(action, liveControls)) {
            return lynkSlotOrdinalName(action) + " · 待标记识别";
        }
        CarAction canonical = brand == null ? action : brand.canonicalControlAction(action);
        BrandAdapter.Control ctrl = liveControls == null ? null : liveControls.get(action);
        if (ctrl != null && ctrl.slotLabel() != null) {
            String liveLabel = ctrl.slotLabel().trim();
            if (!liveLabel.isEmpty() && !WearDialConfig.isReservedPlaceholderLabel(liveLabel)) {
                String full = PhoneCockpitCard.expandPhoneControlSlotLabel(liveLabel, ctrl.target());
                return brand != null ? brand.vehicleType().sanitizeActionLabel(canonical, full) : full;
            }
        }
        if (brand != null && brand.controls != null && brand.controls.isIconButtons()) {
            String mapped = brand.controls.actionLabels().get(action);
            if (mapped == null || mapped.trim().isEmpty()) {
                mapped = brand.controls.actionLabels().get(canonical);
            }
            if (mapped != null && !mapped.trim().isEmpty()) {
                return brand.vehicleType().sanitizeActionLabel(canonical, mapped.trim());
            }
        }
        return brand != null ? brand.vehicleType().sanitizeActionLabel(canonical, canonical.label) : canonical.label;
    }

    static String resolveWearableActionLabel(
            BrandConfig brand,
            CarAction action,
            Map<CarAction, BrandAdapter.Control> liveControls) {
        if (action == null) return "";
        if (isUnverifiedLynkAction(action, liveControls)) {
            return lynkSlotOrdinalName(action) + " · 待标记识别";
        }
        CarAction canonical = brand == null ? action : brand.canonicalControlAction(action);
        BrandAdapter.Control ctrl = liveControls == null ? null : liveControls.get(action);
        if (ctrl != null && ctrl.slotLabel() != null) {
            String liveLabel = ctrl.slotLabel().trim();
            if (!liveLabel.isEmpty() && !WearDialConfig.isReservedPlaceholderLabel(liveLabel)) {
                return brand != null ? brand.vehicleType().sanitizeActionLabel(canonical, liveLabel) : liveLabel;
            }
        }
        if (brand != null && brand.controls != null && brand.controls.isIconButtons()) {
            String mapped = brand.controls.actionLabels().get(action);
            if (mapped == null || mapped.trim().isEmpty()) {
                mapped = brand.controls.actionLabels().get(canonical);
            }
            if (mapped != null && !mapped.trim().isEmpty()) {
                String compact = compactActionLabel(canonical, mapped.trim());
                return brand.vehicleType().sanitizeActionLabel(canonical, compact);
            }
        }
        String compact = compactActionLabel(canonical, canonical.label);
        return brand != null ? brand.vehicleType().sanitizeActionLabel(canonical, compact) : compact;
    }

    private static String compactActionLabel(CarAction action, String fallback) {
        return switch (action) {
            case WINDOW_VENT -> "窗微开";
            case WINDOW_OPEN -> "窗全开";
            case WINDOW_TOGGLE -> "车窗";
            case HEAT -> "快升温";
            case COOL -> "快降温";
            case SENTRY -> "哨兵";
            case CHARGE_PORT -> "充电口";
            case LI_WHEEL -> "方向盘热";
            default -> fallback;
        };
    }

    static String formatSlotRowTitle(
            BrandConfig brand,
            CarAction action,
            Map<CarAction, BrandAdapter.Control> liveControls,
            Map<String, String> customLabels,
            boolean overWearLimit) {
        String base = resolveBaseActionLabel(brand, action, liveControls);
        boolean unverifiedLynk = isUnverifiedLynkAction(action, liveControls);
        String custom = (!unverifiedLynk && customLabels != null && action != null)
                ? WearDialConfig.normalizeCustomLabel(customLabels.get(action.id))
                : "";
        StringBuilder sb = new StringBuilder(base);
        if (!custom.isEmpty()) {
            sb.append(" → 「").append(custom).append("」");
        }
        if (overWearLimit) {
            sb.append("（仅座舱，超出表端 5 项）");
        }
        return sb.toString();
    }

    static List<String> buildPreviewButtonLabels(
            BrandConfig brand,
            List<CarAction> order,
            Set<String> hiddenIds,
            Map<String, String> customLabels,
            Map<CarAction, BrandAdapter.Control> liveControls,
            PreviewFrame frame) {
        PreviewFrame targetFrame = frame == null ? PreviewFrame.PHONE_COCKPIT : frame;
        int maxButtons = switch (targetFrame) {
            case PHONE_COCKPIT -> MAX_COCKPIT_PREVIEW_BUTTONS;
            case CAPSULE -> 2;
            case ROUND, SQUARE, RECT -> WearDialConfig.MAX_HOME_SLOTS;
        };
        boolean compactForWearable = targetFrame != PreviewFrame.PHONE_COCKPIT;
        return buildScreenButtonLabels(
                brand, order, hiddenIds, customLabels, liveControls, maxButtons, compactForWearable);
    }

    static boolean isDraftAtDefault(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            boolean showSettings,
            List<CarAction> draftOrder,
            List<CarAction> defaultOrder,
            Set<String> hiddenIds,
            Map<String, String> customLabels) {
        return isDraftAtDefault(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta, showSettings,
                WearDialConfig.RingStyle.NONE,
                WearDialConfig.RingMetric.AUTO,
                WearDialConfig.RoundLayout.CLASSIC_STACK,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandCarView.STANDARD,
                draftOrder, defaultOrder, hiddenIds, customLabels);
    }

    static boolean isDraftAtDefault(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            boolean showSettings,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout,
            List<CarAction> draftOrder,
            List<CarAction> defaultOrder,
            Set<String> hiddenIds,
            Map<String, String> customLabels) {
        return isDraftAtDefault(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta, showSettings,
                ringStyle, ringMetric, roundLayout,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.SquareLayout.CLASSIC,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandCarView.STANDARD,
                draftOrder, defaultOrder, hiddenIds, customLabels);
    }

    static boolean isDraftAtDefault(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            boolean showSettings,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle bandStyle,
            WearDialConfig.BandCarView bandCarView,
            List<CarAction> draftOrder,
            List<CarAction> defaultOrder,
            Set<String> hiddenIds,
            Map<String, String> customLabels) {
        return isDraftAtDefault(
                scale, carMode, heroMetric, showBars, showTitle, minimalMeta, showSettings,
                ringStyle, ringMetric, roundLayout, squareStyle, squareLayout,
                bandStyle, bandCarView, bandStyle, bandCarView,
                draftOrder, defaultOrder, hiddenIds, customLabels);
    }

    static boolean isDraftAtDefault(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta,
            boolean showSettings,
            WearDialConfig.RingStyle ringStyle,
            WearDialConfig.RingMetric ringMetric,
            WearDialConfig.RoundLayout roundLayout,
            WearDialConfig.SquareStyle squareStyle,
            WearDialConfig.SquareLayout squareLayout,
            WearDialConfig.BandStyle rectStyle,
            WearDialConfig.BandCarView rectCarView,
            WearDialConfig.BandStyle capsuleStyle,
            WearDialConfig.BandCarView capsuleCarView,
            List<CarAction> draftOrder,
            List<CarAction> defaultOrder,
            Set<String> hiddenIds,
            Map<String, String> customLabels) {
        if (scale != WearDialConfig.TextScale.MEDIUM) return false;
        if (carMode != WearDialConfig.CarMode.AUTO) return false;
        if (heroMetric != WearDialConfig.HeroMetric.AUTO) return false;
        if (!showBars || !showTitle || minimalMeta || !showSettings) return false;
        if (ringStyle != null && ringStyle != WearDialConfig.RingStyle.NONE) return false;
        if (ringMetric != null && ringMetric != WearDialConfig.RingMetric.AUTO) return false;
        if (roundLayout != null && roundLayout != WearDialConfig.RoundLayout.CLASSIC_STACK) return false;
        if (squareStyle != null && squareStyle != WearDialConfig.SquareStyle.NONE) return false;
        if (squareLayout != null && squareLayout != WearDialConfig.SquareLayout.CLASSIC) return false;
        if (rectStyle != null && rectStyle != WearDialConfig.BandStyle.NONE) return false;
        if (rectCarView != null && rectCarView != WearDialConfig.BandCarView.STANDARD) return false;
        if (capsuleStyle != null && capsuleStyle != WearDialConfig.BandStyle.NONE) return false;
        if (capsuleCarView != null && capsuleCarView != WearDialConfig.BandCarView.STANDARD) return false;
        if (hiddenIds != null && !hiddenIds.isEmpty()) return false;
        if (customLabels != null && !customLabels.isEmpty()) return false;
        if (draftOrder != null && defaultOrder != null && !draftOrder.equals(defaultOrder)) return false;
        return true;
    }

    static String formatRearPreviewBadge(
            boolean hasHardwareRearDisplay,
            int rearDisplayId,
            boolean cardEnabled) {
        if (hasHardwareRearDisplay && rearDisplayId > 0) {
            return cardEnabled
                    ? ("已识别背屏 #" + rearDisplayId + " · 保存后实时投递")
                    : ("已识别背屏 #" + rearDisplayId + " · 常驻卡未开启");
        }
        return cardEnabled
                ? "妙享背屏就绪 · 保存后实时投递"
                : "常驻背屏车控卡未开启";
    }

    static String formatRearPreviewHeroLine(
            String heroNum,
            String heroUnit,
            boolean showBars,
            int evPct,
            int fuelPct) {
        return formatRearPreviewHeroLine(heroNum, heroUnit, showBars, evPct, fuelPct, fuelPct > 0);
    }

    static String formatRearPreviewHeroLine(
            String heroNum,
            String heroUnit,
            boolean showBars,
            int evPct,
            int fuelPct,
            boolean hasFuelChannel) {
        String num = (heroNum == null || heroNum.trim().isEmpty()) ? "--" : heroNum.trim();
        String unit = heroUnit == null ? "" : heroUnit.trim();
        String base = unit.isEmpty() ? num : (num + " " + unit);
        if (evPct > 0 && fuelPct > 0) {
            return unit.contains("%")
                    ? (base + " · 油" + fuelPct + "%")
                    : (base + " · 电" + evPct + "% 油" + fuelPct + "%");
        }
        if (!unit.contains("%")) {
            if (fuelPct > 0) {
                return base + " · 油" + fuelPct + "%";
            }
            if (evPct > 0) {
                return hasFuelChannel
                        ? (base + " · 电" + evPct + "%")
                        : (base + " · " + evPct + "%");
            }
        }
        return base;
    }

    static String formatOnlineSyncBadge(List<String> connectedDevices, boolean hasActiveSession) {
        return formatOnlineSyncBadge(connectedDevices, hasActiveSession, "");
    }

    static String formatOnlineSyncBadge(List<String> connectedDevices, boolean hasActiveSession, String wearStatus) {
        String peer = firstCleanDeviceLabel(connectedDevices);
        if (hasActiveSession) {
            if (!peer.isEmpty()) {
                return "座舱实时生效 · 表端在线（" + peer + "）";
            }
            return "座舱实时生效 · 穿戴表端在线";
        }
        if (!peer.isEmpty()) {
            if (isWearAppMissingStatus(wearStatus)) {
                return "座舱实时生效 · 表端未装腕上车控（安装后同步）";
            }
            if (isWearAuthPendingStatus(wearStatus)) {
                return "座舱实时生效 · 待授权穿戴通信后同步";
            }
            return "座舱实时生效 · 待打开腕上车控握手后同步";
        }
        return "座舱实时生效 · 表端连接后自动同步";
    }

    static String buildSaveReceipt(List<String> connectedDevices, boolean hasActiveSession) {
        return buildSaveReceipt(connectedDevices, hasActiveSession, "");
    }

    static String buildSaveReceipt(List<String> connectedDevices, boolean hasActiveSession, String wearStatus) {
        String peer = firstCleanDeviceLabel(connectedDevices);
        if (hasActiveSession) {
            if (!peer.isEmpty()) {
                return "已保存，已同步至手机座舱与 " + peer;
            }
            return "已保存，已同步至手机座舱与穿戴设备";
        }
        if (!peer.isEmpty()) {
            if (isWearAppMissingStatus(wearStatus)) {
                return "已保存至手机座舱（穿戴端未检测到腕上车控，安装打开后自动同步）";
            }
            if (isWearAuthPendingStatus(wearStatus)) {
                return "已保存至手机座舱（穿戴端授权并打开腕上车控后自动同步）";
            }
            return "已保存至手机座舱（打开穿戴端腕上车控后自动同步）";
        }
        return "已保存至手机座舱（穿戴设备连接后自动同步）";
    }

    private static boolean isWearAppMissingStatus(String wearStatus) {
        if (wearStatus == null || wearStatus.isEmpty()) return false;
        return wearStatus.contains("未检测到腕上车控") || wearStatus.contains("AppNotInstalled");
    }

    private static boolean isWearAuthPendingStatus(String wearStatus) {
        if (wearStatus == null || wearStatus.isEmpty()) return false;
        return wearStatus.contains("请授权设备通信");
    }

    private static String firstCleanDeviceLabel(List<String> connectedDevices) {
        if (connectedDevices == null || connectedDevices.isEmpty()) return "";
        for (String item : connectedDevices) {
            if (item == null) continue;
            String trimmed = item.trim();
            if (trimmed.isEmpty()) continue;
            int newline = trimmed.indexOf('\n');
            if (newline >= 0) trimmed = trimmed.substring(0, newline).trim();
            if (trimmed.length() > 18) {
                trimmed = trimmed.substring(0, 17) + "…";
            }
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    static final class CapsuleControlLayoutSpec {
        private final int shownCount;
        private final float buttonHeight;
        private final float verticalGap;
        private final float totalHeight;
        private final float startOffsetY;
        private final float cornerRadius;
        private final float orbDiameter;
        private final float orbMarginLeft;
        private final float labelBaseDp;

        CapsuleControlLayoutSpec(
                int shownCount,
                float buttonHeight,
                float verticalGap,
                float totalHeight,
                float startOffsetY,
                float cornerRadius,
                float orbDiameter,
                float orbMarginLeft,
                float labelBaseDp) {
            this.shownCount = shownCount;
            this.buttonHeight = buttonHeight;
            this.verticalGap = verticalGap;
            this.totalHeight = totalHeight;
            this.startOffsetY = startOffsetY;
            this.cornerRadius = cornerRadius;
            this.orbDiameter = orbDiameter;
            this.orbMarginLeft = orbMarginLeft;
            this.labelBaseDp = labelBaseDp;
        }

        int shownCount() {
            return shownCount;
        }

        float buttonHeight() {
            return buttonHeight;
        }

        float verticalGap() {
            return verticalGap;
        }

        float totalHeight() {
            return totalHeight;
        }

        float startOffsetY() {
            return startOffsetY;
        }

        float cornerRadius() {
            return cornerRadius;
        }

        float orbDiameter() {
            return orbDiameter;
        }

        float orbMarginLeft() {
            return orbMarginLeft;
        }

        float labelTextSize(float scaleFactor, float density) {
            float d = density > 0f ? density : 1f;
            float safeScale = Math.max(0.85f, Math.min(1.22f, scaleFactor));
            float raw = labelBaseDp * d * safeScale;
            float maxByHeight = Math.max(6.2f * d, buttonHeight * 0.48f);
            return Math.min(maxByHeight, raw);
        }
    }

    static CapsuleControlLayoutSpec resolveCapsuleControlLayout(
            int buttonCount,
            float availGridH,
            float density) {
        float d = density > 0f ? density : 1f;
        int shown = Math.min(5, Math.max(0, buttonCount));
        if (shown == 0) {
            return new CapsuleControlLayoutSpec(0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 7.8f);
        }
        float safeAvailH = Math.max(20f * d, availGridH);
        final float targetMaxH;
        final float gap;
        final float baseLabelDp;
        if (shown <= 2) {
            targetMaxH = 24.5f * d;
            gap = 4.0f * d;
            baseLabelDp = 8.6f;
        } else if (shown == 3) {
            targetMaxH = 22.0f * d;
            gap = 3.5f * d;
            baseLabelDp = 8.4f;
        } else if (shown == 4) {
            targetMaxH = 18.6f * d;
            gap = 2.9f * d;
            baseLabelDp = 7.8f;
        } else {
            targetMaxH = 15.2f * d;
            gap = 2.3f * d;
            baseLabelDp = 7.1f;
        }
        float fitH = (safeAvailH - Math.max(0, shown - 1) * gap) / shown;
        float btnH = Math.max(11.0f * d, Math.min(targetMaxH, fitH));
        float totalH = shown * btnH + Math.max(0, shown - 1) * gap;
        float startOffsetY = Math.max(0f, (safeAvailH - totalH) / 2f);
        float cornerRadius = btnH * 0.43f;
        float orbDiameter = Math.min(btnH - 3.6f * d, Math.max(7.2f * d, btnH * 0.58f));
        float orbMarginLeft = Math.max(2.6f * d, btnH * 0.16f);
        return new CapsuleControlLayoutSpec(
                shown,
                btnH,
                gap,
                totalH,
                startOffsetY,
                cornerRadius,
                orbDiameter,
                orbMarginLeft,
                baseLabelDp);
    }
}
