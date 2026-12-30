package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SnapshotRedactorTest {

    @Test
    public void redactsLicensePlatesVinsPhonesAddressesAndNicknamesCompletely() {
        String plateBlue = SnapshotRedactor.redactText("京A·88888");
        assertEquals("<PLATE>", plateBlue);
        assertFalse(plateBlue.contains("88888"));
        assertFalse(plateBlue.contains("京"));

        String plateNev = SnapshotRedactor.redactText("粤BD12345");
        assertEquals("<PLATE>", plateNev);
        assertFalse(plateNev.contains("12345"));

        String plateSpecial = SnapshotRedactor.redactText("粤Z·9876港");
        assertEquals("<PLATE>", plateSpecial);

        String vin = SnapshotRedactor.redactText("VIN: LNBSCU3H9PR123456");
        assertEquals("<ID:3>: <VIN>", vin);
        assertFalse(vin.contains("LNBSCU"));
        assertFalse(vin.contains("123456"));

        String phone = SnapshotRedactor.redactText("车主 +86 138-1234-5678 / 186****9012");
        assertFalse(phone.contains("138"));
        assertFalse(phone.contains("5678"));
        assertFalse(phone.contains("9012"));
        assertTrue(phone.contains("<PHONE>"));

        String macAndEmail = SnapshotRedactor.redactText("AA:BB:CC:11:22:33 user.name@car.com");
        assertEquals("<MAC> <EMAIL>", macAndEmail);

        String address = SnapshotRedactor.redactText("北京市朝阳区建国门外大街88号院B2层C08车位");
        assertFalse(address.contains("北京"));
        assertFalse(address.contains("朝阳"));
        assertFalse(address.contains("建国"));
        assertFalse(address.contains("88"));
        assertFalse(address.contains("B2"));
        assertFalse(address.contains("C08"));

        String customNameWithStatus = SnapshotRedactor.redactText("张三的爱车已锁车");
        assertEquals("<CN:5>已锁车", customNameWithStatus);
        assertFalse(customNameWithStatus.contains("张三"));
    }

    @Test
    public void preventsAngleBracketTagSpoofingInRawText() {
        String spoof = SnapshotRedactor.redactText("<VIN> 张三 <HH:MM>");
        assertEquals("(<ID:3>) <CN:2> (<ID:2>:<ID:2>)", spoof);
        assertFalse(spoof.contains("<VIN>"));
        assertFalse(spoof.contains("<HH:MM>"));
        assertFalse(spoof.contains("张三"));
    }

    @Test
    public void preservesUnitsPlaceholdersTimestampsAndOfficialGateKeywords() {
        assertEquals("<NUM:3> km", SnapshotRedactor.redactText("485 km"));
        assertEquals("<NUM:3>km", SnapshotRedactor.redactText("512km"));
        assertEquals("<NUM:2>%", SnapshotRedactor.redactText("78%"));
        assertEquals("<DEC:2,1> kWh/<NUM:3>km", SnapshotRedactor.redactText("14.6 kWh/100km"));
        assertEquals("--%", SnapshotRedactor.redactText("--%"));
        assertEquals("--- km", SnapshotRedactor.redactText("--- km"));
        assertEquals("—", SnapshotRedactor.redactText("—"));

        assertEquals("更新于：<HH:MM>", SnapshotRedactor.redactText("更新于：14:35"));
        assertEquals("<MM-DD> <HH:MM>", SnapshotRedactor.redactText("05-12 12:45"));
        assertEquals("Updated on <HH:MM>", SnapshotRedactor.redactText("Updated on 09:05"));
        assertEquals("更新于<NUM:1>分钟前", SnapshotRedactor.redactText("更新于3分钟前"));
        assertEquals("刚刚更新", SnapshotRedactor.redactText("刚刚更新"));
        assertEquals("充电剩余 <NUM:2> 分钟", SnapshotRedactor.redactText("充电剩余 42 分钟"));
        assertEquals("开启您的爱车之旅", SnapshotRedactor.redactText("开启您的爱车之旅"));
        assertEquals("车端已关闭数据分享", SnapshotRedactor.redactText("车端已关闭数据分享"));
        assertEquals("远程启动", SnapshotRedactor.redactText("远程启动"));
        assertEquals("双闪鸣笛", SnapshotRedactor.redactText("双闪鸣笛"));
        assertEquals("快速升温", SnapshotRedactor.redactText("快速升温"));
        assertEquals("快速降温", SnapshotRedactor.redactText("快速降温"));
        assertEquals("解锁尾门", SnapshotRedactor.redactText("解锁尾门"));
    }

    @Test
    public void imageCaptureGateAllowsSmallBydEditBgButBlocksAvatarsAndVehicleHeroImages() {
        // BYD's small in-card settings icon is named "iv_edit_bg" (e.g. 28x28 inside 380x160).
        assertEquals("", SnapshotRedactor.shouldSkipIconCapture("iv_edit_bg", 28, 28, 380, 160));
        assertEquals("", SnapshotRedactor.shouldSkipIconCapture("item_image1", 44, 44, 380, 160));

        // Avatars, QR codes, and map previews must always be blocked regardless of size.
        assertEquals(SnapshotRedactor.SKIP_SENSITIVE_ID,
                SnapshotRedactor.shouldSkipIconCapture("iv_user_avatar", 32, 32, 380, 160));
        assertEquals(SnapshotRedactor.SKIP_SENSITIVE_ID,
                SnapshotRedactor.shouldSkipIconCapture("img_qrcode", 48, 48, 380, 160));

        // Vehicle hero renders must be blocked by ID or relative card area (>30% width or >12% area).
        assertEquals(SnapshotRedactor.SKIP_LARGE_HERO_IMAGE,
                SnapshotRedactor.shouldSkipIconCapture("iv_vehicle_image", 80, 40, 380, 160));
        assertEquals(SnapshotRedactor.SKIP_LARGE_HERO_IMAGE,
                SnapshotRedactor.shouldSkipIconCapture("iv_custom_render", 160, 72, 380, 160));
        assertEquals(SnapshotRedactor.SKIP_INVALID_BOUNDS,
                SnapshotRedactor.shouldSkipIconCapture("item_image1", 0, 44, 380, 160));
    }

    @Test
    public void iconDigest16CapturesBothAlphaSilhouetteAndInternalFilledBadgeContrast() {
        int[] solidBadgeLeftBright = new int[48 * 48];
        int[] solidBadgeRightBright = new int[48 * 48];
        int[] hollowRing = new int[48 * 48];

        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                boolean insideBadge = x >= 4 && x < 44 && y >= 4 && y < 44;
                if (insideBadge) {
                    solidBadgeLeftBright[y * 48 + x] = x < 24 ? 0xFFFFFFFF : 0xFF202830;
                    solidBadgeRightBright[y * 48 + x] = x >= 24 ? 0xFFFFFFFF : 0xFF202830;
                }
                int dx = x - 24;
                int dy = y - 24;
                int r2 = dx * dx + dy * dy;
                if (r2 >= 12 * 12 && r2 <= 18 * 18) {
                    hollowRing[y * 48 + x] = 0xFF0B6BCB;
                }
            }
        }

        String dLeft = SnapshotRedactor.computeIconDigest16(solidBadgeLeftBright);
        String dRight = SnapshotRedactor.computeIconDigest16(solidBadgeRightBright);
        String dRing = SnapshotRedactor.computeIconDigest16(hollowRing);

        assertEquals(81, dLeft.length());
        // Exact bit-for-bit parity with scripts/lib/widget-icon-metrics.mjs computeIconDigest16:
        assertEquals("00007ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe0000:1919191919191919", dLeft);
        assertEquals(dLeft, SnapshotRedactor.computeIconDigest16(solidBadgeLeftBright.clone()));
        // Same outer 40x40 alpha box, but distinct internal luminance dHash suffix!
        assertEquals(dLeft.substring(0, 64), dRight.substring(0, 64));
        assertNotEquals(dLeft, dRight);
        // Hollow ring has a completely different 16x16 alpha silhouette prefix.
        assertNotEquals(dLeft.substring(0, 64), dRing.substring(0, 64));
    }

    @Test
    public void infersSemanticAdaptationHintsFromSanitizedMetadata() {
        List<String> rangeHints = SnapshotRedactor.inferHints(
                "TextView", "tv_ev_range", "<NUM:3> km", "", false, false);
        assertTrue(rangeHints.contains("range_distance"));

        List<String> timeRefreshHints = SnapshotRedactor.inferHints(
                "TextView", "tv_refresh_time", "更新于：<HH:MM>", "", true, false);
        assertTrue(timeRefreshHints.contains("refresh_timestamp"));
        assertTrue(timeRefreshHints.contains("refresh_trigger"));

        List<String> gateHints = SnapshotRedactor.inferHints(
                "LinearLayout", "ll_no_login", "未登录", "", false, false);
        assertTrue(gateHints.contains("unavailable_gate"));
    }
}
