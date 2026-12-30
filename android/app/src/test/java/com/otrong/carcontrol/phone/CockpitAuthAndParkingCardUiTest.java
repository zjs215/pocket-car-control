package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 纯 Java 8 单元测试：
 * 核验首页「车控授权」卡片内嵌状态总开关 + 对称双列二级操作布局，以及「停车记忆卡」双色调毛玻璃快捷卡策略。
 */
public final class CockpitAuthAndParkingCardUiTest {

    @Test
    public void authMasterTileResolvesClearTitlesTonesAndConciseArmedSubtitle() {
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.ARMED,
                CockpitControlBarPolicy.resolveAuthVisualTone(true, false, false, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.WARNING,
                CockpitControlBarPolicy.resolveAuthVisualTone(true, true, false, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.DISARMED_READY,
                CockpitControlBarPolicy.resolveAuthVisualTone(false, false, false, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.DISARMED_BLOCKED,
                CockpitControlBarPolicy.resolveAuthVisualTone(false, false, true, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.DISARMED_BLOCKED,
                CockpitControlBarPolicy.resolveAuthVisualTone(false, false, false, false));

        assertEquals("车控已开启",
                CockpitControlBarPolicy.resolveAuthMasterTitle(true, false, false, true));
        assertEquals("车况待刷新",
                CockpitControlBarPolicy.resolveAuthMasterTitle(false, true, false, true));
        assertEquals("小组件暂不可用",
                CockpitControlBarPolicy.resolveAuthMasterTitle(false, false, true, false));
        assertEquals("车控未开启",
                CockpitControlBarPolicy.resolveAuthMasterTitle(false, false, false, true));
        assertEquals("待完成组件准备",
                CockpitControlBarPolicy.resolveAuthMasterTitle(false, false, false, false));

        // Armed & normal: concise 1-line ready subtitle instead of verbose paragraph
        assertEquals(CockpitControlBarPolicy.ARMED_CONCISE_SUBTITLE,
                CockpitControlBarPolicy.resolveAuthMasterSubtitle(true, false, "长篇提示文案"));
        // Armed with accidental foreground-launch warning: surface actionable warning verbatim
        assertEquals("纯后台车型误开了允许跳转",
                CockpitControlBarPolicy.resolveAuthMasterSubtitle(true, true, "纯后台车型误开了允许跳转"));
        // Disarmed: surface actionable setup/enable guidance verbatim
        assertEquals("点击右侧允许后即可控车",
                CockpitControlBarPolicy.resolveAuthMasterSubtitle(false, false, "点击右侧允许后即可控车"));
    }

    @Test
    public void parkingQuickCardSeparatesPrimaryTitleAndSecondaryHintCleanly() {
        assertEquals("停车记忆卡", CockpitControlBarPolicy.formatParkingPrimaryTitle(null, false));
        assertEquals("停车记忆", CockpitControlBarPolicy.formatParkingPrimaryTitle(null, true));
        assertEquals("拍照或手填车位", CockpitControlBarPolicy.formatParkingSecondaryHint(null, false, 0));
        assertEquals("拍照或手填车位", CockpitControlBarPolicy.formatParkingSecondaryHint(null, true, 0));

        ParkingCard saved = new ParkingCard("B2", "C", "058", "", 1700000000000L, 0L);
        assertTrue(CockpitControlBarPolicy.formatParkingPrimaryTitle(saved, false).startsWith("停车 "));
        assertEquals(saved.time() + " 记录", CockpitControlBarPolicy.formatParkingSecondaryHint(saved, false, saved.parkedAt()));
        assertEquals(saved.time(), CockpitControlBarPolicy.formatParkingSecondaryHint(saved, true, saved.parkedAt()));

        // Menu button label never uses ellipsis character that looks truncated
        assertEquals("组件与记录", CockpitControlBarPolicy.MORE_MENU_BUTTON_LABEL);
        assertFalse(CockpitControlBarPolicy.MORE_MENU_BUTTON_LABEL.contains("⋯"));
        assertFalse(CockpitControlBarPolicy.MORE_MENU_BUTTON_LABEL.contains("..."));
    }

    @Test
    public void parkingQuickCardShowsAnActiveReminderEvenInTheLastMinute() {
        long now = 1_700_000_000_000L;
        ParkingCard saved = new ParkingCard("B2", "C", "058", "", now - 3_600_000L, now + 55_000L);
        assertEquals("距提醒 1 分钟", CockpitControlBarPolicy.formatParkingSecondaryHint(saved, true, now));
        assertEquals("距提醒 1 分钟", CockpitControlBarPolicy.formatParkingSecondaryHint(saved, false, now));
        assertEquals("已到提醒时间",
                CockpitControlBarPolicy.formatParkingSecondaryHint(saved, true, saved.remindAt()));
    }

    @Test
    public void mainActivityMountsStructuredAuthMasterTileAndTwoColumnSecondaryActions() throws IOException {
        File mainFile = resolveRepoFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java");
        String src = readUtf8(mainFile);

        assertTrue(src.contains("R.drawable.ic_auth_shield"));
        assertTrue(src.contains("R.drawable.ic_ledger_parking"));
        assertTrue(src.contains("ui.bindSurface(authMasterTile, PhoneUiKit.CONTROL, 18)"));
        assertTrue(src.contains("ui.bindSurface(parkingCardHost, PhoneUiKit.PANEL, 22)"));
        assertFalse("controlActionsRow must not squeeze 3 buttons with 1.15f weights",
                src.contains("new LinearLayout.LayoutParams(0, -2, 1.15f)"));
    }

    private static File resolveRepoFile(String repoRelativePath) {
        String normalized = repoRelativePath.replace('/', File.separatorChar);
        File[] candidates = new File[]{
                new File(normalized),
                new File(new File(".."), normalized),
                new File(new File("..", ".."), normalized)
        };
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].isFile()) {
                return candidates[i];
            }
        }
        throw new AssertionError("Cannot locate " + repoRelativePath);
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
