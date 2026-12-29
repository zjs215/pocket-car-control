package com.otrong.carcontrol.phone;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-local, in-memory vehicle telemetry and control simulator for Demo Mode.
 *
 * <p>Guarantees zero real-car side effects: never touches {@link GalaxyWidgets},
 * {@link ActionRouter}, {@link WearLink}, or persistent control authorization.
 */
final class DemoVehicleSimulator {

    enum Preset {
        PARKED_FULL("驻车满电"),
        FAST_CHARGING("快充补能"),
        HYBRID_DUAL("增程双能"),
        DEPARTURE_ALERT("未锁微开");

        final String label;

        Preset(String label) {
            this.label = label;
        }
    }

    private Preset preset = Preset.PARKED_FULL;
    private boolean locked = true;
    private boolean climateOn = false;
    private boolean windowVented = false;
    private boolean trunkOpen = false;
    private boolean charging = false;
    private int chargeRemainingMinutes = 28;
    private Integer electricKm = 468;
    private Integer electricPercent = 86;
    private Integer fuelKm = null;
    private Integer fuelPercent = null;
    private String transientBanner = "";
    private long simulatedRevision = 1L;
    private long simulatedUpdatedAtMs = System.currentTimeMillis();

    DemoVehicleSimulator() {
        applyPreset(Preset.PARKED_FULL, System.currentTimeMillis());
    }

    static boolean shouldShowInlineOnHome(boolean demoRequested, boolean hasBoundRealWidget) {
        return demoRequested && !hasBoundRealWidget;
    }

    Preset currentPreset() {
        return preset;
    }

    boolean isLocked() {
        return locked;
    }

    boolean isClimateOn() {
        return climateOn;
    }

    boolean isWindowVented() {
        return windowVented;
    }

    boolean isTrunkOpen() {
        return trunkOpen;
    }

    void applyPreset(Preset target, long nowMs) {
        this.preset = target == null ? Preset.PARKED_FULL : target;
        this.transientBanner = "";
        this.simulatedRevision++;
        this.simulatedUpdatedAtMs = Math.max(1L, nowMs);
        switch (this.preset) {
            case PARKED_FULL -> {
                locked = true;
                climateOn = false;
                windowVented = false;
                trunkOpen = false;
                charging = false;
                electricKm = 468;
                electricPercent = 86;
                fuelKm = null;
                fuelPercent = null;
            }
            case FAST_CHARGING -> {
                locked = true;
                climateOn = true;
                windowVented = false;
                trunkOpen = false;
                charging = true;
                chargeRemainingMinutes = 28;
                electricKm = 295;
                electricPercent = 54;
                fuelKm = null;
                fuelPercent = null;
            }
            case HYBRID_DUAL -> {
                locked = true;
                climateOn = false;
                windowVented = false;
                trunkOpen = false;
                charging = false;
                electricKm = 185;
                electricPercent = 72;
                fuelKm = 740;
                fuelPercent = 68;
            }
            case DEPARTURE_ALERT -> {
                locked = false;
                climateOn = false;
                windowVented = true;
                trunkOpen = false;
                charging = false;
                electricKm = 96;
                electricPercent = 19;
                fuelKm = null;
                fuelPercent = null;
            }
        }
    }

    String simulateRefresh(long nowMs) {
        this.simulatedRevision++;
        this.simulatedUpdatedAtMs = Math.max(1L, nowMs);
        this.transientBanner = "";
        if (charging && electricPercent != null && electricPercent < 100) {
            electricPercent = Math.min(100, electricPercent + 2);
            if (electricKm != null) electricKm += 11;
            chargeRemainingMinutes = Math.max(1, chargeRemainingMinutes - 2);
            return "【演示模拟】已刷新快充车况，电量升至 " + electricPercent + "%（不会触发实车通信）";
        }
        return "【演示模拟】已同步虚拟座驾最新车况（不会触发实车通信）";
    }

