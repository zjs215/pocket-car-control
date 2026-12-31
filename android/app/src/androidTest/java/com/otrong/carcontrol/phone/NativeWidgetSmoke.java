package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

final class NativeWidgetSmoke {
    static String exercise(Instrumentation runner) throws Exception {
        Context context = runner.getTargetContext();
        MainActivity activity = (MainActivity) runner.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        String action = context.getPackageName() + ".TEST_NATIVE_WIDGET";
        var delivered = new LinkedBlockingQueue<String>();
        var receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                delivered.add(intent.getStringExtra("brand"));
            }
        };
        IntentFilter filter = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver, filter);
        try {
            for (BrandConfig brand : List.of(BrandConfig.GALAXY, BrandConfig.GEELY, BrandConfig.LYNKCO, BrandConfig.ZEEKR)) {
                var mount = new FutureTask<>(() -> mountAndTap(activity, brand, action));
                runner.runOnMainSync(mount);
                View control = mount.get();
                expect(brand.brand.name().equals(delivered.poll(5, TimeUnit.SECONDS)), brand.name + " touch delivery");
                var activate = new FutureTask<>(() ->
                        control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
                runner.runOnMainSync(activate);
                expect(activate.get() && brand.brand.name().equals(delivered.poll(5, TimeUnit.SECONDS)),
                        brand.name + " accessibility delivery");
            }
            return "PASS native RemoteViews touch and accessibility actions for four brands.";
        } finally {
            context.unregisterReceiver(receiver);
            runner.runOnMainSync(activity::finish);
        }
    }

    private static View mountAndTap(MainActivity activity, BrandConfig brand, String action) throws Exception {
        var widgets = new GalaxyWidgets(activity, activity.getSharedPreferences("widget_click_test", Context.MODE_PRIVATE),
                new Handler(Looper.getMainLooper()), id -> {}, brand);
        var host = widgets.new HostedView(activity);
        var views = new RemoteViews(activity.getPackageName(), android.R.layout.simple_list_item_1);
        views.setTextViewText(android.R.id.text1, brand.name);
        Intent clicked = new Intent(action).setPackage(activity.getPackageName()).putExtra("brand", brand.brand.name());
        views.setOnClickPendingIntent(android.R.id.text1, PendingIntent.getBroadcast(activity,
                brand.brand.ordinal(), clicked, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT));
        host.updateAppWidget(views);
        var card = new GalaxyWidgets.Card(brand.brand.ordinal() + 1, host, new ArrayList<>());
        var show = MainActivity.class.getDeclaredMethod("showWidget", GalaxyWidgets.Card.class,
                PhoneCockpitCard.StagePage.class, boolean.class);
        show.setAccessible(true);
        show.invoke(activity, card, PhoneCockpitCard.StagePage.OFFICIAL_CARD, false);
        var widgetContainer = MainActivity.class.getDeclaredField("widgetContainer");
        widgetContainer.setAccessible(true);
        FrameLayout surface = (FrameLayout) widgetContainer.get(activity);
        expect(host.getParent() == surface, brand.name + " mounts the native host directly");
        surface.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(210, View.MeasureSpec.EXACTLY));
        surface.layout(0, 0, 640, 210);
        View control = host.findViewById(android.R.id.text1);
        expect(control != null && control.isClickable(), brand.name + " native button");
        Rect bounds = new Rect();
        control.getDrawingRect(bounds);
        surface.offsetDescendantRectToMyCoords(control, bounds);
        long start = SystemClock.uptimeMillis();
        for (int type : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start, start, type, bounds.centerX(), bounds.centerY(), 0);
            try {
                expect(surface.dispatchTouchEvent(event), brand.name + " native touch event");
            } finally {
                event.recycle();
            }
        }
        return control;
    }

    private static void expect(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
