package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.concurrent.FutureTask;

/** Synthetic trips only. Inspect notification metadata without sending a vehicle PendingIntent. */
@android.annotation.TargetApi(31)
final class DepartureSmoke {
    private static Notification active(NotificationManager manager) {
        for (android.service.notification.StatusBarNotification notice : manager.getActiveNotifications()) {
            if (notice.getId() == GalaxyLiveIsland.ID) return notice.getNotification();
        }
        throw new AssertionError("Missing departure notification");
    }

    static void exercise(Instrumentation runner, GalaxyLiveIsland island) throws Exception {
        Context context = runner.getTargetContext();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        long now = SystemClock.elapsedRealtime();
        PowerOffDepartureGuard guard = new PowerOffDepartureGuard(PowerOffDepartureGuard.Source.AUDIO,
                now - 10_000L, 1L, "demo", null, GenericKeyCarAudioMonitor.DepartureMode.SMART_WALK_AWAY, 30);
        guard.evaluate(now, false, DepartureWalkDetector.WalkGateState.HOLDING_STATIONARY_OR_NEARBY,
                () -> PowerOffDepartureGuard.DoorReading.UNKNOWN);
        if (!island.updateDeparture(context, "测试", 77L, guard)) throw new AssertionError("No pending state");
        Thread.sleep(800L);
        Notification n = active(manager);
        if (n.actions == null || n.actions.length != 2 || !"本轮不锁".contentEquals(n.actions[0].title)
                || n.actions[0].isAuthenticationRequired() || !n.actions[0].actionIntent.isImmutable()
                || !n.actions[0].actionIntent.isService() || !"立即上锁".contentEquals(n.actions[1].title)
                || !n.actions[1].isAuthenticationRequired() || !n.actions[1].actionIntent.isImmutable()
                || !n.actions[1].actionIntent.isService() || n.actions[0].actionIntent.equals(n.actions[1].actionIntent)
                || !n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("步行离开")) {
            throw new AssertionError("Departure controls or authentication");
        }
        guard.evaluate(now + 1L, false, DepartureWalkDetector.WalkGateState.CONFIRMED_WALK_AWAY,
                () -> new PowerOffDepartureGuard.DoorReading("后备箱开启", 1L));
        island.updateDeparture(context, "测试", 77L, guard);
        Thread.sleep(800L);
        Notification deferred = active(manager);
        if (!deferred.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("未关")
                || !n.actions[0].actionIntent.equals(deferred.actions[0].actionIntent)) {
            throw new AssertionError("Door warning or changed trip");
        }
        PowerOffDepartureGuard next = new PowerOffDepartureGuard(PowerOffDepartureGuard.Source.AUDIO,
                now, 1L, "demo", null, GenericKeyCarAudioMonitor.DepartureMode.FIXED_DELAY, 30);
        island.updateDeparture(context, "测试", 77L, next);
        Thread.sleep(800L);
        if (n.actions[0].actionIntent.equals(active(manager).actions[0].actionIntent)) {
            throw new AssertionError("Previous trip reused");
        }

        FutureTask<Void> ui = new FutureTask<>(() -> {
            checkSensorLifecycle(context);
            for (ThemeStyles.Palette palette : new ThemeStyles.Palette[]{ThemeStyles.DAY, ThemeStyles.NIGHT}) {
                ThemeStyles styles = new ThemeStyles();
                styles.apply(palette);
                ThemeDialogs dialogs = new ThemeDialogs(context, styles);
                dialogs.setMiuixBottomSheetEnabled(true);
                CarAudioDeparturePicker picker = new CarAudioDeparturePicker(dialogs, "demo",
                        new TopHeaderAndCarAudioPolicy.CarAudioBinding("", ""));
                LinearLayout root = (LinearLayout) picker.build();
                LinearLayout modes = (LinearLayout) root.getChildAt(1);
                LinearLayout delays = (LinearLayout) root.getChildAt(2);
                if (!modes.getChildAt(1).isSelected() || delays.getVisibility() != View.GONE) {
                    throw new AssertionError("Default departure mode");
                }
                modes.getChildAt(2).performClick();
                if (!delays.getChildAt(1).isSelected() || delays.getVisibility() != View.VISIBLE) {
                    throw new AssertionError("Default fixed delay");
                }
                delays.getChildAt(2).performClick();
                if (!picker.summary().contains("60")) throw new AssertionError("Delay");
                int width = Math.round(280 * context.getResources().getDisplayMetrics().density);
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                root.layout(0, 0, width, root.getMeasuredHeight());
                for (LinearLayout row : new LinearLayout[]{modes, delays}) {
                    for (int i = 0; i < row.getChildCount(); i++) {
                        Button option = (Button) row.getChildAt(i);
                        if (option.getLayout() == null || option.getHeight() < option.getLayout().getHeight()
                                || option.getWidth() <= 0) throw new AssertionError("Clipped option " + option.getText());
                    }
                }
                modes.getChildAt(0).performClick();
                if (delays.getVisibility() != View.GONE || !modes.getChildAt(0).isSelected()) {
                    throw new AssertionError("Suppress-only visibility");
                }
            }
            return null;
        });
        runner.runOnMainSync(ui);
        ui.get();
    }

    private static void checkSensorLifecycle(Context context) {
        Context noSensors = new ContextWrapper(context) {
            @Override public Object getSystemService(String name) {
                return SENSOR_SERVICE.equals(name) ? null : super.getSystemService(name);
            }
        };
        Handler main = new Handler(Looper.getMainLooper());
        long now = SystemClock.elapsedRealtime();
        DepartureWalkDetector detector = new DepartureWalkDetector();
        try {
            detector.ensureStarted(noSensors, main, () -> {}, now, now);
            if (detector.listening() || detector.evaluate(now) != DepartureWalkDetector.WalkGateState.DEGRADED_NO_SENSOR) {
                throw new AssertionError("Missing sensor must degrade");
            }
            detector.stop();
            detector.ensureStarted(context, main, () -> {}, now, now);
            boolean listening = detector.listening();
            if (!listening && detector.evaluate(now) != DepartureWalkDetector.WalkGateState.DEGRADED_NO_SENSOR) {
                throw new AssertionError("Silent start failure");
            }
            detector.ensureStarted(context, main, () -> {}, now, now + 1L);
            if (detector.listening() != listening) throw new AssertionError("Duplicate registration");
        } finally {
            detector.stop();
        }
        if (detector.listening() || detector.started()) throw new AssertionError("Leaked detector");
    }
}
