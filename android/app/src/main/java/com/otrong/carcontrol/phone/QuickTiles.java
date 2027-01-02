package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.os.BadParcelableException;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFormatException;
import android.os.RemoteException;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Android Quick Settings (通知栏快捷开关) tiles backed by mapped official widget controls.
 */
final class QuickTiles {
    static final String MAPPED_ACTIONS_CACHE_PREFIX = "quickTiles.mappedActions.v1.";

    record ResolvedTile(CarAction dispatchAction, BrandAdapter.Control control) {}

    record ComponentSyncPlan(boolean deferUntilLiveFrame, Set<CarAction> enabledActions) {}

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

    private static final Map<CarAction, Boolean> lastAppliedEnabled = new EnumMap<>(CarAction.class);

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

    static List<CarAction> collectAddableActions(Map<CarAction, ResolvedTile> resolvedMap) {
        if (resolvedMap == null || resolvedMap.isEmpty()) {
            return Collections.emptyList();
        }
        List<CarAction> actions = new ArrayList<>();
        for (CarAction action : ORDERED_ACTIONS) {
            ResolvedTile resolved = resolvedMap.get(action);
            if (resolved != null && resolved.control() != null && resolved.control().target() != null) {
                actions.add(action);
            }
        }
        return actions;
    }

    static Set<CarAction> collectAddableActionSet(BrandConfig brand, Map<CarAction, BrandAdapter.Control> raw) {
        List<CarAction> list = collectAddableActions(resolveTiles(brand, raw));
        if (list.isEmpty()) return Collections.emptySet();
        return Collections.unmodifiableSet(new LinkedHashSet<>(list));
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
        String targetCategory = control.target() != null ? control.target().lynkCategory() : "";
        String category = (targetCategory != null && !targetCategory.isEmpty())
                ? targetCategory
                : control.slotLabel();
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

    static String mappedActionsCacheKey(String vehicleId, String brandId) {
        String safeVeh = vehicleId == null ? "" : VehicleProfile.sanitizeVehicleId(vehicleId);
        if (!safeVeh.isEmpty()) {
            return MAPPED_ACTIONS_CACHE_PREFIX + "veh." + safeVeh;
        }
        String safeBrand = (brandId == null || brandId.isBlank()) ? "default" : brandId.trim();
        return MAPPED_ACTIONS_CACHE_PREFIX + "brand." + safeBrand;
    }

    static String encodeCachedTileActions(Set<CarAction> actions) {
        if (actions == null || actions.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (CarAction action : ORDERED_ACTIONS) {
            if (actions.contains(action)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(action.id);
            }
        }
        return sb.toString();
    }

    static Set<CarAction> decodeCachedTileActions(String encoded) {
        if (encoded == null || encoded.isBlank()) return Collections.emptySet();
        Set<CarAction> parsed = new LinkedHashSet<>();
        for (String token : encoded.split(",")) {
            String id = token.trim();
            if (id.isEmpty()) continue;
            CarAction action = CarAction.fromId(id);
            if (action != null && TILE_CLASSES.containsKey(action)) {
                parsed.add(action);
            }
        }
        return parsed.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(parsed);
    }

    /**
     * Pure-Java planner determining which {@link TileService} components should be exposed to the
     * system Quick Settings editor so unmapped actions (such as {@code WINDOW_VENT} or {@code DEFROST}
     * on a vehicle whose widget only binds {@code LOCK / WINDOW_OPEN / HEAT / COOL}) never clutter
     * HyperOS wordless control centers, while preserving transient cold-start frames and multi-vehicle
     * sibling tiles.
     */
    static ComponentSyncPlan computeComponentSyncPlan(
            boolean quickTilesEnabled,
            boolean readOnlyBrand,
            Set<CarAction> liveActiveActions,
            boolean activeVehicleHasBoundCard,
            Set<CarAction> cachedActiveActions,
            Set<CarAction> siblingBoundVehicleActions) {
        if (!quickTilesEnabled) {
            return new ComponentSyncPlan(false, Collections.emptySet());
        }
        Set<CarAction> safeLive = liveActiveActions == null ? Collections.emptySet() : liveActiveActions;
        Set<CarAction> safeCached = cachedActiveActions == null ? Collections.emptySet() : cachedActiveActions;
        Set<CarAction> safeSiblings = siblingBoundVehicleActions == null ? Collections.emptySet() : siblingBoundVehicleActions;

        if (!readOnlyBrand && activeVehicleHasBoundCard && safeLive.isEmpty() && safeCached.isEmpty() && safeSiblings.isEmpty()) {
            return new ComponentSyncPlan(true, Collections.emptySet());
        }

        Set<CarAction> enabled = new LinkedHashSet<>();
        if (!readOnlyBrand) {
            if (!safeLive.isEmpty()) {
                for (CarAction action : ORDERED_ACTIONS) {
                    if (safeLive.contains(action)) enabled.add(action);
                }
            } else if (activeVehicleHasBoundCard && !safeCached.isEmpty()) {
                for (CarAction action : ORDERED_ACTIONS) {
                    if (safeCached.contains(action)) enabled.add(action);
                }
            }
        }
        if (!safeSiblings.isEmpty()) {
            for (CarAction action : ORDERED_ACTIONS) {
                if (safeSiblings.contains(action)) enabled.add(action);
            }
        }
        return new ComponentSyncPlan(false, Collections.unmodifiableSet(enabled));
    }

    static Set<CarAction> expectedEnabledActions(GarageApp app) {
        if (app == null || !app.quickTilesEnabled() || app.needsBrandSelection()) {
            return Collections.emptySet();
        }
        return buildAppSyncPlan(app, false).enabledActions();
    }

    private static ComponentSyncPlan buildAppSyncPlan(GarageApp app, boolean persistLiveSnapshot) {
        if (app == null || !app.quickTilesEnabled() || app.needsBrandSelection() || app.brand == null) {
            return new ComponentSyncPlan(false, Collections.emptySet());
        }
        SharedPreferences prefs = app.getSharedPreferences("garage", Context.MODE_PRIVATE);
        BrandConfig activeBrand = app.brand;
        String activeVehId = app.activeVehicleId();
        boolean widgetsMatchBrand = app.widgets != null && app.widgets.config() == activeBrand;

        Set<CarAction> liveActions = Collections.emptySet();
        boolean hasBoundCard = false;
        if (widgetsMatchBrand) {
            hasBoundCard = app.widgets.primary() != null;
            VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
            if (antiCrossover.verdict() != VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE) {
                liveActions = collectAddableActionSet(activeBrand, app.widgets.resolve());
            }
        }
        VehicleProfile activeProfile = app.activeVehicleProfile();
        if (!hasBoundCard && activeProfile != null && activeBrand.id.equals(activeProfile.brandId())) {
            hasBoundCard = activeProfile.hasBoundWidget();
        }

        String activeCacheKey = mappedActionsCacheKey(activeVehId, activeBrand.id);
        if (persistLiveSnapshot && !liveActions.isEmpty() && !activeBrand.readOnly()) {
            String encoded = encodeCachedTileActions(liveActions);
            if (!encoded.equals(prefs.getString(activeCacheKey, ""))) {
                prefs.edit().putString(activeCacheKey, encoded).apply();
            }
        }

        Set<CarAction> cachedActive = decodeCachedTileActions(prefs.getString(activeCacheKey, ""));
        VehicleProfileStore profileStore = app.vehicleProfiles();
        if (cachedActive.isEmpty() && profileStore != null && !activeVehId.isEmpty()) {
            cachedActive = profileStore.readCachedQuickTileActions(null, activeVehId, activeBrand);
        }

        Set<CarAction> siblingActions = new LinkedHashSet<>();
        if (profileStore != null) {
            for (VehicleProfile vehicle : app.boundVehicles()) {
                if (vehicle == null || !vehicle.hasBoundWidget()) continue;
                if (!activeVehId.isEmpty() && activeVehId.equals(vehicle.vehicleId())) continue;
                BrandConfig siblingBrand = app.findBrandConfigById(vehicle.brandId());
                if (siblingBrand == null || siblingBrand.readOnly()) continue;
                String sibKey = mappedActionsCacheKey(vehicle.vehicleId(), siblingBrand.id);
                Set<CarAction> sibSet = decodeCachedTileActions(prefs.getString(sibKey, ""));
                if (sibSet.isEmpty()) {
                    sibSet = profileStore.readCachedQuickTileActions(null, vehicle.vehicleId(), siblingBrand);
                }
                siblingActions.addAll(sibSet);
            }
        }

        return computeComponentSyncPlan(
                true,
                activeBrand.readOnly(),
                liveActions,
                hasBoundCard,
                cachedActive,
                siblingActions);
    }

    static void syncComponentsEnabled(GarageApp app) {
        if (app == null) return;
        ComponentSyncPlan plan = buildAppSyncPlan(app, true);
        if (plan.deferUntilLiveFrame()) {
            return;
        }
        applyEnabledTileActions(app, plan.enabledActions());
    }

    static void setComponentsEnabled(Context context, boolean enabled) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        if (appContext instanceof GarageApp app) {
            if (!enabled) {
                applyEnabledTileActions(app, Collections.emptySet());
            } else {
                syncComponentsEnabled(app);
            }
            return;
        }
        applyEnabledTileActions(context, enabled ? new LinkedHashSet<>(ORDERED_ACTIONS) : Collections.emptySet());
    }

    private static void applyEnabledTileActions(Context context, Set<CarAction> enabledActions) {
        PackageManager pm = context.getPackageManager();
        if (pm == null) return;
        Set<CarAction> safeEnabled = enabledActions == null ? Collections.emptySet() : enabledActions;
        synchronized (lastAppliedEnabled) {
            for (Map.Entry<CarAction, Class<? extends CarQuickTileService>> entry : TILE_CLASSES.entrySet()) {
                CarAction action = entry.getKey();
                boolean wantEnabled = safeEnabled.contains(action);
                Boolean previous = lastAppliedEnabled.get(action);
                if (previous != null && previous == wantEnabled) {
                    continue;
                }
                int state = wantEnabled
                        ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                try {
                    pm.setComponentEnabledSetting(
                            new ComponentName(context, entry.getValue()),
                            state,
                            PackageManager.DONT_KILL_APP);
                    lastAppliedEnabled.put(action, wantEnabled);
                } catch (RuntimeException ignored) {
                    // Ignore if component state cannot be updated.
                }
            }
        }
    }

    /**
     * Maps logical policy state to Android SystemUI {@link Tile} state. When Quick Tiles are enabled,
     * policy-level {@link QuickSettingsTilePolicy.TileState#UNAVAILABLE} renders as
     * {@link Tile#STATE_INACTIVE} rather than {@link Tile#STATE_UNAVAILABLE} so wordless control
     * centers (such as Xiaomi HyperOS circular tiles that hide labels/subtitles) still deliver
     * {@link TileService#onClick()} and surface an explicit Toast explaining how to recover.
     */
    static int systemTileStateFor(boolean quickTilesEnabled, QuickSettingsTilePolicy.TileState policyState) {
        if (!quickTilesEnabled || policyState == null) {
            return Tile.STATE_UNAVAILABLE;
        }
        return policyState == QuickSettingsTilePolicy.TileState.ACTIVE
                ? Tile.STATE_ACTIVE
                : Tile.STATE_INACTIVE;
    }

    static final String QUICK_TILES_DISABLED_HINT =
            "请先在口袋车控「无感 → 控制中心磁贴」开启开关";

    static String unavailableClickHint(
            BrandConfig brand,
            CarAction action,
            String vehicleName,
            boolean quickTilesEnabled,
            boolean armed,
            boolean transientAuthorizationHold,
            boolean hasBoundCard,
            BrandAdapter.Control control,
            QuickSettingsTilePolicy.Presentation presentation) {
        return unavailableClickHint(
                brand, action, vehicleName, quickTilesEnabled, armed,
                transientAuthorizationHold, hasBoundCard, control, presentation, true);
    }

    static String unavailableClickHint(
            BrandConfig brand,
            CarAction action,
            String vehicleName,
            boolean quickTilesEnabled,
            boolean armed,
            boolean transientAuthorizationHold,
            boolean hasBoundCard,
            BrandAdapter.Control control,
            QuickSettingsTilePolicy.Presentation presentation,
            boolean switchStateCheck) {
        String actionLabel = pickerLabel(brand, action == null ? CarAction.LOCK : action, control);
        String brandName = (brand == null || brand.name == null || brand.name.isBlank()) ? "官方" : brand.name;
        if (!quickTilesEnabled) {
            return QUICK_TILES_DISABLED_HINT;
        }
        if (!hasBoundCard) {
            return "请先打开口袋车控绑定" + brandName + "小组件并开启「允许车控」";
        }
        if (!armed) {
            if (transientAuthorizationHold) {
                return "正在同步" + brandName + "小组件，请稍候再点";
            }
            return "请先打开口袋车控，在座舱开启「允许车控」";
        }
        if (control != null
                && ControlPolicy.isTransientWidgetBlock(control.slotState(), control.blockedReason())) {
            return "正在同步" + brandName + "小组件，请稍候再点";
        }
        if (control == null || control.target() == null) {
            String safeVeh = (vehicleName == null || vehicleName.isBlank()) ? brandName : vehicleName.trim();
            return "当前「" + safeVeh + "」小组件未配置「" + actionLabel + "」按钮";
        }
        if (QuickSettingsTilePolicy.isDirectionUnknownTileBlock(action, control, presentation, switchStateCheck)) {
            String baseReason = (control.blockedReason() != null && !control.blockedReason().isBlank())
                    ? control.blockedReason().trim()
                    : "请先核对操作方向";
            String decorated = ControlPolicy.decoratePhoneDirectionBlockReason(baseReason, true, switchStateCheck);
            return "「" + actionLabel + "」暂不可用：" + decorated;
        }
        String subtitle = (presentation == null || presentation.subtitle() == null || presentation.subtitle().isBlank())
                ? "暂不可用"
                : presentation.subtitle().trim();
        return "「" + actionLabel + "」暂不可用：" + subtitle;
    }

    @FunctionalInterface
    interface TileIpcCall {
        void run() throws RemoteException;
    }

    @FunctionalInterface
    interface TileIpcQuery<T> {
        T get() throws RemoteException;
    }

    /**
     * Determines whether an exception thrown during {@link Tile#updateTile()} or
     * {@link TileService#getQsTile()} is an expected Android SystemUI / Binder IPC failure
     * (such as FB-261229-SEUK on Android API 37 where {@code IQSService.updateQsTile} throws
     * {@link NullPointerException} on {@code ServiceInfo.getUid()} when a tile component is
     * disabled or updating, stale tile token {@link IllegalArgumentException}, component/UID
     * {@link SecurityException}, or {@link RemoteException} / {@link BadParcelableException} /
     * {@link ParcelFormatException}). Unexpected programming exceptions (e.g.
     * {@link IllegalStateException}, {@link UnsupportedOperationException},
     * {@link ClassCastException} without a {@link RemoteException} cause) return {@code false}
     * so they are never silently swallowed.
     */
    static boolean isExpectedTileIpcFailure(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof RemoteException
                || error instanceof NullPointerException
                || error instanceof IllegalArgumentException
                || error instanceof SecurityException
                || error instanceof BadParcelableException
                || error instanceof ParcelFormatException) {
            return true;
        }
        if (error instanceof RuntimeException) {
            if ("android.os.DeadSystemRuntimeException".equals(error.getClass().getName())) {
                return true;
            }
            return error.getCause() instanceof RemoteException;
        }
        return false;
    }

