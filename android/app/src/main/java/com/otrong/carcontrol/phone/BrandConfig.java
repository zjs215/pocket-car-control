package com.otrong.carcontrol.phone;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Resource and host identities for the supported official widgets. */
final class BrandConfig {
    enum Brand { GALAXY, LYNKCO, GEELY, ZEEKR, EXTERNAL }
    enum SlotMode { DYNAMIC, CONFIGURABLE }
    static final String GALAXY_NAMESPACE = "GALAXY_V1";
    /** Explicit registry for built-in brand IDs known to emit meaningless periodic background redraws. */
    static final Set<String> BUILTIN_PERIODIC_REDRAW_NOISE_IDS = Set.of();
    static final BrandConfig GALAXY = new BrandConfig(Brand.GALAXY);
    static final BrandConfig LYNKCO = new BrandConfig(Brand.LYNKCO);
    static final BrandConfig GEELY = new BrandConfig(Brand.GEELY);
    static final BrandConfig ZEEKR = new BrandConfig(Brand.ZEEKR);
    final Brand brand;
    final String id;
    final BrandPack pack;
    final LiAuto.Profile controls;
    final OwnerButtons ownerButtons;
    boolean external() { return pack != null; }

    VehicleType vehicleType() {
        return pack == null ? VehicleType.CAR : pack.vehicleType();
    }

    boolean isTwoWheel() {
        return vehicleType() == VehicleType.TWO_WHEEL;
    }

    boolean isPureFuelTwoWheel() {
        return pack != null && pack.isPureFuelTwoWheel();
    }

    boolean usesFuelTwoWheelPresentation(VehicleStatus reading) {
        return pack != null && pack.usesFuelTwoWheelPresentation(reading);
    }

    LiAuto.DoubleTapConfirm doubleTapConfirm() {
        if (controls == null || !controls.isIconButtons()) return null;
        if (controls.doubleTapConfirm() != null) return controls.doubleTapConfirm();
        if ("XPENG".equals(id)
                && controls.actionLabels().containsKey(CarAction.TRUNK)
                && !controls.requiresOverlayConfirm(CarAction.TRUNK)) {
            return LiAuto.DoubleTapConfirm.xpengDefault();
        }
        if ("XIAOMI".equals(id)) {
            Set<CarAction> defaults = EnumSet.noneOf(CarAction.class);
            for (CarAction candidate : List.of(CarAction.TRUNK, CarAction.LI_FRUNK)) {
                if (controls.actionLabels().containsKey(candidate)
                        && !controls.requiresOverlayConfirm(candidate)) {
                    defaults.add(candidate);
                }
            }
            if (!defaults.isEmpty()) {
                return LiAuto.DoubleTapConfirm.ofDefaults(defaults);
            }
        }
        return null;
    }

    boolean requiresDoubleTapConfirm(CarAction action) {
        LiAuto.DoubleTapConfirm dt = doubleTapConfirm();
        return dt != null && dt.covers(canonicalControlAction(action));
    }

    boolean requiresDoubleTapConfirm(CarAction action, ControlDirection direction) {
        LiAuto.DoubleTapConfirm dt = doubleTapConfirm();
        return dt != null && dt.covers(canonicalControlAction(action), direction);
    }

    boolean requiresSecondTap(CarAction action) {
        if (controls == null) return false;
        if (controls.isLiAuto()) return LiAuto.twice(action);
        CarAction canonical = canonicalControlAction(action);
        return controls.requiresOverlayConfirm(canonical) || requiresDoubleTapConfirm(canonical);
    }

    boolean requiresSecondTap(CarAction action, ControlDirection direction) {
        if (controls == null) return false;
        if (controls.isLiAuto()) return LiAuto.twice(action);
        CarAction canonical = canonicalControlAction(action);
        return controls.requiresOverlayConfirm(canonical) || requiresDoubleTapConfirm(canonical, direction);
    }

    long secondTapTimeoutMs(CarAction action) {
        if (controls == null) return LiAuto.DEFAULT_CONFIRM_WINDOW_MS;
        if (requiresDoubleTapConfirm(action)) return doubleTapConfirm().timeoutMs();
        return controls.secondTapTimeoutMs();
    }

