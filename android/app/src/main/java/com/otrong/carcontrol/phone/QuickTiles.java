package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Android Quick Settings (通知栏快捷开关) tiles backed by mapped official widget controls.
 */
final class QuickTiles {
    record ResolvedTile(CarAction dispatchAction, BrandAdapter.Control control) {}

    private static final Map<CarAction, Class<? extends CarQuickTileService>> TILE_CLASSES = Map.ofEntries(
            Map.entry(CarAction.LOCK, LockTile.class),
            Map.entry(CarAction.CLIMATE, ClimateTile.class),
            Map.entry(CarAction.ENGINE, EngineTile.class),
            Map.entry(CarAction.TRUNK, TrunkTile.class),
            Map.entry(CarAction.FIND, FindCarTile.class),
            Map.entry(CarAction.WINDOW_VENT, WindowVentTile.class),
            Map.entry(CarAction.WINDOW_OPEN, WindowOpenTile.class),
            Map.entry(CarAction.SUNROOF, SunroofTile.class),
            Map.entry(CarAction.DEFROST, DefrostTile.class),
            Map.entry(CarAction.SENTRY, SentryTile.class),
            Map.entry(CarAction.HEAT, HeatTile.class),
            Map.entry(CarAction.COOL, CoolTile.class),
            Map.entry(CarAction.PURIFY, PurifyTile.class)
    );

    private static final List<CarAction> ORDERED_ACTIONS = List.of(
            CarAction.LOCK,
            CarAction.CLIMATE,
            CarAction.ENGINE,
            CarAction.TRUNK,
            CarAction.FIND,
            CarAction.WINDOW_VENT,
            CarAction.WINDOW_OPEN,
            CarAction.SUNROOF,
            CarAction.DEFROST,
            CarAction.SENTRY,
            CarAction.HEAT,
            CarAction.COOL,
            CarAction.PURIFY
    );

    private QuickTiles() {}

    static Map<CarAction, ResolvedTile> resolveTiles(BrandConfig brand, Map<CarAction, BrandAdapter.Control> raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        Map<CarAction, ResolvedTile> resolved = new LinkedHashMap<>();
        if (brand != BrandConfig.LYNKCO) {
            VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
            for (Map.Entry<CarAction, BrandAdapter.Control> entry : raw.entrySet()) {
                if (vType.allowsAction(entry.getKey())) {
                    resolved.put(entry.getKey(), new ResolvedTile(entry.getKey(), entry.getValue()));
                }
            }

            if (!resolved.containsKey(CarAction.LOCK) && raw.containsKey(CarAction.UNLOCK)) {
                resolved.put(CarAction.LOCK, new ResolvedTile(CarAction.UNLOCK, raw.get(CarAction.UNLOCK)));
            }
            if (!resolved.containsKey(CarAction.CLIMATE) && raw.containsKey(CarAction.CLIMATE_TOGGLE)) {
                resolved.put(CarAction.CLIMATE, new ResolvedTile(CarAction.CLIMATE_TOGGLE, raw.get(CarAction.CLIMATE_TOGGLE)));
            }
            if (!resolved.containsKey(CarAction.WINDOW_OPEN) && raw.containsKey(CarAction.WINDOW_TOGGLE)) {
                resolved.put(CarAction.WINDOW_OPEN, new ResolvedTile(CarAction.WINDOW_TOGGLE, raw.get(CarAction.WINDOW_TOGGLE)));
            }
            if (!resolved.containsKey(CarAction.TRUNK) && raw.containsKey(CarAction.LI_FRUNK)
                    && brand != null && brand.canonicalControlAction(CarAction.LI_FRUNK) == CarAction.TRUNK) {
                resolved.put(CarAction.TRUNK, new ResolvedTile(CarAction.LI_FRUNK, raw.get(CarAction.LI_FRUNK)));
            }
            if (!resolved.containsKey(CarAction.ENGINE) && raw.containsKey(CarAction.LI_REMOTE)
                    && brand != null && brand.canonicalControlAction(CarAction.LI_REMOTE) == CarAction.ENGINE) {
                resolved.put(CarAction.ENGINE, new ResolvedTile(CarAction.LI_REMOTE, raw.get(CarAction.LI_REMOTE)));
            }
            if (!resolved.containsKey(CarAction.FIND) && raw.containsKey(CarAction.LI_LEFT)
                    && brand != null && brand.canonicalControlAction(CarAction.LI_LEFT) == CarAction.FIND) {
                resolved.put(CarAction.FIND, new ResolvedTile(CarAction.LI_LEFT, raw.get(CarAction.LI_LEFT)));
            }
            return resolved;
        }
        Set<CarAction> duplicates = new HashSet<>();
        for (Map.Entry<CarAction, BrandAdapter.Control> entry : raw.entrySet()) {
            BrandAdapter.Control control = entry.getValue();
            CarAction semantic = lynkTileAction(control);
            if (semantic == null) continue;
            if (duplicates.contains(semantic)) continue;
            if (resolved.containsKey(semantic)) {
                duplicates.add(semantic);
                resolved.put(semantic, new ResolvedTile(null,
                        new BrandAdapter.Control(null, "官方卡片有多个同类按钮")));
            } else {
                resolved.put(semantic, new ResolvedTile(entry.getKey(), control));
            }
        }
        return resolved;
    }