    String simulateTileTap(BrandConfig brand, CarAction slotAction, long nowMs) {
        if (slotAction == null) return "";
        this.simulatedRevision++;
        this.simulatedUpdatedAtMs = Math.max(1L, nowMs);
        this.transientBanner = "";
        CarAction semantic = resolveSemanticAction(brand, slotAction);
        String actionSummary;
        switch (semantic) {
            case LOCK, UNLOCK -> {
                locked = !locked;
                actionSummary = locked ? "车辆已模拟上锁" : "车辆已模拟解锁";
            }
            case CLIMATE, CLIMATE_TOGGLE, HEAT, COOL, DEFROST, PURIFY -> {
                climateOn = !climateOn;
                actionSummary = climateOn ? "座舱空调已模拟开启（22°C）" : "座舱空调已模拟关闭";
            }
            case WINDOW_VENT, WINDOW_OPEN, WINDOW_TOGGLE, SUNROOF -> {
                windowVented = !windowVented;
                actionSummary = windowVented ? "车窗微开透气已模拟开启" : "全车车窗已模拟关闭";
            }
            case TRUNK -> {
                trunkOpen = !trunkOpen;
                actionSummary = trunkOpen ? "电动尾门已模拟开启" : "电动尾门已模拟关闭";
            }
            case FIND -> {
                transientBanner = "闪灯鸣笛寻车中";
                actionSummary = "已模拟触发闪灯鸣笛寻车";
            }
            case SENTRY -> {
                transientBanner = "哨兵模式守护中";
                actionSummary = "已模拟切换哨兵守护状态";
            }
            case CHARGE_PORT -> {
                charging = !charging;
                actionSummary = charging ? "充电口已模拟插枪快充" : "充电口已模拟结束充电";
            }
            default -> {
                transientBanner = semantic.label + "已响应";
                actionSummary = "已模拟执行「" + semantic.label + "」";
            }
        }
        return "【演示模拟】" + actionSummary + " · 未发送任何实车指令";
    }

    VehicleStatus buildVehicleStatus() {
        Integer totalKm = null;
        if (electricKm != null && fuelKm != null) {
            totalKm = electricKm + fuelKm;
        } else if (electricKm != null) {
            totalKm = electricKm;
        } else if (fuelKm != null) {
            totalKm = fuelKm;
        }
        return new VehicleStatus(
                totalKm,
                electricKm,
                fuelKm,
                electricPercent,
                fuelPercent,
                composeMotionText(),
                simulatedUpdatedAtMs,
                "演示模拟");
    }

    private String composeMotionText() {
        List<String> parts = new java.util.ArrayList<>(3);
        if (charging) {
            parts.add("充电中 · 快充 · " + chargeRemainingMinutes + "分钟后充满");
        } else {
            parts.add(locked ? "已上锁" : "未锁车");
        }
        if (windowVented) parts.add("车窗未关");
        if (trunkOpen) parts.add("尾门已开");
        if (climateOn && !charging) parts.add("空调 22°C");
        if (!transientBanner.isEmpty()) parts.add(transientBanner);
        return String.join(" · ", parts);
    }