    long secondTapTimeoutMs(CarAction action, ControlDirection direction) {
        if (controls == null) return LiAuto.DEFAULT_CONFIRM_WINDOW_MS;
        if (requiresDoubleTapConfirm(action, direction)) return doubleTapConfirm().timeoutMs();
        return controls.secondTapTimeoutMs();
    }

    long secondTapMinDelayMs(CarAction action) {
        LiAuto.DoubleTapConfirm dt = doubleTapConfirm();
        return dt != null && dt.covers(canonicalControlAction(action)) ? dt.minDelayMs() : 0L;
    }

    long secondTapMinDelayMs(CarAction action, ControlDirection direction) {
        LiAuto.DoubleTapConfirm dt = doubleTapConfirm();
        return dt != null && dt.covers(canonicalControlAction(action), direction) ? dt.minDelayMs() : 0L;
    }

    boolean externalControl() { return controls != null || ownerButtons != null; }
    boolean readOnly() { return external() && !externalControl(); }
    final String name;
    final String appName;
    final SlotMode slotMode;
    final int heightDp, hostId;
    final String cardsKey;
    record Slot(String container, String icon, String progress, String activeIcon, String labelView,
                String collection, int itemIndex) {
        Slot(String container, String icon, String progress, String activeIcon, String labelView) {
            this(container, icon, progress, activeIcon, labelView, "", -1);
        }

        Slot(String container, String icon, String progress, String activeIcon) {
            this(container, icon, progress, activeIcon, "", "", -1);
        }

        Slot(String container, String icon, String progress) {
            this(container, icon, progress, "", "", "", -1);
        }

        boolean isCollectionItem() {
            return collection != null && !collection.isEmpty() && itemIndex >= 0;
        }

        String slotKey() {
            return isCollectionItem() ? collection + "_" + itemIndex : container;
        }
    }
    final List<Slot> slotModels;
    final List<String> slots, energyBars, loading;
    final String packageName;
    final String provider;
    final String normalLayout;
    final String setupLayout;
    final String unavailableLayout;
    final String settings;
    final List<String> settingsViews;
    final String refresh;
    final List<String> refreshViews;
    final String confirm;
    final String accept;
    final String cancel;
    final String confirmTitle;
    final String mileage;
    final String mileageValue;
    final String mileageUnit;
    final String electric;
    final String electricBar;
    final String oil;
    final String oilBar;
    final String alarm;
    final String motion;
    final String time;
    final String energyValue;
    final String energyUnit;
    final String slotLoading;
    final String slotIcon;
    final String iconPrefix;
    final String namespace;
    final boolean contentDescriptionFallback;
    final boolean periodicRedrawNoise;

    boolean hasPeriodicRedrawNoise() {
        return periodicRedrawNoise || BUILTIN_PERIODIC_REDRAW_NOISE_IDS.contains(id);
    }

    BrandConfig(BrandPack pack) {
        this.pack = pack;
        BrandPackDsl.registerBrandSpec(pack.id(), pack.dsl());
        controls = pack.controls();
        ownerButtons = pack.ownerButtons();
        brand = Brand.EXTERNAL;
        id = pack.id();
        name = appName = pack.name();
        hostId = pack.hostId();
        cardsKey = "brandPack.cards." + id;
        packageName = pack.packageName();
        provider = pack.provider();
        normalLayout = pack.layout();
        slotMode = SlotMode.DYNAMIC;
        heightDp = 150;
        slotModels = ownerButtons != null ? ownerButtons.slots() : controls == null ? List.of() : controls.slots();
        slots = Collections.unmodifiableList(slotModels.stream().map(Slot::slotKey).collect(Collectors.toList()));
        energyBars = List.of();
        loading = ownerButtons != null ? List.of(pack.owner().loading())
                : controls == null ? List.of() : controls.loading();
        refreshViews = ownerButtons != null ? ownerButtons.refreshViews()
                : controls == null ? List.of() : controls.refreshViews();
        refresh = refreshViews.isEmpty() ? null : refreshViews.get(0);
        setupLayout = unavailableLayout = null;
        var overlay = controls == null ? null : controls.confirmOverlay();
        confirm = overlay == null ? null : overlay.container();
        accept = overlay == null ? null : overlay.accept();
        cancel = overlay == null ? null : overlay.cancel();
        confirmTitle = overlay == null ? null : overlay.title();
        settingsViews = controls == null ? List.of() : controls.settingsViews();
        settings = settingsViews.isEmpty() ? null : settingsViews.get(0);
        mileage = controls == null ? null : controls.vehicleContainer();
        mileageValue = pack.vehicleName();
        motion = pack.motion();
        time = pack.time();
        mileageUnit = electric = electricBar = oil = oilBar = alarm = null;
        energyValue = energyUnit = slotLoading = slotIcon = null;
        iconPrefix = controls == null ? null : controls.iconPrefix();
        namespace = id + "_EXTERNAL";
        contentDescriptionFallback = pack.contentDescriptionFallback();
        periodicRedrawNoise = pack.periodicRedrawNoise()
                || (controls != null && controls.periodicRedrawNoise());
    }