    static Map<CarAction, BrandAdapter.Control> resolveControls(BrandConfig brand, Map<CarAction, BrandAdapter.Control> raw) {
        Map<CarAction, ResolvedTile> tiles = resolveTiles(brand, raw);
        if (tiles.isEmpty()) return Map.of();
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        for (Map.Entry<CarAction, ResolvedTile> entry : tiles.entrySet()) {
            controls.put(entry.getKey(), entry.getValue().control());
        }
        return controls;
    }

    static ResolvedTile resolveTile(BrandConfig brand, Map<CarAction, BrandAdapter.Control> raw, CarAction tileAction) {
        if (tileAction == null) return null;
        return resolveTiles(brand, raw).get(tileAction);
    }

    static BrandAdapter.Control resolveControl(BrandConfig brand, Map<CarAction, BrandAdapter.Control> raw, CarAction tileAction) {
        ResolvedTile tile = resolveTile(brand, raw, tileAction);
        return tile == null ? null : tile.control();
    }

    static CarAction lynkTileAction(BrandAdapter.Control control) {
        if (control == null) return null;
        String category = control.target() != null ? control.target().lynkCategory() : control.slotLabel();
        if (category == null || category.isEmpty()) return null;
        return switch (category) {
            case "锁", "车锁", "上锁", "解锁" -> CarAction.LOCK;
            case "空调" -> CarAction.CLIMATE;
            case "发动机" -> CarAction.ENGINE;
            case "后备箱" -> CarAction.TRUNK;
            case "寻车" -> CarAction.FIND;
            case "车窗微开", "窗微开" -> CarAction.WINDOW_VENT;
            case "车窗", "车窗全开", "窗全开", "关窗" -> CarAction.WINDOW_OPEN;
            case "天窗" -> CarAction.SUNROOF;
            case "除霜" -> CarAction.DEFROST;
            case "哨兵", "哨兵模式" -> CarAction.SENTRY;
            case "快速升温", "快升温" -> CarAction.HEAT;
            case "快速降温", "快降温" -> CarAction.COOL;
            case "净化" -> CarAction.PURIFY;
            default -> null;
        };
    }

    static String pickerLabel(BrandConfig brand, CarAction action, BrandAdapter.Control control) {
        if (brand == BrandConfig.LYNKCO && action == CarAction.WINDOW_OPEN && control != null
                && control.target() != null && "车窗".equals(control.target().lynkCategory())) {
            return "车窗";
        }
        if (brand != null && brand.isTwoWheel()) {
            return VehicleType.TWO_WHEEL.sanitizeActionLabel(action, action.label);
        }
        return action.label;
    }

    static boolean isUnlockedLockPresentation(BrandConfig brand, CarAction action, BrandAdapter.Control control) {
        if (action != CarAction.LOCK || control == null || !control.ready() || control.target() == null) {
            return false;
        }
        String lockState = control.target().lockState() == null ? "" : control.target().lockState();
        boolean dedicatedStatic = lockState.isEmpty()
                && (MiHomeVoice.usesDedicatedUnlockButton(brand)
                        || "解锁".equals(control.slotLabel())
                        || "上锁".equals(control.slotLabel()));
        return dedicatedStatic ? control.statelessTap() : control.target().direction() == ControlDirection.LOCK;
    }

