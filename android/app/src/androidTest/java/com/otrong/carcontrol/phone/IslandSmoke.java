package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

/** Uses only synthetic lock states and local callbacks. */
final class IslandSmoke {
    private static View find(View view, String text) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView label && text.contentEquals(label.getText())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), text);
                if (result != null) return result;
            }
        }
        return null;
    }

    static String exercise(Instrumentation runner) throws Exception {
        AtomicInteger clicks = new AtomicInteger();
        FutureTask<ProximityDynamicIslandOverlay> create = new FutureTask<>(() -> {
            var context = runner.getTargetContext();
            if (!ProximityDynamicIslandOverlay.canDraw(context)) throw new AssertionError("overlay permission");
            var overlay = new ProximityDynamicIslandOverlay(context, new ProximityDynamicIslandOverlay.ActionHandler() {
                public void onControl(ControlDirection direction) {
                    clicks.addAndGet(direction == ControlDirection.UNLOCK ? 1 : 10);
                }
                public void onDismiss() { clicks.addAndGet(100); }
            });
            overlay.showOrUpdate("测试车辆", KeyLockRefreshCoordinator.LockState.LOCKED, "", true);
            return overlay;
        });
        runner.runOnMainSync(create);
        var overlay = create.get();
        try {
            runner.waitForIdleSync();
            FutureTask<String> check = new FutureTask<>(() -> {
                var field = ProximityDynamicIslandOverlay.class.getDeclaredField("root");
                field.setAccessible(true);
                View root = (View) field.get(overlay);
                if (!root.isAttachedToWindow() || find(root, "已闭锁") == null) throw new AssertionError("attach");
                find(root, "解锁").performClick();
                if (clicks.get() != 1) throw new AssertionError("unlock");
                overlay.showOrUpdate("测试车辆", KeyLockRefreshCoordinator.LockState.UNLOCKED, "模拟反馈", false);
                if (find(root, "模拟反馈") == null) throw new AssertionError("feedback");
                find(root, "上锁").performClick();
                find(root, "收起").performClick();
                if (find(root, "上锁") != null) throw new AssertionError("collapse");
                ((View) find(root, "控车").getParent()).performClick();
                find(root, "✕").performClick();
                if (clicks.get() != 111) throw new AssertionError("callbacks");
                return "PASS island attach, lock/unlock callbacks, feedback, collapse, expand, dismiss";
            });
            runner.runOnMainSync(check);
            return check.get();
        } finally {
            runner.runOnMainSync(overlay::hide);
        }
    }
}
