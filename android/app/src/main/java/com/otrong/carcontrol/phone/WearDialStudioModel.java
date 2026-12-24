package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, deterministic JVM view-model &amp; interaction policy for {@link WearDialStudioDialog}.
 *
 * <p>Centralizes preview-viewport routing, preset active-state matching, custom-car-image protection
 * across presets, two-wheel/four-wheel hero-metric filtering, Lynk unverified-slot sanitization,
 * draft-default detection, and multi-end save sync receipts.
 */
final class WearDialStudioModel {

    enum EntrySource {
        COCKPIT,
        WEARABLE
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

    private static final int MAX_COCKPIT_PREVIEW_BUTTONS = 6;

    private WearDialStudioModel() {}

    /**
     * Resolves which {@link WearDialConfig.Preset} matches the current draft parameters, or
     * {@code null} when the user has customized an arbitrary combination.
     *
     * <p>Note: {@link WearDialConfig.Preset#CLASSIC} matches both {@link WearDialConfig.CarMode#AUTO}
     * and {@link WearDialConfig.CarMode#CUSTOM} so importing an album car photo still highlights
     * "经典图文" when typography, hero metric, bars, and status density follow the classic layout.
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

    /**
     * Applies a quick preset while protecting an active custom car image: choosing
     * {@link WearDialConfig.Preset#CLASSIC} keeps {@link WearDialConfig.CarMode#CUSTOM} whenever
     * the vehicle already has an imported custom car photo in this session or saved on disk.
     */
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
        BrandAdapter.Control ctrl = liveControls == null ? null : liveControls.get(action);
        if (ctrl != null && ctrl.slotLabel() != null) {
            String liveLabel = ctrl.slotLabel().trim();
            if (!liveLabel.isEmpty() && !WearDialConfig.isReservedPlaceholderLabel(liveLabel)) {
                return brand != null ? brand.vehicleType().sanitizeActionLabel(action, liveLabel) : liveLabel;
            }
        }
        if (brand != null && brand.controls != null && brand.controls.isIconButtons()) {
            String mapped = brand.controls.actionLabels().get(action);
            if (mapped != null && !mapped.trim().isEmpty()) {
                String compact = compactActionLabel(action, mapped.trim());
                return brand.vehicleType().sanitizeActionLabel(action, compact);
            }
        }
        String compact = compactActionLabel(action, action.label);
        return brand != null ? brand.vehicleType().sanitizeActionLabel(action, compact) : compact;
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
     *
     * <p>Never leaks internal Lynk identifiers ({@code ccqk} / {@code kjck}); skips unverified Lynk
     * slots whenever at least one verified slot is enabled, and falls back to {@code "待标记"} if
     * all slots are unverified.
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
                if (unverified && hasAnyVerifiedEnabled) {
                    continue;
                }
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