    static int fallbackResourceFor(BrandConfig brand, CarAction action, BrandAdapter.Control control) {
        if (isUnlockedLockPresentation(brand, action, control)) {
            return R.drawable.ic_tile_unlocked;
        }
        return iconFor(action);
    }

    static Icon displayIcon(GarageApp app, CarAction action, BrandAdapter.Control control) {
        Bitmap officialSilhouette = QuickTileIcons.resolveSystemTileBitmap(app, action, control);
        if (officialSilhouette != null && !officialSilhouette.isRecycled()) {
            return Icon.createWithBitmap(officialSilhouette);
        }
        return Icon.createWithResource(app, fallbackResourceFor(app == null ? null : app.brand, action, control));
    }

    static int iconFor(CarAction action) {
        return switch (action) {
            case LOCK -> R.drawable.ic_tile_lock;
            case CLIMATE -> R.drawable.ic_tile_climate;
            case ENGINE -> R.drawable.ic_tile_engine;
            case TRUNK -> R.drawable.ic_tile_trunk;
            case FIND -> R.drawable.ic_tile_find;
            case WINDOW_VENT -> R.drawable.ic_tile_window_vent;
            case WINDOW_OPEN -> R.drawable.ic_tile_window_open;
            case SUNROOF -> R.drawable.ic_tile_sunroof;
            case HEAT -> R.drawable.ic_tile_heat;
            case COOL -> R.drawable.ic_tile_cool;
            case PURIFY -> R.drawable.ic_tile_purify;
            case DEFROST -> R.drawable.ic_tile_defrost;
            case SENTRY -> R.drawable.ic_tile_sentry;
            default -> R.drawable.ic_garage;
        };
    }

    static List<CarAction> supportedActions() {
        return ORDERED_ACTIONS;
    }

    static ComponentName componentFor(Context context, CarAction action) {
        Class<? extends CarQuickTileService> cls = TILE_CLASSES.get(action);
        return cls == null ? null : new ComponentName(context, cls);
    }

    static void setComponentsEnabled(Context context, boolean enabled) {
        if (context == null) return;
        PackageManager pm = context.getPackageManager();
        int state = enabled
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        for (Class<? extends CarQuickTileService> cls : TILE_CLASSES.values()) {
            try {
                pm.setComponentEnabledSetting(new ComponentName(context, cls), state, PackageManager.DONT_KILL_APP);
            } catch (RuntimeException ignored) {
                // Ignore if component state cannot be updated.
            }
        }
    }

    private static final java.util.Set<CarQuickTileService> listening = new java.util.HashSet<>();

    static boolean hasListeningTiles() {
        return !listening.isEmpty();
    }

    static void refreshListening() {
        for (var service : listening) service.scheduleRefresh();
    }

    abstract static class CarQuickTileService extends TileService {
        private final CarAction action;
        private final Handler main = new Handler(Looper.getMainLooper());
        private String feedbackSubtitle = "";

        CarQuickTileService(CarAction action) {
            this.action = action;
        }

        private String displayedKey;
        private QuickSettingsTilePolicy.Request pending;
        private CarAction lastDispatchAction;
        private ControlDirection lastTargetDirection;
        private boolean refreshPending;
        private final Runnable render = () -> {
            refreshPending = false;
            refreshTile();
        };

        void scheduleRefresh() {
            if (refreshPending) return;
            refreshPending = true;
            main.postDelayed(render, 100);
        }

        @Override public void onStartListening() {
            super.onStartListening();
            listening.add(this);
            feedbackSubtitle = "";
            refreshTile();
        }

        @Override public void onStopListening() {
            listening.remove(this);
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            super.onStopListening();
        }

        @Override public void onDestroy() {
            listening.remove(this);
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            pending = null;
            super.onDestroy();
        }