    static boolean safeUpdateTile(Tile tile) {
        if (tile == null) {
            return false;
        }
        return runTileUpdateSafely(tile::updateTile);
    }

    static boolean runTileUpdateSafely(TileIpcCall call) {
        if (call == null) {
            return false;
        }
        try {
            call.run();
            return true;
        } catch (RemoteException expectedIpc) {
            return false;
        } catch (RuntimeException runtime) {
            if (isExpectedTileIpcFailure(runtime)) {
                return false;
            }
            throw runtime;
        }
    }

    static Tile safeGetQsTile(TileService service) {
        if (service == null) {
            return null;
        }
        return queryTileIpcSafely(service::getQsTile, null);
    }

    static <T> T queryTileIpcSafely(TileIpcQuery<T> query, T fallback) {
        if (query == null) {
            return fallback;
        }
        try {
            return query.get();
        } catch (RemoteException expectedIpc) {
            return fallback;
        } catch (RuntimeException runtime) {
            if (isExpectedTileIpcFailure(runtime)) {
                return fallback;
            }
            throw runtime;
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
            boolean wasEmpty = listening.isEmpty();
            listening.add(this);
            feedbackSubtitle = "";
            Context ctx = getApplicationContext();
            if (wasEmpty && ctx instanceof GarageApp app) {
                app.updateWidgetListening();
            }
            refreshTile();
        }

        @Override public void onStopListening() {
            boolean becameEmpty = listening.remove(this) && listening.isEmpty();
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            if (becameEmpty) {
                Context ctx = getApplicationContext();
                if (ctx instanceof GarageApp app) {
                    app.updateWidgetListening();
                }
            }
            super.onStopListening();
        }

        @Override public void onDestroy() {
            boolean becameEmpty = listening.remove(this) && listening.isEmpty();
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            pending = null;
            if (becameEmpty) {
                Context ctx = getApplicationContext();
                if (ctx instanceof GarageApp app) {
                    app.updateWidgetListening();
                }
            }
            super.onDestroy();
        }

        @Override public void onClick() {
            super.onClick();
            GarageApp app = (GarageApp) getApplication();
            if (!app.quickTilesEnabled()) {
                showBlockedFeedback(app, QUICK_TILES_DISABLED_HINT);
                return;
            }
            app.updateWidgetListening();
            Map<CarAction, BrandAdapter.Control> raw = app.widgets == null
                    ? Collections.emptyMap()
                    : app.activeBrand().resolve();
            BrandAdapter.Control control = app.widgets == null ? null
                    : resolveControl(app.brand, raw, action);
            boolean switchStateCheck = app.actions != null && app.actions.confirmations.switchStateCheckEnabled();
            boolean armed = app.isArmed();
            var view = QuickSettingsTilePolicy.evaluate(app.brand, action, armed, control, switchStateCheck);
            if (!armed || view.state() == QuickSettingsTilePolicy.TileState.UNAVAILABLE
                    || control == null || control.target() == null) {
                boolean transientHold = !armed
                        && (app.hasDeferredControlAuthorization() || app.hasTransientSetupAuthorizationHold());
                boolean hasBoundCard = app.widgets != null && app.widgets.primary() != null;
                String hint = unavailableClickHint(
                        app.brand,
                        action,
                        app.vehicleName(),
                        true,
                        armed,
                        transientHold,
                        hasBoundCard,
                        control,
                        view,
                        switchStateCheck);
                if (isLocked() && !armed && !transientHold) {
                    unlockAndRun(() -> showBlockedFeedback(app, hint));
                } else {
                    showBlockedFeedback(app, hint);
                }
                return;
            }
            if (!control.target().key().equals(displayedKey)) {
                showBlockedFeedback(app, "状态已同步，请再点一次执行「" + view.label() + "」");
                return;
            }
            ResolvedTile resolvedForPolicy = resolveTile(app.brand, raw, action);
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

        private void showBlockedFeedback(GarageApp app, String message) {
            String safeMessage = (message == null || message.isBlank()) ? "当前暂不可用" : message.trim();
            if (!safeMessage.startsWith("正在同步")) {
                app.note("控制中心 · " + action.label, safeMessage, true);
            }
            feedbackSubtitle = safeMessage.contains("开关状态确认")
                    ? QuickSettingsTilePolicy.DIRECTION_UNKNOWN_TILE_SUBTITLE
                    : safeMessage;
            refreshTile();
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            Toast.makeText(app, safeMessage, Toast.LENGTH_SHORT).show();
            main.postDelayed(() -> {
                feedbackSubtitle = "";
                refreshTile();
            }, 3_000L);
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
                    app.actions.confirmations.foregroundLaunchEnabled(),
                    app.learnedForegroundSnapshot());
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
                if (effectiveNote != null && !effectiveNote.isBlank()) {
                    Toast.makeText(app, effectiveNote, Toast.LENGTH_SHORT).show();
                }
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
            Tile tile = safeGetQsTile(this);
            if (tile == null) return;
            GarageApp app = (GarageApp) getApplication();
            if (!app.quickTilesEnabled()) {
                tile.setLabel(action.label);
                tile.setIcon(displayIcon(app, action, null));
                tile.setState(Tile.STATE_UNAVAILABLE);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle("快捷开关已关闭");
                }
                safeUpdateTile(tile);
                return;
            }
            BrandAdapter.Control control = app.widgets == null ? null
                    : resolveControl(app.brand, app.activeBrand().resolve(), action);
            boolean switchStateCheck = app.actions != null && app.actions.confirmations.switchStateCheckEnabled();
            QuickSettingsTilePolicy.Presentation presentation =
                    QuickSettingsTilePolicy.evaluate(app.brand, action, app.isArmed(), control, switchStateCheck);
            if (presentation.state() != QuickSettingsTilePolicy.TileState.UNAVAILABLE
                    && control != null && control.target() != null) {
                displayedKey = control.target().key();
            }
            tile.setLabel(presentation.label());
            tile.setIcon(displayIcon(app, action, control));
            tile.setState(systemTileStateFor(true, presentation.state()));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(feedbackSubtitle.isEmpty() ? presentation.subtitle() : feedbackSubtitle);
            }
            if (!safeUpdateTile(tile)) {
                displayedKey = null;
            }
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