    private BrandConfig(Brand brand) {
        this.brand = brand;
        id = brand.name();
        pack = null;
        controls = null;
        ownerButtons = null;
        contentDescriptionFallback = false;
        periodicRedrawNoise = BUILTIN_PERIODIC_REDRAW_NOISE_IDS.contains(id);
        if (brand == Brand.ZEEKR) {
            name = "极氪";
            appName = name;
            slotMode = SlotMode.DYNAMIC;
            heightDp = 175;
            hostId = 0x5a4b;
            cardsKey = "zeekrWidgetCards";
            slotModels = List.of(new Slot("ll_car_control_1", "iv_car_control_1_icon", "iv_car_control_loading_1"),
                    new Slot("ll_car_control_2", "iv_car_control_2_icon", "iv_car_control_loading_2"),
                    new Slot("ll_car_control_3", "iv_car_control_3_icon", "iv_car_control_loading_3"),
                    new Slot("ll_car_control_4", "iv_car_control_4_icon", "iv_car_control_loading_4"));
            slots = Collections.unmodifiableList(slotModels.stream().map(Slot::container).collect(Collectors.toList()));
            energyBars = List.of();
            loading = List.of("pb_refreshing");
            packageName = "com.zeekrlife.mobile";
            provider = "com.zeekrlife.vehicle.smallwidget.widgetprovider.ZeekrWidget";
            normalLayout = "vehicle_widget_layout";
            setupLayout = null; // Guest and owner states share the normal layout.
            unavailableLayout = null;
            settings = "ll_widget_setting";
            settingsViews = List.of(settings, "iv_widget_setting");
            refresh = "ll_refresh";
            refreshViews = List.of(refresh, "iv_refresh", "tv_update_time");
            confirm = null;
            accept = null;
            cancel = null;
            confirmTitle = null;
            mileage = "rl_car_owner";
            mileageValue = "tv_cruising_range";
            mileageUnit = "tv_cruising_range_unit";
            electric = "tv_charge_endurance";
            electricBar = null;
            oil = "tv_oil_endurance";
            oilBar = null;
            alarm = "ll_charge";
            motion = "iv_widget_charge_text";
            time = "tv_update_time";
            energyValue = null;
            energyUnit = null;
            slotLoading = null;
            slotIcon = null;
            iconPrefix = "widget_car_control_";
            namespace = "ZEEKR_V1";
            return;
        }
        boolean lynk = brand == Brand.LYNKCO;
        boolean geely = brand == Brand.GEELY;
        name = lynk ? "领克" : geely ? "吉利汽车" : "银河";
        appName = lynk ? "领克" : geely ? "吉利汽车" : "吉利银河";
        slotMode = lynk ? SlotMode.CONFIGURABLE : SlotMode.DYNAMIC;
        heightDp = lynk ? 155 : 175;
        hostId = lynk ? 0x4c43 : geely ? 0x4741 : 0x4742;
        cardsKey = lynk ? "lynkcoWidgetCards" : geely ? "geelyWidgetCards" : "widgetCards";
        slotModels = lynk ? List.of(new Slot("fr_unlock", "unlock", "pb_unlock"),
                new Slot("fr_window", "window", "pb_window"), new Slot("fr_kjck", "kjck", "pb_kjck"),
                new Slot("fr_ccqk", "ccqk_on", "pb_ccqk_on"))
                : List.of(new Slot("wgFun1Container", "wg_view_fun_status", "wg_view_fun_loading"),
                new Slot("wgFun2Container", "wg_view_fun_status", "wg_view_fun_loading"),
                new Slot("wgFun3Container", "wg_view_fun_status", "wg_view_fun_loading"),
                new Slot("wgFun4Container", "wg_view_fun_status", "wg_view_fun_loading"));
        slots = Collections.unmodifiableList(slotModels.stream().map(Slot::container).collect(Collectors.toList()));
        energyBars = lynk ? List.of("progress_bar_electricity", "progress_bar_h") : List.of("wg_pb_energy_normal", "wg_pb_energy_warn", "wg_pb_energy_alert");
        loading = lynk ? List.of("fr_sx", "ll_loading_auth") : List.of("wg_view_update_time_loading", "wg_tv_update_time_loading");
        packageName = lynk ? "com.lynkco.customer" : geely ? "com.geely.consumer" : "com.geelygalaxy.customer";
        provider = switch (brand) {
            case LYNKCO -> "com.lynkco.vehicle.widget.ListWidgetProvider";
            case GEELY -> "com.geely.consumer.carcontrol.widget.appwidget.Wg_Middle";
            case GALAXY -> "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle";
            case ZEEKR, EXTERNAL -> throw new AssertionError(brand);
        };
        normalLayout = lynk ? "layout_widget" : "wg_middle_normal";
        setupLayout = lynk ? null : geely ? "wg_middle_unbound" : "wg_middle_init";
        unavailableLayout = geely ? "wg_middle_unable" : null;
        settings = lynk ? "ic_bj_a" : "wg_btn_setting";
        settingsViews = List.of(settings);
        refresh = lynk ? "ic_widget_sx" : geely ? "wg_view_ll_update_time" : "wg_btn_update_time";
        refreshViews = geely ? List.of(refresh, "wg_iv_update_time", "wg_iv_update_time_shadow", "wg_tv_update_time")
                : List.of(refresh);
        confirm = lynk ? "verify" : "wg_middle_layout_confirm";
        accept = lynk ? "tv_verify" : "wg_middle_confirm_btn_ok";
        cancel = lynk ? "tv_cancel" : "wg_middle_confirm_btn_cancel";
        confirmTitle = lynk ? "ty_confirm_title" : "wg_middle_confirm_title";
        mileage = lynk ? "mileage" : geely ? "wg_middle_layout_mileage" : "wg_view_mileage";
        mileageValue = lynk ? "tv_mileage" : geely ? "wg_middle_text_mileage" : "wg_tv_mileage";
        mileageUnit = lynk ? "txt_km" : geely ? "wg_middle_text_mileage_km" : "wg_tv_mileage_unit";
        electric = lynk ? "ll_electricity" : "wg_energy_container_electric";
        electricBar = lynk ? "progress_bar_electricity" : "wg_energy_bar_electric";
        oil = lynk ? "ly_oil" : "wg_energy_container_oil";
        oilBar = lynk ? "progress_bar_h" : "wg_energy_bar_oil";
        alarm = lynk ? "condition_ll" : "wg_alarm_container";
        motion = lynk ? "condition_txt" : "wg_tv_warn_text";
        time = lynk ? "time" : "wg_tv_update_time";
        energyValue = lynk ? null : "wg_tv_energy_percent";
        energyUnit = lynk ? null : "wg_tv_energy_percent_unit";
        slotLoading = lynk ? null : "wg_view_fun_loading";
        slotIcon = lynk ? null : "wg_view_fun_status";
        iconPrefix = lynk ? null : geely ? "wg_" : "car_wg_funicon_";
        namespace = lynk ? "LYNKCO_V1" : geely ? "GEELY_V1" : GALAXY_NAMESPACE;
    }
    boolean recognizedIconsOnly() { return externalControl() || this == GEELY || this == ZEEKR; }