        @Override public void onClick() {
            super.onClick();
            GarageApp app = (GarageApp) getApplication();
            if (!app.quickTilesEnabled() || !app.isArmed()) {
                refreshTile();
                return;
            }
            BrandAdapter.Control control = resolveControl(app.brand, app.activeBrand().resolve(), action);
            boolean switchStateCheck = app.actions.confirmations.switchStateCheckEnabled();
            var view = QuickSettingsTilePolicy.evaluate(app.brand, action, true, control, switchStateCheck);
            if (view.state() == QuickSettingsTilePolicy.TileState.UNAVAILABLE
                    || !control.target().key().equals(displayedKey)) {
                feedbackSubtitle = "状态已变化，请重新点击";
                refreshTile();
                return;
            }
            ResolvedTile resolvedForPolicy = resolveTile(app.brand, app.activeBrand().resolve(), action);
            lastDispatchAction = (resolvedForPolicy != null && resolvedForPolicy.dispatchAction() != null)
                    ? resolvedForPolicy.dispatchAction() : action;
            lastTargetDirection = control.target().direction();
            var request = new QuickSettingsTilePolicy.Request(action, control.target(), android.os.SystemClock.elapsedRealtime());
            pending = request;
            BrandConfig brand = app.brand;
            var primaryCard = app.widgets.primary();
            boolean hasVehicleName = brand.externalControl() && brand.ownerButtons == null && !brand.mileageValue.isEmpty();
            String vehicle = hasVehicleName ? app.widgets.liVehicle() : "";
            Runnable activate = () -> {
                if (pending != request || brand != app.brand) return;
                if (!brand.externalControl()) {
                    executeAction(app, request);
                    return;
                }
                pending = null;
                if (primaryCard == null || primaryCard != app.widgets.primary()
                        || app.widgets.showsSetup(primaryCard)
                        || (hasVehicleName && !vehicle.equals(app.widgets.liVehicle()))) {
                    reportResult(app, new ActionRouter.DispatchResult("blocked", "车辆已变化，请重新点击"));
                    return;
                }
                app.actions.confirmLiTile(brand, action, request,
                        (state, note) -> reportResult(app, new ActionRouter.DispatchResult(state, note)));
            };
            if (view.requiresUnlock() && isLocked()) unlockAndRun(activate);
            else activate.run();
        }

        private void executeAction(GarageApp app, QuickSettingsTilePolicy.Request request) {
            if (pending != request) return;
            pending = null;
            reportResult(app, app.actions.executeQuickTileControl(action, request));
        }

        private void reportResult(GarageApp app, ActionRouter.DispatchResult result) {
            CarAction effectiveAction = lastDispatchAction == null ? action : lastDispatchAction;
            ForegroundLaunchPolicy.ExecutionDecision execDecision = ForegroundLaunchPolicy.resolveExecution(
                    app.brand,
                    effectiveAction,
                    lastTargetDirection,
                    app.actions.confirmations.foregroundLaunchEnabled());
            ForegroundLaunchPolicy.ClickTargetKind clickKind = app.widgets == null
                    ? ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT
                    : app.widgets.lastClickTargetKind();
            String effectiveNote = result.note();
            if (execDecision.effectiveForegroundLaunch()
                    && "dispatched".equals(result.state())
                    && clickKind == ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN) {
                effectiveNote = ForegroundLaunchPolicy.unknownClickTargetNote(app.brand.appName);
                app.note("控制中心 · " + action.label, effectiveNote, false);
            }
            feedbackSubtitle = effectiveNote;
            if ("blocked".equals(result.state()) || "unknown".equals(result.state())) {
                app.note("控制中心 · " + action.label, result.note(), true);
            }
            refreshTile();
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            if (app.brand.controls != null
                    && ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(
                            execDecision.effectiveForegroundLaunch(), result.state(), clickKind)) {
                String targetPackage = app.brand.packageName;
                main.postDelayed(() -> collapseAndLaunchOfficialApp(app, targetPackage),
                        ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS);
            }
            main.postDelayed(() -> {
                feedbackSubtitle = "";
                refreshTile();
            }, 3_000L);
        }

