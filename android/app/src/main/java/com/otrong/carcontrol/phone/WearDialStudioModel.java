package com.otrong.carcontrol.phone;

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
 * filtering, auto-matched wearable bezel routing, side-by-side dual-screen wearable preview
 * compilation ({@code 第 1 屏 · 车况主屏} + {@code 第 2 屏 · 车控副屏}), interactive canvas hotspot
 * targeting, Screen 1 / Screen 2 control-slot visual grouping, preset matching, custom-car-image
 * protection, two-wheel/four-wheel hero-metric filtering, Lynk unverified-slot sanitization, and
 * honest wearable session sync receipts.
 */
final class WearDialStudioModel {

    static final String PHONE_TO_WEAR_SYNC_HINT = "车图、主指标与按键排序将同步应用至穿戴端";
    static final String INTERACTIVE_HOTSPOT_CAPTION = "轻点画面元素可快速跳转对应设置";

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
        CONTROL_SLOTS,
        WEAR_SETTINGS,
        REAR_SLOT_0,
        REAR_SLOT_1,
        REAR_SLOT_2
    }

    enum PreviewFrame {
        PHONE_COCKPIT("手机座舱"),
        ROUND("圆表"),
        SQUARE("方表"),
        RECT("手环"),
        CAPSULE("胶囊");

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

        static PreviewFrame resolveWearableBezel(WearDeviceMode mode, List<String> connectedDevices) {
            if (connectedDevices != null) {
                for (String raw : connectedDevices) {
                    if (raw == null || raw.isBlank()) continue;
                    String lower = raw.toLowerCase(Locale.ROOT);
                    if (lower.contains("胶囊")) {
                        return CAPSULE;
                    }
                    if (lower.contains("手环") || lower.contains("band")) {
                        return RECT;
                    }
                    boolean huaweiDevice = mode == WearDeviceMode.HUAWEI
                            || lower.contains("huawei")
                            || lower.contains("华为");
                    if (huaweiDevice) {
                        if (lower.contains("fit") || lower.contains("watch d") || lower.contains("方表")) {
                            return SQUARE;
                        }
                        return ROUND;
                    }
                    if (lower.contains("方表")
                            || lower.contains("bip")
                            || lower.contains("active 2 square")
                            || lower.contains("watch gt")
                            || lower.contains("redmi watch")) {
                        return SQUARE;
                    }
                    if (lower.contains("圆表") || lower.contains("watch")) {
                        return ROUND;
                    }
                }
            }
            return defaultFor(EntrySource.WEARABLE, mode);
        }

        String viewportCaption() {
            if (this == PHONE_COCKPIT) {
                return "预览视口：手机原生座舱（仅切换预览画框）";
            }
            return "预览视口：" + label + "（表端按真机屏幕自动适配）";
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
        WEAR_SPACE_LAYOUT,
        CAR_IMAGE,
        HERO_METRIC,
        CONTROL_SLOTS,
        VEHICLE_TITLE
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
            case VEHICLE_NAME, CONTROL_SLOTS, REAR_SLOT_0, REAR_SLOT_1, REAR_SLOT_2 -> StudioTab.CONTROLS;
            case HERO_METRIC, CAR_IMAGE, WEAR_SETTINGS -> StudioTab.VISUAL;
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
                case WEAR_PRESET_TYPOGRAPHY, WEAR_SPACE_LAYOUT -> safeScope == StudioScope.WEARABLE_DIAL;
                case CAR_IMAGE, HERO_METRIC -> true;
                case REAR_QUICK_SLOTS, CONTROL_SLOTS, VEHICLE_TITLE -> false;
            };
        }
        return switch (card) {
            case REAR_QUICK_SLOTS -> rearScreenSupported && safeScope == StudioScope.REAR_SCREEN;
            case CONTROL_SLOTS -> safeScope == StudioScope.PHONE_COCKPIT || safeScope == StudioScope.WEARABLE_DIAL;
            case VEHICLE_TITLE -> true;
            case PHONE_SYNC_HINT, REAR_SCREEN_VISUAL, WEAR_PRESET_TYPOGRAPHY,
                    WEAR_SPACE_LAYOUT, CAR_IMAGE, HERO_METRIC -> false;
        };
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
        if (bezel == PreviewFrame.CAPSULE) {
            return true;
        }
        if (mode == WearDeviceMode.ANDROID_WATCH) {
            return true;
        }
        return bandTwoPage;
    }

    /**
     * Computes how many quick-action buttons fit on Wearable Screen 1 above the fold.
     * In dedicated two-page mode ({@code twoPageLayout == true}), Screen 1 is pure telemetry + car
     * artwork ({@code 0} buttons) and all wearable buttons live cleanly on Screen 2.
     * In single-page vertical scroll mode ({@code twoPageLayout == false}), Screen 1 displays the
     * top quick row above the fold while scrolling down reveals the remaining Screen 2 controls.
     */
    static int firstScreenQuickSlotCapacity(
            PreviewFrame bezel,
            boolean twoPageLayout,
            boolean showCar,
            boolean showBars) {
        if (twoPageLayout) {
            return 0;
        }
        PreviewFrame target = (bezel == null || bezel == PreviewFrame.PHONE_COCKPIT)
                ? PreviewFrame.RECT : bezel;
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
        PreviewFrame safeBezel = (bezel == null || bezel == PreviewFrame.PHONE_COCKPIT)
                ? PreviewFrame.RECT : bezel;
        boolean twoPage = effectiveWearTwoPageLayout(deviceMode, safeBezel, bandTwoPage);
        List<String> fullWearButtons = buildWearableScreenButtonLabels(
                brand,
                order,
                hiddenIds,
                customLabels,
                liveControls,
                safeBezel == PreviewFrame.CAPSULE ? MAX_CAPSULE_TWO_PAGE_BUTTONS : WearDialConfig.MAX_HOME_SLOTS);

        if (twoPage) {
            return new DualScreenPreviewSpec(
                    true,
                    "第 1 屏 · 车况主屏",
                    "第 2 屏 · 车控副屏",
                    "双屏分页 · 上下滑动切换车况与车控",
                    List.of(),
                    fullWearButtons);
        }

        int quickCap = firstScreenQuickSlotCapacity(safeBezel, false, showCar, showBars);
        int splitIndex = Math.min(quickCap, fullWearButtons.size());
        List<String> screen1Quick = List.copyOf(fullWearButtons.subList(0, splitIndex));
        List<String> screen2Controls = splitIndex < fullWearButtons.size()
                ? List.copyOf(fullWearButtons.subList(splitIndex, fullWearButtons.size()))
                : fullWearButtons;
        return new DualScreenPreviewSpec(
                false,
                "第 1 屏 · 首屏快捷",
                "第 2 屏 · 下滑控车",
                "单屏滚动 · 首屏看车况与快捷，下滑展开副屏按键",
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
                    labels.add(!custom.isEmpty() ? custom : resolveBaseActionLabel(brand, action, liveControls));
                }
                if (labels.size() >= maxButtons) break;
            }
        }
        if (labels.isEmpty()) {
            VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
            List<String> defaults = vType.isTwoWheel()
                    ? List.of("车锁", "电驱启停", "开座桶", "寻车")
                    : List.of("车锁", "空调", "窗微开", "后备箱");
            for (int i = 0; i < Math.min(maxButtons, defaults.size()); i++) {
                labels.add(defaults.get(i));
            }
        }
        return List.copyOf(labels);
    }

    /**
     * Resolves which {@link WearDialConfig.Preset} matches the current draft parameters, or
     * {@code null} when the user has customized an arbitrary combination.
     */
    static WearDialConfig.Preset matchingPreset(
            WearDialConfig.TextScale scale,
            WearDialConfig.CarMode carMode,
            WearDialConfig.HeroMetric heroMetric,
            boolean showBars,
            boolean showTitle,
            boolean minimalMeta) {
        WearDialConfig.TextScale s = scale == null ? WearDialConfig.TextScale.MEDIUM : scale;
        WearDialConfig.CarMode car = carMode == null ? WearDialConfig.CarMode.AUTO : carMode;
        WearDialConfig.HeroMetric hero = heroMetric == null ? WearDialConfig.HeroMetric.AUTO : heroMetric;
        if (hero != WearDialConfig.HeroMetric.AUTO) {
            return null;
        }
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

    static String presetStatusText(WearDialConfig.Preset matched) {
        return matched == null ? "当前：自定义组合" : ("当前：" + matched.title);
    }

    static WearDialConfig.Snapshot applyPresetPreservingCustomCar(
            WearDialConfig.Snapshot current,
            WearDialConfig.Preset preset,
            boolean hasActiveCustomImage) {
        WearDialConfig.Snapshot base = current == null ? WearDialConfig.Snapshot.DEFAULT : current;
        if (preset == null) return base;
        WearDialConfig.Snapshot updated = base.applyPreset(preset);
        if (preset == WearDialConfig.Preset.CLASSIC && hasActiveCustomImage) {
            WearDialConfig.BrandProfile p = updated.brandProfile();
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
                            p.showSettings()));
        }
        return updated;
    }

    static String carModeSegmentLabel(WearDialConfig.CarMode mode) {
        if (mode == null) return "官方车图";
        return switch (mode) {
            case AUTO -> "官方车图";
            case CUSTOM -> "相册爱车";
            case OFF -> "无车图";
        };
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

    /**
     * Builds the real-time button labels rendered inside the pinned studio preview canvas.
     */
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
        return buildWearableScreenButtonLabels(brand, order, hiddenIds, customLabels, liveControls, maxButtons);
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
        if (scale != WearDialConfig.TextScale.MEDIUM) return false;
        if (carMode != WearDialConfig.CarMode.AUTO) return false;
        if (heroMetric != WearDialConfig.HeroMetric.AUTO) return false;
        if (!showBars || !showTitle || minimalMeta || !showSettings) return false;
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
        String num = (heroNum == null || heroNum.trim().isEmpty()) ? "--" : heroNum.trim();
        String unit = heroUnit == null ? "" : heroUnit.trim();
        String base = unit.isEmpty() ? num : (num + " " + unit);
        if (showBars && !unit.contains("%")) {
            int primaryPct = evPct > 0 ? evPct : fuelPct;
            if (primaryPct > 0) {
                return base + " · " + primaryPct + "%";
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
}