    boolean hasCollectionSlots() { return slotModels.stream().anyMatch(Slot::isCollectionItem); }

    boolean explicitlyDeclaresControlAction(CarAction action) {
        if (action == null || controls == null) return false;
        if (controls.actionLabels().containsKey(action)) return true;
        return controls.isLiAuto() && controls.labels().containsValue(action);
    }

    CarAction canonicalControlAction(CarAction action) {
        if (action == null || controls == null || explicitlyDeclaresControlAction(action)) {
            return action;
        }
        return switch (action) {
            case UNLOCK -> CarAction.LOCK;
            case CLIMATE_TOGGLE -> CarAction.CLIMATE;
            case LI_FRUNK -> CarAction.TRUNK;
            case WINDOW_TOGGLE -> CarAction.WINDOW_OPEN;
            case LI_REMOTE -> CarAction.ENGINE;
            case LI_LEFT -> CarAction.FIND;
            default -> action;
        };
    }

    String defaultActionLabel(CarAction action) {
        if (action == null) return "";
        CarAction canonical = canonicalControlAction(action);
        if (controls != null && controls.isIconButtons()) {
            String mapped = controls.actionLabels().get(action);
            if (mapped != null && !mapped.trim().isEmpty()) {
                return vehicleType().sanitizeActionLabel(canonical, mapped.trim());
            }
            String canonicalMapped = controls.actionLabels().get(canonical);
            if (canonicalMapped != null && !canonicalMapped.trim().isEmpty()) {
                return vehicleType().sanitizeActionLabel(canonical, canonicalMapped.trim());
            }
        }
        if ("XPENG".equals(id) && canonical == CarAction.ENGINE) {
            return "钥匙启动";
        }
        return vehicleType().sanitizeActionLabel(canonical, canonical.label);
    }