    Map<CarAction, BrandAdapter.Control> buildSimulatedControls(BrandConfig brand) {
        BrandConfig active = brand == null ? BrandConfig.GALAXY : brand;
        if (active.readOnly()) return Map.of();
        Map<CarAction, BrandAdapter.Control> map = new LinkedHashMap<>();
        if (active == BrandConfig.LYNKCO) {
            putLynkControl(map, CarAction.LYNK_UNLOCK, "slot1",
                    locked ? LynkWidgetIcons.Kind.CLOSED_LOCK : LynkWidgetIcons.Kind.OPEN_LOCK,
                    locked ? ControlDirection.UNLOCK : ControlDirection.LOCK,
                    locked ? "" : "on");
            putLynkControl(map, CarAction.LYNK_WINDOW, "slot2",
                    LynkWidgetIcons.Kind.WINDOW_VENT,
                    windowVented ? ControlDirection.CLOSE : ControlDirection.OPEN,
                    windowVented ? "on" : "off");
            putLynkControl(map, CarAction.LYNK_KJCK, "slot3",
                    LynkWidgetIcons.Kind.CLIMATE,
                    climateOn ? ControlDirection.CLOSE : ControlDirection.OPEN,
                    climateOn ? "on" : "off");
            putLynkControl(map, CarAction.LYNK_CCQK, "slot4",
                    LynkWidgetIcons.Kind.FIND,
                    null,
                    "");
            return Collections.unmodifiableMap(map);
        }

        putStandardControl(map, active, CarAction.LOCK, "demo_lock",
                locked ? WidgetTree.LOCKED : WidgetTree.UNLOCKED,
                locked ? ControlDirection.UNLOCK : ControlDirection.LOCK,
                locked ? "off" : "on",
                locked ? "解锁" : "上锁");
        putStandardControl(map, active, CarAction.CLIMATE, "demo_climate",
                "",
                climateOn ? ControlDirection.CLOSE : ControlDirection.OPEN,
                climateOn ? "on" : "off",
                "空调");
        putStandardControl(map, active, CarAction.WINDOW_VENT, "demo_window",
                "",
                windowVented ? ControlDirection.CLOSE : ControlDirection.OPEN,
                windowVented ? "on" : "off",
                windowVented ? "关窗" : "车窗微开");
        putStandardControl(map, active, CarAction.TRUNK, "demo_trunk",
                "",
                trunkOpen ? ControlDirection.CLOSE : ControlDirection.OPEN,
                trunkOpen ? "on" : "off",
                "后备箱");
        putStandardControl(map, active, CarAction.FIND, "demo_find",
                "",
                null,
                "",
                "寻车");
        return Collections.unmodifiableMap(map);
    }

    PhoneCockpitCard.Model compileCockpitModel(BrandConfig brand,
                                               String vehicleName,
                                               WearDialConfig.Snapshot dialSnapshot) {
        BrandConfig active = brand == null ? BrandConfig.GALAXY : brand;
        String baseTitle = (vehicleName == null || vehicleName.isBlank()) ? active.name : vehicleName.trim();
        String demoTitle = baseTitle + " · 虚拟演示";
        Map<CarAction, BrandAdapter.Control> controls = buildSimulatedControls(active);
        return PhoneCockpitCard.compileModel(
                active,
                demoTitle,
                buildVehicleStatus(),
                dialSnapshot == null ? WearDialConfig.Snapshot.DEFAULT : dialSnapshot,
                controls,
                true,
                false,
                true);
    }

    private void putStandardControl(Map<CarAction, BrandAdapter.Control> out,
                                    BrandConfig brand,
                                    CarAction action,
                                    String slot,
                                    String lockState,
                                    ControlDirection dir,
                                    String slotState,
                                    String label) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                brand.brand, -999, simulatedRevision, slot, "demo:" + action.id,
                label, lockState, dir, null, simulatedRevision);
        out.put(action, new BrandAdapter.Control(target, "", slotState, label, dir, dir == null));
    }

    private void putLynkControl(Map<CarAction, BrandAdapter.Control> out,
                                CarAction lynkSlot,
                                String slot,
                                LynkWidgetIcons.Kind icon,
                                ControlDirection dir,
                                String slotState) {
        String shortLabel = BrandAdapter.Target.lynkShortLabel(BrandAdapter.Target.lynkCategory(icon), dir);
        BrandAdapter.Target target = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, -999, simulatedRevision, slot, "demo:" + lynkSlot.id,
                shortLabel, "", dir, icon, simulatedRevision);
        out.put(lynkSlot, new BrandAdapter.Control(target, "", slotState, shortLabel, dir, dir == null));
    }

    private static CarAction resolveSemanticAction(BrandConfig brand, CarAction slotAction) {
        if (brand == BrandConfig.LYNKCO || slotAction.id.startsWith("lynk_")) {
            return switch (slotAction) {
                case LYNK_UNLOCK -> CarAction.LOCK;
                case LYNK_WINDOW -> CarAction.WINDOW_VENT;
                case LYNK_KJCK -> CarAction.CLIMATE;
                case LYNK_CCQK -> CarAction.FIND;
                default -> slotAction;
            };
        }
        return slotAction;
    }
}
