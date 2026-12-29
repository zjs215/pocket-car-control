package com.otrong.carcontrol.phone;

import android.view.Display;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;
import static com.otrong.carcontrol.phone.JumpPreparation.Stage;

public final class JumpPreparationTest {
    @Test public void relayCanShowWhenLockedWithoutWakingThePhoneOrBecomingPublic() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        NodeList activities = factory.newDocumentBuilder().parse(new File("src/main/AndroidManifest.xml"))
                .getElementsByTagName("activity");
        String android = "http://schemas.android.com/apk/res/android";
        for (int i = 0; i < activities.getLength(); i++) {
            Element activity = (Element) activities.item(i);
            if (!".JumpRelayActivity".equals(activity.getAttributeNS(android, "name"))) continue;
            assertEquals("true", activity.getAttributeNS(android, "showWhenLocked"));
            assertEquals("false", activity.getAttributeNS(android, "exported"));
            assertEquals("true", activity.getAttributeNS(android, "excludeFromRecents"));
            assertNotEquals("true", activity.getAttributeNS(android, "turnScreenOn"));
            return;
        }
        fail("Missing JumpRelayActivity declaration");
    }

    @Test public void onlyNonInteractiveSecureLockAndFullyOffQualify() {
        assertEquals("", screen(true, true, false, Display.STATE_OFF).blockedReason());
        assertFalse(screen(false, true, false, Display.STATE_OFF).blockedReason().isEmpty());
        assertFalse(screen(true, false, false, Display.STATE_OFF).blockedReason().isEmpty());
        assertFalse(screen(true, true, true, Display.STATE_OFF).blockedReason().isEmpty());
        assertFalse(screen(true, true, false, Display.STATE_ON).blockedReason().isEmpty());
        assertFalse(screen(true, true, false, Display.STATE_UNKNOWN).blockedReason().isEmpty());
        for (int state : new int[]{Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND}) {
            JumpPreparation.Screen aod = screen(true, true, false, state);
            assertTrue(aod.blockedReason().contains("息屏显示"));
            assertTrue(aod.summary().contains("DOZE"));
            assertFalse(aod.blockedReason().contains("权限"));
        }
    }

    private static JumpPreparation.Screen screen(boolean locked, boolean guard, boolean interactive, int state) {
        return new JumpPreparation.Screen(locked, guard, interactive, state);
    }

    @Test public void lateCallbacksDoNotMoveTheDeadlineOrRewindTheTrace() {
        JumpPreparation trace = new JumpPreparation(1000);
        assertEquals(6400, trace.remaining(1000));
        trace.mark(Stage.BINDING, 1320);
        assertEquals(6080, trace.remaining(1320));
        assertTrue(trace.timeoutReason().contains("连接回调"));
        trace.mark(Stage.CREATING, 1500);
        assertTrue(trace.timeoutReason().contains("创建未返回"));
        trace.mark(Stage.REQUESTED, 1550);
        trace.mark(Stage.VALIDATING, 1600);
        trace.mark(Stage.SENT, 1650);
        assertTrue(trace.timeoutReason().contains("创建回调"));
        trace.mark(Stage.RESUMED, 1800);
        trace.mark(Stage.SENT, 1820);
        assertTrue(trace.timeoutReason().contains("两帧"));
        for (int i = 0; i < 40; i++) trace.mark(Stage.DRAWING, 1900 + i);
        assertTrue(trace.timeoutReason().contains("可见"));
        assertEquals("绑定+320 建屏+500 屏就绪+550 发送返回+650 恢复+800 两帧+900", trace.summary());
        assertEquals(1, trace.remaining(7399));
        assertEquals(0, trace.remaining(7400));
        assertEquals(0, trace.remaining(7700));
    }

    @Test public void guidanceDoesNotEquateASettingWithAControlReceipt() {
        String message = ForegroundLaunchPolicy.colorOsJumpHint("长城汽车");
        assertTrue(message.contains("口袋车控没有「锁屏显示」时可跳过"));
        assertTrue(message.contains("长城汽车有「锁屏显示」"));
        assertTrue(message.contains("息屏显示"));
        assertTrue(ActionRouter.jumpReceipt(true, false).contains("待核实"));
        assertTrue(ActionRouter.jumpReceipt(true, false).contains("勿重发"));
        assertTrue(ActionRouter.jumpReceipt(true, true).contains("官方 App 确认"));
        assertFalse(ActionRouter.jumpReceipt(false, false).contains("已点按"));
    }
}
