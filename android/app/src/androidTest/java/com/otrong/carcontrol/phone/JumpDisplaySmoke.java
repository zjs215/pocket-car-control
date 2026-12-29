package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.RemoteViews;

import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Opt-in instrumentation. Synthetic RemoteViews and a test-APK Activity only. */
final class JumpDisplaySmoke {
    static String exercise(Instrumentation runner, String mode) throws Exception {
        runner.runOnMainSync(() -> {}); // Android starts instrumentation before Application.onCreate.
        GarageApp app = (GarageApp) runner.getTargetContext().getApplicationContext();
        if (Build.VERSION.SDK_INT < 34 || !Build.FINGERPRINT.contains("generic")
                && !Build.MODEL.contains("sdk_gphone")) throw new AssertionError("requires test AVD");
        if (!"check".equals(mode) && !"locked".equals(mode) && !"guard".equals(mode)
                && !"lockedCheck".equals(mode))
            throw new AssertionError("invalid jump smoke mode");
        ShizukuJump jump = app.actions.jump;
        boolean enabled = jump.enabled();
        if (app.isArmed() || (app.widgets != null && app.widgets.primary() != null))
            throw new AssertionError("requires empty unarmed test data");
        String run = UUID.randomUUID().toString();
        LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        AtomicInteger display = new AtomicInteger(-1);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (run.equals(intent.getStringExtra("run"))) events.add("fixture:" + intent.getIntExtra("display", -1));
            }
        };
        app.registerReceiver(receiver, new IntentFilter("com.otrong.carcontrol.phone.JUMP_FIXTURE"), Context.RECEIVER_EXPORTED);
        try {
            for (int i = 0; i < 50 && !rikka.shizuku.Shizuku.pingBinder(); i++) Thread.sleep(100);
            if ("lockedCheck".equals(mode)) {
                String missing = jump.readiness();
                if (missing != null) throw new AssertionError(missing);
                if (!jump.lockedOff()) throw new AssertionError("requires secure lock and display off");
                boolean original = app.actions.confirmations.foregroundLaunchEnabled();
                try {
                    runner.runOnMainSync(() -> {
                        app.actions.confirmations.setForegroundLaunchEnabled(true);
                        jump.enable(true);
                        jump.toggleLockedCheck(events::add);
                        jump.toggleLockedCheck(events::add);
                    });
                    if (!"锁屏检查已取消".equals(events.poll(1, TimeUnit.SECONDS))) {
                        throw new AssertionError("cancel before probe");
                    }
                    runner.runOnMainSync(() -> jump.toggleLockedCheck(events::add));
                    String message = events.poll(8, TimeUnit.SECONDS);
                    boolean guarded = jump.cleanupBlocked() && message != null
                            && message.startsWith("系统未正常回收临时屏幕");
                    if (!guarded && !"锁屏临时页检查通过，未发送车控".equals(message)) {
                        throw new AssertionError("check failed: " + message);
                    }
                    if (events.poll(500, TimeUnit.MILLISECONDS) != null || !jump.lockedOff()
                            || jump.checkingLock() || app.actions.activeLockedQueueSnapshot() != null
                            || app.actions.hasPendingWidgetObservation()) throw new AssertionError("leaked session");
                    return "PASS mode=lockedCheck guarded=" + guarded + " cancelled=1 fixture=0 queued=0 mainLockedOff=true";
                } finally {
                    runner.runOnMainSync(() -> app.actions.confirmations.setForegroundLaunchEnabled(original));
                }
            }
            if ("guard".equals(mode)) {
                if (!jump.lockedOff()) throw new AssertionError("requires secure lock and display off");
                boolean cached = jump.cleanupBlocked();
                if (!cached) {
                    runner.runOnMainSync(() -> {
                        jump.enable(true);
                        jump.check(events::add);
                    });
                    String message = events.poll(7, TimeUnit.SECONDS);
                    if (!jump.cleanupBlocked()) throw new AssertionError("needs affected Android 16 AVD: " + message);
                }
                runner.runOnMainSync(() -> {
                    jump.enable(true);
                    boolean started = jump.start(false, new ShizukuJump.Listener() {
                        @Override public void visible(JumpRelayActivity relay) { events.add("unexpected relay"); }
                        @Override public void unavailable(String reason) { events.add("unexpected session"); }
                    });
                    if (started) events.add("unexpected start");
                });
                if (events.poll(500, TimeUnit.MILLISECONDS) != null || !jump.lockedOff())
                    throw new AssertionError("cleanup guard leaked a session");
                return "PASS mode=guard cached=" + cached + " relay=0 fixture=0 mainLockedOff=true";
            }
            if (jump.readiness() != null) throw new AssertionError(jump.readiness());
            boolean locked = "locked".equals(mode);
            runner.runOnMainSync(() -> {
                jump.enable(true);
                boolean opened = jump.start(!locked, new ShizukuJump.Listener() {
                    @Override public void unavailable(String reason) { events.add(reason); }
                    @Override public void visible(JumpRelayActivity relay) {
                        try {
                            display.set(relay.displayId());
                            GalaxyWidgets widgets = new GalaxyWidgets(app,
                                    app.getSharedPreferences("jump_smoke", Context.MODE_PRIVATE),
                                    new Handler(Looper.getMainLooper()), id -> {}, BrandConfig.GALAXY);
                            GalaxyWidgets.HostedView host = widgets.createHostedView(app);
                            RemoteViews views = new RemoteViews(app.getPackageName(), android.R.layout.simple_list_item_1);
                            views.setTextViewText(android.R.id.text1, "TEST");
                            Intent local = new Intent().setComponent(new ComponentName(runner.getContext().getPackageName(),
                                    JumpFixtureActivity.class.getName())).putExtra("run", run)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                            views.setOnClickPendingIntent(android.R.id.text1, PendingIntent.getActivity(app, 1,
                                    local, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
                            host.updateAppWidget(views);
                            boolean clicked = widgets.withJumpCaller(relay,
                                    () -> host.findViewById(android.R.id.text1).performClick());
                            if (!clicked) events.add("not-clickable");
                        } catch (Throwable e) { events.add(e.toString()); }
                    }
                });
                if (!opened) events.add("not-started");
            });
            String event = events.poll(9, TimeUnit.SECONDS);
            if (display.get() <= 0 || !("fixture:" + display.get()).equals(event))
                throw new AssertionError("relay=" + display + " result=" + event);
            if (locked && !jump.lockedOff()) throw new AssertionError("main screen changed");
            if (events.poll(400, TimeUnit.MILLISECONDS) != null) throw new AssertionError("duplicate");
            return "PASS mode=" + mode + " display=" + display + " fixture=1";
        } finally {
            app.unregisterReceiver(receiver);
            runner.runOnMainSync(() -> { jump.enable(false); jump.enable(enabled); });
            // Instrumentation.finish kills this process. Wait for the saved opt-in to be restored.
            if (!app.getSharedPreferences("shizuku_jump_local", Context.MODE_PRIVATE).edit().commit())
                throw new AssertionError("failed to flush test preferences");
        }
    }
}
