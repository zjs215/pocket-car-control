package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public final class LynkRefreshTargetTest {
    @Test public void prefersDirectRefreshIconWhenIconItselfCarriesClickListener() {
        List<WidgetTree.LynkRefreshNode> chain = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", true, true),
                new WidgetTree.LynkRefreshNode("", true, false),
                new WidgetTree.LynkRefreshNode("ly_widget_time", true, true),
                new WidgetTree.LynkRefreshNode("rl_car", true, true));
        assertEquals(0, WidgetTree.selectLynkRefreshTargetIndex(chain));
    }

    @Test public void fallsBackToLyWidgetTimeContainerOnLynk433WhenIconIsNonClickable() {
        // Matches FB-261223-DELD snapshot (com.lynkco.customer 4.3.3 / 403222140):
        // ic_widget_sx (vis=V, click=false) -> FrameLayout (vis=V, click=false) -> ly_widget_time (vis=V, click=true)
        List<WidgetTree.LynkRefreshNode> chain = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", true, false),
                new WidgetTree.LynkRefreshNode("", true, false),
                new WidgetTree.LynkRefreshNode("ly_widget_time", true, true),
                new WidgetTree.LynkRefreshNode("rl_car", true, true));
        assertEquals(2, WidgetTree.selectLynkRefreshTargetIndex(chain));
    }

    @Test public void stopsBeforeWholeHeaderOrCardContainersToAvoidOpeningLynkApp() {
        List<WidgetTree.LynkRefreshNode> onlyHeaderClickable = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", true, false),
                new WidgetTree.LynkRefreshNode("", true, false),
                new WidgetTree.LynkRefreshNode("ly_widget_time", true, false),
                new WidgetTree.LynkRefreshNode("rl_car", true, true),
                new WidgetTree.LynkRefreshNode("rl_widget_cal_state", true, true));
        assertEquals(-1, WidgetTree.selectLynkRefreshTargetIndex(onlyHeaderClickable));

        List<WidgetTree.LynkRefreshNode> unknownAncestor = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", true, false),
                new WidgetTree.LynkRefreshNode("widget_name_ly", true, true));
        assertEquals(-1, WidgetTree.selectLynkRefreshTargetIndex(unknownAncestor));
    }

    @Test public void rejectsFallbackWhenRefreshIconOrIntermediateContainerIsHidden() {
        List<WidgetTree.LynkRefreshNode> hiddenIcon = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", false, false),
                new WidgetTree.LynkRefreshNode("ly_widget_time", true, true));
        assertEquals(-1, WidgetTree.selectLynkRefreshTargetIndex(hiddenIcon));

        List<WidgetTree.LynkRefreshNode> hiddenWrapper = List.of(
                new WidgetTree.LynkRefreshNode("ic_widget_sx", true, false),
                new WidgetTree.LynkRefreshNode("", false, false),
                new WidgetTree.LynkRefreshNode("ly_widget_time", true, true));
        assertEquals(-1, WidgetTree.selectLynkRefreshTargetIndex(hiddenWrapper));
    }
}