    Slot slot(String container) {
        return slotModels.stream()
                .filter(slot -> slot.slotKey().equals(container)
                        || (!slot.isCollectionItem() && slot.container().equals(container)))
                .findFirst()
                .orElse(null);
    }
    static List<BrandConfig> options() { return ModuleRegistry.BRAND_CONFIGS; }

    static final String JIYUE_NAMESPACE = "JIYUE_EXTERNAL";
    static final String LI_AUTO_NAMESPACE = "LIXIANG_EXTERNAL";
    static final String DEEPAL_NAMESPACE = "DEEPAL_EXTERNAL";
    static final String CHANGAN_NAMESPACE = "CHANGAN_EXTERNAL";
    static final String GWM_NAMESPACE = "GWM_EXTERNAL";
    static final String NIO_NAMESPACE = "NIO_EXTERNAL";
    static final String ONVO_NAMESPACE = "ONVO_EXTERNAL";
    static final String LEAPMOTOR_NAMESPACE = "LEAPMOTOR_EXTERNAL";
    static final String VOYAH_NAMESPACE = "VOYAH_EXTERNAL";
    static final String BYD_NAMESPACE = "BYD_EXTERNAL";
    static final String CHERY_NAMESPACE = "CHERY_EXTERNAL";
    static final String AVATR_NAMESPACE = "AVATR_EXTERNAL";
    static final String XPENG_NAMESPACE = "XPENG_EXTERNAL";
    static final String MG_NAMESPACE = "MG_EXTERNAL";
    static final String XIAOMI_NAMESPACE = "XIAOMI_EXTERNAL";
    static final String QIYUAN_NAMESPACE = "QIYUAN_EXTERNAL";
    static final String VOLVO_NAMESPACE = "VOLVO_EXTERNAL";
    static final String ROEWE_NAMESPACE = "ROEWE_EXTERNAL";
    static final String FIREFLY_NAMESPACE = "FIREFLY_EXTERNAL";
    static final String ZHIJI_NAMESPACE = "ZHIJI_EXTERNAL";
    static final String HONGQI_NAMESPACE = "HONGQI_EXTERNAL";
    static final String ICAR_NAMESPACE = "ICAR_EXTERNAL";
    static final String YIPAI_NAMESPACE = "YIPAI_EXTERNAL";
    static final String FENGSHEN_NAMESPACE = "FENGSHEN_EXTERNAL";
    static final String ARCFOX_NAMESPACE = "ARCFOX_EXTERNAL";
    static final String AION_NAMESPACE = "AION_EXTERNAL";
    static final String TRUMPCHI_NAMESPACE = "TRUMPCHI_EXTERNAL";
    static final String SVW_NAMESPACE = "SVW_EXTERNAL";
    static final String WULING_NAMESPACE = "WULING_EXTERNAL";
    static final String JETOUR_NAMESPACE = "JETOUR_EXTERNAL";
    static final String MERCEDES_NAMESPACE = "MERCEDES_EXTERNAL";
    static final String BUICK_NAMESPACE = "BUICK_EXTERNAL";
    static final String EXEED_NAMESPACE = "EXEED_EXTERNAL";
    static final String NISSAN_NAMESPACE = "NISSAN_EXTERNAL";
    static final String NETA_NAMESPACE = "NETA_EXTERNAL";
    static final String CHERYQQ_NAMESPACE = "CHERYQQ_EXTERNAL";
    static final String LANDIAN_NAMESPACE = "LANDIAN_EXTERNAL";
    static final String FENGYUNXING_NAMESPACE = "FENGYUNXING_EXTERNAL";
    static final String FAWVW_NAMESPACE = "FAWVW_EXTERNAL";
    static final String BAIC_NAMESPACE = "BAIC_EXTERNAL";
    static final String FORTHING_NAMESPACE = "FORTHING_EXTERNAL";
    static final String BESTUNE_NAMESPACE = "BESTUNE_EXTERNAL";
    static final String HONDACONNECT_NAMESPACE = "HONDACONNECT_EXTERNAL";
    static final String QIANKUN_NAMESPACE = "QIANKUN_EXTERNAL";
    static final String NINEBOT_NAMESPACE = "NINEBOT_EXTERNAL";
    static final String YADEA_NAMESPACE = "YADEA_EXTERNAL";
    static final String BAOJUN_NAMESPACE = "BAOJUN_EXTERNAL";
    static final String TAILG_NAMESPACE = "TAILG_EXTERNAL";
    static final String NIU_NAMESPACE = "NIU_EXTERNAL";
    static final String BLUELINK_NAMESPACE = "BLUELINK_EXTERNAL";
    static final String KIA_NAMESPACE = "KIA_EXTERNAL";
    static final String MAZDA_NAMESPACE = "MAZDA_EXTERNAL";
    static final String JINJIAN_NAMESPACE = "JINJIAN_EXTERNAL";
    static final String FORD_NAMESPACE = "FORD_EXTERNAL";
    static final String LINCOLN_NAMESPACE = "LINCOLN_EXTERNAL";
    static final String BENDA_NAMESPACE = "BENDA_EXTERNAL";
    static final String FREELANDER_NAMESPACE = "FREELANDER_EXTERNAL";
    static final String SUNDIROHONDA_NAMESPACE = "SUNDIROHONDA_EXTERNAL";
    static final String HYPTEC_NAMESPACE = "HYPTEC_EXTERNAL";
    static final String CYCLONE_NAMESPACE = "CYCLONE_EXTERNAL";
    static final String AITO_NAMESPACE = "AITO_EXTERNAL";

    static boolean knownVoiceNamespace(String namespace) {
        return namespace != null
                && (LI_AUTO_NAMESPACE.equals(namespace) || options().stream().anyMatch(brand -> brand.namespace.equals(namespace))
                || namespace.matches("[A-Z][A-Z0-9_]{1,23}_EXTERNAL"));
    }

    static String canonicalVoiceNamespace(String namespace) {
        return "GARAGE_V1".equals(namespace) ? GALAXY_NAMESPACE : namespace;
    }

    static BrandConfig fromId(String id) {
        return options().stream().filter(config -> config.brand.name().equals(id)).findFirst().orElse(GALAXY);
    }
}
