package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class WearSetupGuideTest {
    @Test public void resolvesBrandSelectionPromptForForegroundAndBackground() {
        WearSetupGuide.Prompt foreground = WearSetupGuide.resolvePrompt(
                true, "吉利银河", false, false, false, true, true);
        assertEquals("opened", foreground.status());
        assertTrue(foreground.wearReplyMessage().contains("选车页"));
        assertTrue(foreground.inAppToast().contains("选择您的车辆品牌"));

        WearSetupGuide.Prompt background = WearSetupGuide.resolvePrompt(
                true, "吉利银河", false, false, false, false, true);
        assertEquals("notified", background.status());
        assertTrue(background.wearReplyMessage().contains("发送通知"));
        assertEquals("在手机选择车辆品牌", background.notificationTitle());

        WearSetupGuide.Prompt noPermission = WearSetupGuide.resolvePrompt(
                true, "吉利银河", false, false, false, false, false);
        assertEquals("manual", noPermission.status());
        assertTrue(noPermission.wearReplyMessage().contains("口袋车控"));
    }

    @Test public void resolvesWidgetBindingPromptWithActiveBrandName() {
        WearSetupGuide.Prompt unbound = WearSetupGuide.resolvePrompt(
                false, "极氪", false, false, false, false, true);
        assertEquals("notified", unbound.status());
        assertEquals("点击完成极氪组件绑定", unbound.notificationTitle());
        assertTrue(unbound.wearReplyMessage().contains("绑定极氪组件"));

        WearSetupGuide.Prompt needsConfig = WearSetupGuide.resolvePrompt(
                false, "深蓝汽车", true, true, false, true, true);
        assertEquals("opened", needsConfig.status());
        assertTrue(needsConfig.wearReplyMessage().contains("添加深蓝汽车组件"));
    }

    @Test public void resolvesReadOnlyAndReadyStatesAppropriately() {
        WearSetupGuide.Prompt readOnly = WearSetupGuide.resolvePrompt(
                false, "九号出行", true, false, true, false, true);
        assertEquals("notified", readOnly.status());
        assertEquals("请刷新九号出行车况", readOnly.notificationTitle());
        assertTrue(readOnly.notificationBody().contains("九号出行官方 App"));

        WearSetupGuide.Prompt ready = WearSetupGuide.resolvePrompt(
                false, "比亚迪", true, false, false, true, true);
        assertEquals("opened", ready.status());
        assertEquals("已在手机打开口袋车控首页", ready.wearReplyMessage());
    }
}
