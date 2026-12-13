package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.service.quicksettings.TileService;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;

import java.util.HashSet;
import java.util.concurrent.FutureTask;

/** Run only on a test device without an armed vehicle. No control target is ever sent. */
final class QuickTilesSmoke {
    static String exercise(Instrumentation runner) throws Exception {
        var context = runner.getTargetContext();
        var app = (GarageApp) context.getApplicationContext();
        var activity = (MainActivity) runner.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var test = new FutureTask<String>(() -> {
            if (app.isArmed() || app.quickTilesEnabled()) throw new AssertionError("need unarmed, disabled fixture");
            var toggle = find(activity.getWindow().getDecorView());
            if (toggle == null || toggle.isChecked()) throw new AssertionError("settings switch");
            try {
                check(app, false);
                toggle.performClick();
                check(app, true);
                toggle.performClick();
                check(app, false);
                return "PASS 11 tile services, settings switch, permissions, icons, unarmed and disabled gates";
            } finally {
                app.setQuickTilesEnabled(false);
                activity.finish();
            }
        });
        runner.runOnMainSync(test);
        return test.get();
    }

    private static Switch find(View root) {
        if (root instanceof Switch s && "启用控制中心快捷开关".contentEquals(
                String.valueOf(s.getContentDescription()))) return s;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                Switch found = find(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void check(GarageApp app, boolean enabled) throws Exception {
        var pm = app.getPackageManager();
        var services = pm.queryIntentServices(new Intent(TileService.ACTION_QS_TILE)
                .setPackage(app.getPackageName()), 0);
        if (app.quickTilesEnabled() != enabled || services.size() != (enabled ? 11 : 0)) {
            throw new AssertionError("unexpected visible tiles " + services.size());
        }
        var icons = new HashSet<Integer>();
        for (var action : QuickTiles.supportedActions()) {
            var component = QuickTiles.componentFor(app, action);
            var info = pm.getServiceInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS);
            if (!info.exported || !"android.permission.BIND_QUICK_SETTINGS_TILE".equals(info.permission)
                    || info.icon != QuickTiles.iconFor(action) || !icons.add(info.icon)
                    || app.getDrawable(info.icon) == null
                    || !(Class.forName(info.name).getConstructor().newInstance() instanceof TileService)) {
                throw new AssertionError(action.label);
            }
            var result = app.actions.executeQuickTileControl(action, null);
            if (!"blocked".equals(result.state())) throw new AssertionError("unarmed " + action);
        }
    }
}