        @SuppressLint("StartActivityAndCollapseDeprecated")
        @SuppressWarnings("deprecation")
        private void collapseAndLaunchOfficialApp(GarageApp app, String packageName) {
            if (packageName == null || packageName.isEmpty()) return;
            Intent launchIntent = ForegroundLaunchPolicy.prepareOfficialLaunchIntent(
                    app.getPackageManager().getLaunchIntentForPackage(packageName));
            if (launchIntent == null) return;
            Bundle creatorBalOptions = ForegroundLaunchPolicy.pendingIntentCreatorBackgroundActivityLaunchOptions();
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    PendingIntent pendingLaunch = PendingIntent.getActivity(
                            this,
                            900 + action.ordinal(),
                            launchIntent,
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                            creatorBalOptions);
                    startActivityAndCollapse(pendingLaunch);
                } else {
                    startActivityAndCollapse(launchIntent);
                }
            } catch (RuntimeException fallback) {
                try {
                    app.startActivity(launchIntent, ForegroundLaunchPolicy.backgroundActivityLaunchOptions());
                } catch (RuntimeException ignored) {
                }
            }
        }

        private void refreshTile() {
            if (!listening.contains(this)) return;
            displayedKey = null;
            Tile tile = getQsTile();
            if (tile == null) return;
            GarageApp app = (GarageApp) getApplication();
            if (!app.quickTilesEnabled()) {
                tile.setLabel(action.label);
                tile.setIcon(displayIcon(app, action, null));
                tile.setState(Tile.STATE_UNAVAILABLE);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle("快捷开关已关闭");
                }
                tile.updateTile();
                return;
            }
            BrandAdapter.Control control = app.widgets == null ? null
                    : resolveControl(app.brand, app.activeBrand().resolve(), action);
            boolean switchStateCheck = app.actions != null && app.actions.confirmations.switchStateCheckEnabled();
            QuickSettingsTilePolicy.Presentation presentation =
                    QuickSettingsTilePolicy.evaluate(app.brand, action, app.isArmed(), control, switchStateCheck);
            if (presentation.state() != QuickSettingsTilePolicy.TileState.UNAVAILABLE) {
                displayedKey = control.target().key();
            } else feedbackSubtitle = "";
            tile.setLabel(presentation.label());
            tile.setIcon(displayIcon(app, action, control));
            tile.setState(switch (presentation.state()) {
                case ACTIVE -> Tile.STATE_ACTIVE;
                case INACTIVE -> Tile.STATE_INACTIVE;
                case UNAVAILABLE -> Tile.STATE_UNAVAILABLE;
            });
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(feedbackSubtitle.isEmpty() ? presentation.subtitle() : feedbackSubtitle);
            }
            tile.updateTile();
        }
    }

    public static final class LockTile extends CarQuickTileService {
        public LockTile() { super(CarAction.LOCK); }
    }

    public static final class ClimateTile extends CarQuickTileService {
        public ClimateTile() { super(CarAction.CLIMATE); }
    }

    public static final class EngineTile extends CarQuickTileService {
        public EngineTile() { super(CarAction.ENGINE); }
    }

    public static final class TrunkTile extends CarQuickTileService {
        public TrunkTile() { super(CarAction.TRUNK); }
    }

    public static final class FindCarTile extends CarQuickTileService {
        public FindCarTile() { super(CarAction.FIND); }
    }

    public static final class WindowVentTile extends CarQuickTileService {
        public WindowVentTile() { super(CarAction.WINDOW_VENT); }
    }

    public static final class WindowOpenTile extends CarQuickTileService {
        public WindowOpenTile() { super(CarAction.WINDOW_OPEN); }
    }

    public static final class SunroofTile extends CarQuickTileService {
        public SunroofTile() { super(CarAction.SUNROOF); }
    }

    public static final class DefrostTile extends CarQuickTileService {
        public DefrostTile() { super(CarAction.DEFROST); }
    }

    public static final class SentryTile extends CarQuickTileService {
        public SentryTile() { super(CarAction.SENTRY); }
    }

    public static final class HeatTile extends CarQuickTileService {
        public HeatTile() { super(CarAction.HEAT); }
    }

    public static final class CoolTile extends CarQuickTileService {
        public CoolTile() { super(CarAction.COOL); }
    }

    public static final class PurifyTile extends CarQuickTileService {
        public PurifyTile() { super(CarAction.PURIFY); }
    }
}
