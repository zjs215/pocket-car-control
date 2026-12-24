package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SettingsCopyPolishTest {

    @Test
    public void layoutModeCopyRemovesSchemeBJargonAndUsesCompactSymmetricButtons() {
        String threeTabHint = SettingsPageController.layoutModeHint(HomeLayoutMode.Mode.THREE_TAB);
        String classicHint = SettingsPageController.layoutModeHint(HomeLayoutMode.Mode.CLASSIC);

        assertFalse(threeTabHint.contains("方案 B"));
        assertFalse(threeTabHint.contains("方案B"));
        assertFalse(threeTabHint.contains("当前为"));
        assertTrue(threeTabHint.contains("座舱 · 无感 · 穿戴"));

        assertFalse(classicHint.contains("当前为"));
        assertTrue(classicHint.contains("勾选与顺序"));

        assertEquals("底部三栏", SettingsPageController.layoutModeButtonLabel(HomeLayoutMode.Mode.THREE_TAB));
        assertEquals("经典直屏", SettingsPageController.layoutModeButtonLabel(HomeLayoutMode.Mode.CLASSIC));
    }

    @Test
    public void notificationAccessAndVersionSubtitlesStayConciseWithoutInternalSlang() {
        String enabled = SettingsPageController.notificationAccessSubtitle(true);
        String disabled = SettingsPageController.notificationAccessSubtitle(false);
        assertEquals("已开启 · 异常时可重新绑定", enabled);
        assertEquals("未开启 · 含受限设置解锁引导", disabled);
        assertFalse(disabled.contains("灰开关"));

        assertEquals("当前 v0.10.1", SettingsPageController.formatVersionSubtitle("0.10.1", null));

        WearVersionTracker.Snapshot synced = new WearVersionTracker.Snapshot(
                "0.9.2", WearVersionTracker.LABEL_VELA, false);
        assertEquals("手机 v0.10.1 · 穿戴 v0.9.2",
                SettingsPageController.formatVersionSubtitle("0.10.1", synced));

        WearVersionTracker.Snapshot pending = new WearVersionTracker.Snapshot(
                "0.9.1", WearVersionTracker.LABEL_VELA, false, "0.9.2", "Xiaomi Smart Band 9 Pro", false);
        assertEquals("手机 v0.10.1 · 穿戴 v0.9.2（待打开同步）",
                SettingsPageController.formatVersionSubtitle("0.10.1", pending));
    }

    @Test
    public void hideFromRecentsAndSocialSubtitleStayCompact() {
        String genericSummary = VendorKeepAlive.hideFromRecentsSummary(false);
        String colorOsSummary = VendorKeepAlive.hideFromRecentsSummary(true);

        assertTrue(genericSummary.length() <= 24);
        assertFalse(genericSummary.contains("仍可通过桌面图标"));

        assertTrue(colorOsSummary.contains("ColorOS"));
        assertTrue(colorOsSummary.contains("无法在多任务锁定卡片"));
        assertTrue(colorOsSummary.length() <= 55);

        assertEquals("公众号 · B站教程 · 小红书 · 抖音", SocialFollowHub.SETTINGS_ROW_SUBTITLE);
    }
}
