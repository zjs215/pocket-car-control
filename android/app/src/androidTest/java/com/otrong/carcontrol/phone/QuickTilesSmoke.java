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
    /** Run after binding the four-slot Galaxy fixture. No widget button is pressed. */
    static String fixtureIcons(Instrumentation runner) throws Exception {
        var context = runner.getTargetContext();
        var app = (GarageApp) context.getApplicationContext();
        var activity = (MainActivity) runner.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            for (int attempt = 0; attempt < 20; attempt++) {
                var check = new FutureTask<Integer>(() -> {
                    if (app.isArmed() || app.widgets == null) throw new AssertionError("unarmed fixture required");
                    int count = 0;
                    for (var entry : QuickTiles.resolveControls(app.brand, app.widgets.resolve()).entrySet()) {
                        var target = entry.getValue().target();
                        if (target == null) continue;
                        var icon = QuickTiles.displayIcon(app, entry.getKey(), entry.getValue());
                        var drawable = icon.loadDrawable(context);
                        if (drawable instanceof android.graphics.drawable.VectorDrawable
                                || (drawable instanceof android.graphics.drawable.BitmapDrawable bd
                                        && bd.getBitmap() != null
                                        && bd.getBitmap().getWidth() > 0)) {
                            count++;
                        }
                    }
                    return count;
                });
                runner.runOnMainSync(check);
                int count = check.get();
                if (count == 4) return "PASS four mapped controls use vector icons";
                if (attempt == 19) throw new AssertionError("widget icons " + count + "/4");
                Thread.sleep(300);
            }
            throw new AssertionError("fixture not ready");
        } finally {
            runner.runOnMainSync(activity::finish);
        }
    }

    static String exercise(Instrumentation runner) throws Exception {
        var context = runner.getTargetContext();
        var app = (GarageApp) context.getApplicationContext();
        var activity = (MainActivity) runner.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var test = new FutureTask<String>(() -> {
            if (app.isArmed() || app.quickTilesEnabled()) throw new AssertionError("need unarmed, disabled fixture");
            var toggle = find(activity.getWindow().getDecorView());
            if (toggle == null || toggle.isChecked()) throw new AssertionError("settings switch");
            if (!toggle.isShown()) throw new AssertionError("tile switch must be on the home screen");
            try {
                check(app, false);
                toggle.performClick();
                check(app, true);
                toggle.performClick();
                check(app, false);
                return "PASS home switch, 13 services, vector resources, unarmed and disabled gates";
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
        int expectedCount = enabled ? QuickTiles.expectedEnabledActions(app).size() : 0;
        if (app.quickTilesEnabled() != enabled || services.size() != expectedCount) {
            throw new AssertionError("unexpected visible tiles " + services.size() + " vs " + expectedCount);
        }
        var icons = new HashSet<Integer>();
        for (var action : QuickTiles.supportedActions()) {
            var component = QuickTiles.componentFor(app, action);
            var info = pm.getServiceInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS);
            if (!info.exported || !"android.permission.BIND_QUICK_SETTINGS_TILE".equals(info.permission)
                    || info.icon != QuickTiles.iconFor(action) || !icons.add(info.icon)
                    || !(app.getDrawable(info.icon) instanceof android.graphics.drawable.VectorDrawable)
                    || !(Class.forName(info.name).getConstructor().newInstance() instanceof TileService)) {
                throw new AssertionError(action.label);
            }
            var result = app.actions.executeQuickTileControl(action, null);
            if (!"blocked".equals(result.state())) throw new AssertionError("unarmed " + action);
        }
    }
}
