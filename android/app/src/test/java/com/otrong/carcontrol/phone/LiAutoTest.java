package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LiAutoTest {
    @Test public void secondClickRequiresLivePromptAndCanBeConsumedOnce() {
        var confirmation = new LiAuto.Confirmation(1000);
        assertFalse(confirmation.consume(1000, false));
        assertTrue(confirmation.consume(3999, true));
        assertFalse(confirmation.consume(3999, true));
    }

    @Test public void cancelledAndExpiredConfirmationsCannotClick() {
        var cancelled = new LiAuto.Confirmation(1000);
        cancelled.cancel();
        assertFalse(cancelled.consume(1001, true));
        assertFalse(new LiAuto.Confirmation(1000).consume(4000, true));
    }

    @Test public void operationalMotionStatesAndOwnerTelemetryDoNotTriggerFalseGuestDisarm() {
        // Operational states of an already-bound owner car (underground offline, driving, OTA, maintenance)
        // must NOT misclassify the widget as a logged-out guest card (which would auto-disarm authorization).
        assertTrue(LiAuto.available(false, true, "UNI-V", "离线"));
        assertTrue(LiAuto.available(false, true, "UNI-V", "车辆行驶中"));
        assertTrue(LiAuto.available(false, true, "长安启源A07", "升级中"));
        assertTrue(LiAuto.available(false, true, "长安启源A07", "OTA"));
        assertTrue(LiAuto.available(false, true, "理想L8", "维修中"));
        assertTrue(LiAuto.available(false, true, "理想L8", "远程控制暂不可用"));

        // Transient blank / "--" vehicle name during partial RemoteViews frame stays available ONLY when
        // real owner timestamp or numeric telemetry evidence is already visible inside layout_content.
        assertFalse(LiAuto.available(false, true, "", ""));
        assertFalse(LiAuto.available(false, true, "--", ""));
        assertTrue(LiAuto.available(false, true, "", "车锁已关", true));
        assertTrue(LiAuto.available(false, true, "--", "", true));

        assertTrue(WidgetTree.hasDigitOrRelativeTimeEvidence("更新于 2026.12.23 21:24"));
        assertTrue(WidgetTree.hasDigitOrRelativeTimeEvidence("刚刚更新"));
        assertTrue(WidgetTree.hasDigitOrRelativeTimeEvidence("510"));
        assertFalse(WidgetTree.hasDigitOrRelativeTimeEvidence(""));
        assertFalse(WidgetTree.hasDigitOrRelativeTimeEvidence("--"));
        assertFalse(WidgetTree.hasDigitOrRelativeTimeEvidence("-- km"));
        assertFalse(WidgetTree.hasDigitOrRelativeTimeEvidence("- -/- - - -:- -"));

        // Genuine guest / logged-out / unbound states still strictly return false even with residual text
        assertFalse(LiAuto.available(true, true, "UNI-V", "", true));
        assertFalse(LiAuto.available(false, false, "UNI-V", "", true));
        assertFalse(LiAuto.available(false, true, "无车辆", "", true));
        assertFalse(LiAuto.available(false, true, "选择我的车辆", "", true));
        assertFalse(LiAuto.available(false, true, "请登录", "", true));
        assertFalse(LiAuto.available(false, true, "UNI-V", "未登录", true));
        assertFalse(LiAuto.available(false, true, "UNI-V", "登录已失效", true));
        assertFalse(LiAuto.available(false, true, "UNI-V", "当前车辆不支持", true));
        assertFalse(LiAuto.available(false, true, "UNI-V", "开启您的爱车之旅", true));
    }
}
