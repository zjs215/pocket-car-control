package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.List;
import java.util.Map;

/**
 * Android Quick Settings (通知栏快捷开关) tiles backed by mapped official widget controls.
 */
final class QuickTiles {
    private static final Map<CarAction, Class<? extends CarQuickTileService>> TILE_CLASSES = Map.ofEntries(
            Map.entry(CarAction.LOCK, LockTile.class),
            Map.entry(CarAction.CLIMATE, ClimateTile.class),
            Map.entry(CarAction.TRUNK, TrunkTile.class),
            Map.entry(CarAction.FIND, FindCarTile.class),
            Map.entry(CarAction.WINDOW_VENT, WindowVentTile.class),
            Map.entry(CarAction.WINDOW_OPEN, WindowOpenTile.class),
            Map.entry(CarAction.DEFROST, DefrostTile.class),
            Map.entry(CarAction.SENTRY, SentryTile.class),
            Map.entry(CarAction.HEAT, HeatTile.class),
            Map.entry(CarAction.COOL, CoolTile.class),
            Map.entry(CarAction.PURIFY, PurifyTile.class)
    );

    private static final List<CarAction> ORDERED_ACTIONS = List.of(
            CarAction.LOCK,
            CarAction.CLIMATE,
            CarAction.TRUNK,
            CarAction.FIND,
            CarAction.WINDOW_VENT,
            CarAction.WINDOW_OPEN,
            CarAction.DEFROST,
            CarAction.SENTRY,
            CarAction.HEAT,
            CarAction.COOL,
            CarAction.PURIFY
    );

    private QuickTiles() {}

    static Icon displayIcon(GarageApp app, CarAction action, BrandAdapter.Control control) {
        // Use the official button direction for state, never scale the provider's small bitmap.
        if (action == CarAction.LOCK && control != null && control.ready() && control.target() != null
                && control.target().direction() == ControlDirection.LOCK) {
            return Icon.createWithResource(app, R.drawable.ic_tile_unlocked);
        }
        return Icon.createWithResource(app, iconFor(action));
    }

    static int iconFor(CarAction action) {
        return switch (action) {
            case LOCK -> R.drawable.ic_tile_lock;
            case CLIMATE -> R.drawable.ic_tile_climate;
            case TRUNK -> R.drawable.ic_tile_trunk;
            case FIND -> R.drawable.ic_tile_find;
            case WINDOW_VENT -> R.drawable.ic_tile_window_vent;
            case WINDOW_OPEN -> R.drawable.ic_tile_window_open;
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
            BrandAdapter.Control control = app.activeBrand().resolve().get(action);
            var view = QuickSettingsTilePolicy.evaluate(action, true, control);
            if (view.state() == QuickSettingsTilePolicy.TileState.UNAVAILABLE
                    || !control.target().key().equals(displayedKey)) {
                feedbackSubtitle = "状态已变化，请重新点击";
                refreshTile();
                return;
            }
            var request = new QuickSettingsTilePolicy.Request(action, control.target(), android.os.SystemClock.elapsedRealtime());
            pending = request;
            if (view.requiresUnlock() && isLocked()) unlockAndRun(() -> executeAction(app, request));
            else executeAction(app, request);
        }

        private void executeAction(GarageApp app, QuickSettingsTilePolicy.Request request) {
            if (pending != request) return;
            pending = null;
            ActionRouter.DispatchResult result = app.actions.executeQuickTileControl(action, request);
            feedbackSubtitle = result.note();
            if ("blocked".equals(result.state()) || "unknown".equals(result.state())) {
                app.note("控制中心 · " + action.label, result.note(), true);
            }
            refreshTile();
            refreshPending = false;
            main.removeCallbacksAndMessages(null);
            main.postDelayed(() -> {
                feedbackSubtitle = "";
                refreshTile();
            }, 3_000L);
        }

        private void refreshTile() {
            if (!listening.contains(this)) return;
            displayedKey = null;
            Tile tile = getQsTile();
            if (tile == null) return;
            GarageApp app = (GarageApp) getApplication();
            if (!app.quickTilesEnabled()) {
                tile.setLabel(action.label);
                tile.setIcon(Icon.createWithResource(this, iconFor(action)));
                tile.setState(Tile.STATE_UNAVAILABLE);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle("快捷开关已关闭");
                }
                tile.updateTile();
                return;
            }
            BrandAdapter.Control control = app.widgets == null ? null : app.activeBrand().resolve().get(action);
            QuickSettingsTilePolicy.Presentation presentation =
                    QuickSettingsTilePolicy.evaluate(action, app.isArmed(), control);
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
