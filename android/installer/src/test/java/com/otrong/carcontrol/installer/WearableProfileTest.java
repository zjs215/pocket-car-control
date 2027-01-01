package com.otrong.carcontrol.installer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WearableProfileTest {
    @Test
    public void manualChoicesCoverEachWearablePackageOnce() {
        WearableProfile[] choices = WearableProfile.manualChoices();
        assertEquals(3, choices.length);
        assertEquals(InstallTarget.BAND_LITE, choices[0].target);
        assertEquals(InstallTarget.BAND, choices[1].target);
        assertEquals(WearableProfile.WATCH_5, choices[2]);
    }

    @Test
    public void recognizesXiaomiWatch5AndWatch6ForWatchApk() {
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("Xiaomi Watch 5"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("Xiaomi Watch 6"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("小米 Watch 6 eSIM"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("小米手表6_1a2b"));
        assertFalse(WearableProfile.WATCH_5.usesLegacyDirectAdbPort());
    }

    @Test
    public void recognizesSamsungTicWatchAndPixelWearOsWatchesAndRejectsTizenAndRtosSeries() {
        for (String samsungWearOs : new String[]{
                "Galaxy Watch4", "Galaxy Watch4 Classic (8F2A)", "Galaxy Watch5",
                "Galaxy Watch5 Pro", "Galaxy Watch6 (A1B2)", "Galaxy Watch6 Classic 47mm",
                "Galaxy Watch7 44mm", "Galaxy Watch8", "Galaxy Watch Ultra", "Galaxy Watch FE",
                "三星 Galaxy Watch6", "Samsung Galaxy Watch7"
        }) {
            assertEquals("Expected SAMSUNG_GALAXY_WATCH for: " + samsungWearOs,
                    WearableProfile.SAMSUNG_GALAXY_WATCH, WearableProfile.fromBluetoothName(samsungWearOs));
            assertTrue(WearableProfile.isLikelyXiaomiWearable(samsungWearOs));
        }
        assertEquals(WearableProfile.SAMSUNG_GALAXY_WATCH, WearableProfile.fromLogMetadata("日常手表", "SM-R860"));
        assertEquals(WearableProfile.SAMSUNG_GALAXY_WATCH, WearableProfile.fromLogMetadata("日常手表", "SM-R960"));
        assertEquals(WearableProfile.SAMSUNG_GALAXY_WATCH, WearableProfile.fromLogMetadata("日常手表", "SM-L7050"));
        assertTrue(WearableProfile.SAMSUNG_GALAXY_WATCH.isAndroidWatchApk());
        assertTrue(WearableProfile.SAMSUNG_GALAXY_WATCH.usesWirelessOnlyCharging());
        assertFalse(WearableProfile.SAMSUNG_GALAXY_WATCH.usesLegacyDirectAdbPort());

        for (String samsungTizenOrFit : new String[]{
                "Galaxy Watch", "Galaxy Watch3", "Galaxy Watch3 (12AB)", "Galaxy Watch Active",
                "Galaxy Watch Active2", "Samsung Gear S3", "Galaxy Fit2", "Galaxy Fit3"
        }) {
            assertNull("Must not match Wear OS profile: " + samsungTizenOrFit,
                    WearableProfile.fromBluetoothName(samsungTizenOrFit));
            WearableProfile.UnsupportedInfo info = WearableProfile.classifyUnsupported(samsungTizenOrFit, "");
            assertNotNull("Expected unsupported Tizen/Fit info for: " + samsungTizenOrFit, info);
            assertTrue(info.reason().contains("Tizen") || info.reason().contains("RTOS"));
            assertTrue(info.alternatives().contains("口袋车控"));
        }
        assertNotNull(WearableProfile.classifyUnsupported("我的三星表", "SM-R840"));

        for (String ticwatchWearOs : new String[]{
                "TicWatch Pro 3", "TicWatch Pro 3 Ultra", "TicWatch Pro X",
                "TicWatch Pro 5", "TicWatch Pro 5 Enduro", "TicWatch Atlas",
                "TicWatch E3", "TicWatch C2+", "出门问问 TicWatch Pro 5"
        }) {
            assertEquals("Expected TICWATCH_WEAR_OS for: " + ticwatchWearOs,
                    WearableProfile.TICWATCH_WEAR_OS, WearableProfile.fromBluetoothName(ticwatchWearOs));
        }
        assertEquals(WearableProfile.TICWATCH_WEAR_OS, WearableProfile.fromLogMetadata("手表", "WH12018"));
        assertNotNull(WearableProfile.classifyUnsupported("TicWatch GTH", ""));
        assertNotNull(WearableProfile.classifyUnsupported("TicWatch GTK", ""));

        for (String genericWearOs : new String[]{
                "Google Pixel Watch", "Pixel Watch 2", "Google Pixel Watch 3",
                "Fossil Gen 6", "Montblanc Summit 3", "Suunto 7"
        }) {
            assertEquals("Expected WEAR_OS_WATCH for: " + genericWearOs,
                    WearableProfile.WEAR_OS_WATCH, WearableProfile.fromBluetoothName(genericWearOs));
        }
    }

    @Test
    public void recognizesOppoAndOnePlusFullSmartWatchesAndExcludesRtosFreeWatchSAndGen1() {
        for (String supported : new String[]{
                "OPPO Watch 1", "OPPO Watch 2", "OPPO Watch 2 ECG版", "OPPO Watch 3",
                "OPPO Watch 3 Pro 铂黑", "OPPO Watch 4 Pro", "OPPO Watch 4 Pro 理想汽车定制版",
                "OPPO Watch SE", "OPPO Watch X", "OPPO Watch X2_8f3a", "OPPO Watch X2 Mini",
                "OPPO Watch X3", "OnePlus Watch 2", "OnePlus Watch 2R", "OnePlus Watch 3",
                "一加手表 2", "一加手表 3_1a2b"
        }) {
            assertEquals("Expected OPPO_ONEPLUS_WATCH for: " + supported,
                    WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromBluetoothName(supported));
            assertTrue(WearableProfile.isLikelyXiaomiWearable(supported));
        }

        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromLogMetadata("日常手表", "OW19W1"));
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromLogMetadata("日常手表", "OWW231"));
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromLogMetadata("日常手表", "OWW251"));
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromLogMetadata("日常手表", "OWWE261"));
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, WearableProfile.fromLogMetadata("日常手表", "OPWWE231"));
        assertTrue(WearableProfile.OPPO_ONEPLUS_WATCH.isAndroidWatchApk());
        assertTrue(WearableProfile.OPPO_ONEPLUS_WATCH.isOppoOnePlusWatch());
        assertFalse(WearableProfile.OPPO_ONEPLUS_WATCH.usesLegacyDirectAdbPort());

        for (String unsupportedOppoOnePlus : new String[]{
                "OPPO Watch Free", "OPPO Watch Free NFC版", "OPPO Watch S", "OPPO Watch S 1A2B",
                "OPPO 手环 2", "OnePlus Watch", "OnePlus Watch 1", "一加手表", "一加手表 1代"
        }) {
            assertNull("Must not match APK profile: " + unsupportedOppoOnePlus,
                    WearableProfile.fromBluetoothName(unsupportedOppoOnePlus));
            assertNull("Must not match log metadata: " + unsupportedOppoOnePlus,
                    WearableProfile.fromLogMetadata(unsupportedOppoOnePlus, ""));
            WearableProfile.UnsupportedInfo info = WearableProfile.classifyUnsupported(unsupportedOppoOnePlus, "");
            assertNotNull("Expected unsupported classification for: " + unsupportedOppoOnePlus, info);
            assertTrue(info.reason().contains("RTOS"));
            assertTrue(info.alternatives().contains("全智能模式"));
            assertTrue(info.alternatives().contains("口袋车控"));
        }
    }

    @Test
    public void recognizesHuaweiWatch3And4DualFrameworkAndExcludesGtFitBandAndNext() {
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromBluetoothName("HUAWEI WATCH 3"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromBluetoothName("HUAWEI WATCH 3 Pro-1A2B"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromBluetoothName("HUAWEI WATCH 3 Pro new"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromBluetoothName("HUAWEI WATCH 4 Pro 太空探索"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromBluetoothName("华为 WATCH 4_8f3c"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromLogMetadata("日常手表", "GLL-AL04"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromLogMetadata("日常手表", "ARC-AL00"));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.fromLogMetadata("日常手表", "MDS-AL10"));

        assertTrue(WearableProfile.HUAWEI_WATCH_3_4.isAndroidWatchApk());
        assertTrue(WearableProfile.HUAWEI_WATCH_3_4.usesLegacyDirectAdbPort());
        assertTrue(WearableProfile.HUAWEI_WATCH_3_4.usesWirelessOnlyCharging());
        assertFalse(WearableProfile.HUAWEI_WATCH_3_4.unverified);

        for (String unsupportedHuawei : new String[]{
                "HUAWEI WATCH GT 3", "HUAWEI WATCH GT 4", "HUAWEI WATCH GT 5 Pro", "华为 WATCH GT 6",
                "HUAWEI WATCH FIT 3", "华为手环 9", "HUAWEI Band 8", "HUAWEI WATCH Ultimate",
                "HUAWEI WATCH D2", "HUAWEI WATCH Buds", "HUAWEI WATCH 5", "华为 WATCH 5", "纯血鸿蒙 NEXT"
        }) {
            assertNull("Must not match APK profile: " + unsupportedHuawei,
                    WearableProfile.fromBluetoothName(unsupportedHuawei));
            assertNull("Must not match log metadata: " + unsupportedHuawei,
                    WearableProfile.fromLogMetadata(unsupportedHuawei, ""));
            WearableProfile.UnsupportedInfo info = WearableProfile.classifyUnsupported(unsupportedHuawei, "");
            assertNotNull("Expected unsupported classification for: " + unsupportedHuawei, info);
            assertTrue(info.alternatives().contains("WATCH 3 / 4"));
            assertTrue(info.alternatives().contains("口袋车控"));
        }
    }

    @Test
    public void recognizesEditionSuffixesAndDedicatedRedmiAndXiaomiModels() {
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromBluetoothName("小米手环 9 陶瓷版"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromBluetoothName("小米手环 11 全金属版"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromBluetoothName("小米手环 11 陶瓷三彩釉版"));
        assertEquals(WearableProfile.BAND_9_PRO,
                WearableProfile.fromBluetoothName("小米手环 9 Pro NFC版"));
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromBluetoothName("小米手环 8 Pro 原神定制版"));
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromBluetoothName("小米手环 8 Pro 原神版"));
        assertNull(WearableProfile.fromBluetoothName("REDMI Watch 4"));
        assertNull(WearableProfile.fromBluetoothName("Redmi Watch 4 32DA"));
        assertNull(WearableProfile.known("REDMI_WATCH_4"));
        assertEquals(WearableProfile.REDMI_WATCH_5,
                WearableProfile.fromLogMetadata("日常手表", "REDMI Watch 5 eSIM"));
        assertEquals(WearableProfile.REDMI_WATCH_5,
                WearableProfile.fromBluetoothName("红米手表 5 蓝牙版"));
        assertEquals(WearableProfile.REDMI_WATCH_6,
                WearableProfile.fromBluetoothName("REDMI Watch 6 8F3A"));
        assertEquals(WearableProfile.REDMI_WATCH_6,
                WearableProfile.fromLogMetadata("我的红米表", "红米手表 6"));
        assertEquals(WearableProfile.WATCH_S3,
                WearableProfile.fromBluetoothName("小米 Watch S3 eSIM"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromBluetoothName("小米 Watch S4 eSIM 41mm"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromBluetoothName("小米 Watch S4 15周年纪念版"));
        assertEquals(WearableProfile.BAND_10_PRO,
                WearableProfile.fromLogMetadata("阿强的小米手环 10 Pro", ""));
    }

    @Test
    public void mapsXiaomiInternalModelCodesToExactProtocolProfiles() {
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromLogMetadata("我的手环", "lchz.watch.m67"));
        assertNull(WearableProfile.fromLogMetadata("日常手表", "lchz.watch.n65"));
        assertNull(WearableProfile.fromLogMetadata("日常手表", "M2314W1"));
        assertNull(WearableProfile.fromLogMetadata("日常手表", "M2315W1"));
        assertEquals(WearableProfile.BAND_10_PRO,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.p67cn"));
        assertEquals(WearableProfile.BAND_9_PRO,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.n67"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.n66"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.o66nfc"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.q66cn"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62s"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.o62"));
        assertEquals(WearableProfile.WATCH_S3,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62"));
        assertEquals(WearableProfile.REDMI_WATCH_5,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.o65"));
        assertEquals(WearableProfile.REDMI_WATCH_5,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.o65m"));
        assertEquals(WearableProfile.REDMI_WATCH_6,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.p65"));
    }

    @Test
    public void identifiesSppV1PreferredAndFallbackProfiles() {
        assertTrue(WearableProfile.BAND_8_PRO.prefersV1Spp());
        assertTrue(WearableProfile.WATCH_H1.prefersV1Spp());
        assertFalse(WearableProfile.REDMI_WATCH_5.prefersV1Spp());
        assertFalse(WearableProfile.REDMI_WATCH_6.prefersV1Spp());
        assertFalse(WearableProfile.WATCH_S3.prefersV1Spp());
        assertFalse(WearableProfile.BAND_9_PRO.prefersV1Spp());
        assertFalse(WearableProfile.BAND_10_PRO.prefersV1Spp());
        assertFalse(WearableProfile.STRAIGHT_BAND.prefersV1Spp());

        assertTrue(WearableProfile.MANUAL_LITE.allowsV1SppFallback());
        assertTrue(WearableProfile.MANUAL_FULL.allowsV1SppFallback());
        assertTrue(WearableProfile.VELA_WATCH.allowsV1SppFallback());
        assertFalse(WearableProfile.REDMI_WATCH_6.allowsV1SppFallback());
        assertFalse(WearableProfile.BAND_10_PRO.allowsV1SppFallback());
    }

    @Test
    public void excludesActiveLiteMoveRedmiBandAndRtosModelsAndFlagsUnsupported() {
        assertNull(WearableProfile.fromLogMetadata("小米手环 8", "miwear.watch.m66"));
        assertNull(WearableProfile.fromLogMetadata("小米手环 7 Pro", "hqbd3.watch.l67"));
        assertNull(WearableProfile.fromLogMetadata("Xiaomi Smart Band 9 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Lite", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 2 Lite", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch Move", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI 手环 3", ""));
        assertNull(WearableProfile.fromLogMetadata("LynkCoVehicle_1234", ""));

        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("小米手环 8", "miwear.watch.m66"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("Xiaomi Smart Band 8 NFC", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("小米手环 7 Pro", "hqbd3.watch.l67"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("REDMI Watch 5 Active", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("REDMI Watch Move", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("REDMI 手环 3", ""));

        WearableProfile.UnsupportedInfo redmiBand3 = WearableProfile.classifyUnsupported("REDMI 手环 3", "");
        assertNotNull(redmiBand3);
        assertTrue(redmiBand3.reason().contains("REDMI 手环 3"));
        assertTrue(redmiBand3.alternatives().contains("口袋车控"));

        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("小米手环 8 Pro", "lchz.watch.m67"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("红米手表 4", "lchz.watch.n65"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("Redmi Watch 4 32DA", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("我的手表", "M2314W1"));
        WearableProfile.UnsupportedInfo rw4Info = WearableProfile.classifyUnsupported("Redmi Watch 4 32DA", "lchz.watch.n65");
        assertNotNull(rw4Info);
        assertTrue(rw4Info.reason().contains("小米运动健康"));
        assertTrue(rw4Info.alternatives().contains("REDMI Watch 5"));
        assertTrue(rw4Info.alternatives().contains("口袋车控"));
        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("REDMI Watch 6", "miwear.watch.p65"));
        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("LynkCoVehicle_1234", ""));
    }

    @Test
    public void classifiesWatchS4AsFullDefaultWithLiteOverrideAndHidesOverseasWatch2FromAutoMatch() {
        assertEquals(WearableProfile.Category.VELA_FULL_DEFAULT, WearableProfile.WATCH_S4.category);
        assertEquals(InstallTarget.BAND, WearableProfile.WATCH_S4.target);
        assertEquals(InstallTarget.BAND, WearableProfile.WATCH_S4.resolveTarget(null));
        assertEquals(InstallTarget.BAND_LITE, WearableProfile.WATCH_S4.resolveTarget(InstallTarget.BAND_LITE));
        assertEquals(InstallTarget.BAND, WearableProfile.WATCH_S4.resolveTarget(InstallTarget.BAND));
        assertTrue(WearableProfile.WATCH_S4.hasQuickAppLimit());

        assertEquals(WearableProfile.WATCH_S5, WearableProfile.fromBluetoothName("小米 Watch S5 46mm"));
        assertEquals(WearableProfile.WATCH_S5, WearableProfile.fromBluetoothName("Xiaomi Watch S5 41mm eSIM"));
        assertEquals(WearableProfile.Category.VELA_FULL_DEFAULT, WearableProfile.WATCH_S5.category);
        assertEquals(InstallTarget.BAND, WearableProfile.WATCH_S5.target);
        assertTrue(WearableProfile.WATCH_S5.unverified);
        assertFalse(WearableProfile.WATCH_S5.hasQuickAppLimit());

        assertFalse(WearableProfile.BAND_10_PRO.hasQuickAppLimit());

        // Overseas Watch 2 enum remains resolvable via known() for saved prefs compatibility, while search guides to WEAR_OS_WATCH
        assertEquals(WearableProfile.WATCH_2, WearableProfile.known("WATCH_2"));
        assertNull(WearableProfile.fromBluetoothName("Xiaomi Watch 2 Pro"));
        WearableProfile.DisambiguationHint watch2Hint = WearableProfile.disambiguateModelQuery("Xiaomi Watch 2 Pro");
        assertNotNull(watch2Hint);
        assertTrue(watch2Hint.options().contains(WearableProfile.WEAR_OS_WATCH));
    }

    @Test
    public void classifiesStoreOnlyOldWatchAndRtosModelsAsUnsupportedWithStandalonePhoneHint() {
        for (String unsupported : new String[]{
                "Watch Color 2", "Xiaomi Watch S1", "Xiaomi Watch S1 Pro", "小米手表 S2",
                "小米手表 2019", "小米手表", "REDMI Watch 2", "REDMI Watch 3",
                "REDMI 手环", "REDMI 手环 2", "REDMI 手环 3", "Redmi Smart Band 3",
                "小米手环 9 Active", "REDMI Watch 5 Active", "REDMI Watch 5 Lite", "REDMI Watch Move"
        }) {
            WearableProfile.UnsupportedInfo info = WearableProfile.classifyUnsupported(unsupported, "");
            assertNotNull("Expected unsupported: " + unsupported, info);
            assertFalse("Expected reason for " + unsupported, info.reason().isEmpty());
            assertTrue("Expected standalone phone fallback hint for " + unsupported,
                    info.alternatives().contains("口袋车控"));
            assertTrue("Expected isUnsupportedXiaomiRtos=true for " + unsupported,
                    WearableProfile.isUnsupportedXiaomiRtos(unsupported, ""));
        }
        assertNotNull(WearableProfile.classifyUnsupported("REDMI Watch 4", ""));
        assertTrue(WearableProfile.BAND_8_PRO.prefersV1Spp());
    }

    @Test
    public void disambiguatesConfusingModelQueriesAcrossWearOsSamsungTicWatchBlueOsZeppOppoRedmiAndHuawei() {
        WearableProfile.DisambiguationHint oppo = WearableProfile.disambiguateModelQuery("OPPO");
        assertNotNull(oppo);
        assertEquals(1, oppo.options().size());
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, oppo.options().get(0));
        assertTrue(oppo.message().contains("全智能模式"));
        assertTrue(oppo.message().contains("OTG"));
        assertTrue(oppo.message().contains("OPPO Watch S"));

        WearableProfile.DisambiguationHint oneplus = WearableProfile.disambiguateModelQuery("一加");
        assertNotNull(oneplus);
        assertEquals(WearableProfile.OPPO_ONEPLUS_WATCH, oneplus.options().get(0));

        WearableProfile.DisambiguationHint samsung = WearableProfile.disambiguateModelQuery("三星");
        assertNotNull(samsung);
        assertEquals(1, samsung.options().size());
        assertEquals(WearableProfile.SAMSUNG_GALAXY_WATCH, samsung.options().get(0));
        assertTrue(samsung.message().contains("蓝牙"));
        assertTrue(samsung.message().contains("AP 隔离"));
        assertTrue(samsung.message().contains("Tizen"));

        WearableProfile.DisambiguationHint ticwatch = WearableProfile.disambiguateModelQuery("出门问问");
        assertNotNull(ticwatch);
        assertEquals(1, ticwatch.options().size());
        assertEquals(WearableProfile.TICWATCH_WEAR_OS, ticwatch.options().get(0));

        WearableProfile.DisambiguationHint pixel = WearableProfile.disambiguateModelQuery("Pixel Watch");
        assertNotNull(pixel);
        assertEquals(1, pixel.options().size());
        assertEquals(WearableProfile.WEAR_OS_WATCH, pixel.options().get(0));

        WearableProfile.DisambiguationHint wearos = WearableProfile.disambiguateModelQuery("Wear OS");
        assertNotNull(wearos);
        assertEquals(5, wearos.options().size());
        assertTrue(wearos.options().contains(WearableProfile.OPPO_ONEPLUS_WATCH));
        assertTrue(wearos.options().contains(WearableProfile.WATCH_5));
        assertTrue(wearos.options().contains(WearableProfile.SAMSUNG_GALAXY_WATCH));
        assertTrue(wearos.options().contains(WearableProfile.TICWATCH_WEAR_OS));
        assertTrue(wearos.options().contains(WearableProfile.WEAR_OS_WATCH));

        WearableProfile.DisambiguationHint vivo = WearableProfile.disambiguateModelQuery("vivo WATCH 5");
        assertNotNull(vivo);
        assertTrue(vivo.options().isEmpty());
        assertTrue(vivo.message().contains("蓝河"));

        WearableProfile.DisambiguationHint zepp = WearableProfile.disambiguateModelQuery("华米");
        assertNotNull(zepp);
        assertTrue(zepp.options().isEmpty());
        assertTrue(zepp.message().contains("Zepp"));
        assertTrue(zepp.message().contains("应用商店"));
        assertTrue(zepp.message().contains("口袋车控"));
        assertFalse(zepp.message().contains("腕上车控"));

        WearableProfile.DisambiguationHint oppoWatch5 = WearableProfile.disambiguateModelQuery("OPPO Watch 5");
        assertNotNull(oppoWatch5);
        assertTrue(oppoWatch5.message().contains("关于手表"));

        WearableProfile.DisambiguationHint huawei = WearableProfile.disambiguateModelQuery("华为");
        assertNotNull(huawei);
        assertEquals(1, huawei.options().size());
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, huawei.options().get(0));
        assertTrue(huawei.message().contains("5555"));
        assertTrue(huawei.message().contains("GT"));
        assertTrue(huawei.message().contains("NEXT"));

        WearableProfile.DisambiguationHint redmi = WearableProfile.disambiguateModelQuery("红米");
        assertNotNull(redmi);
        assertEquals(2, redmi.options().size());
        assertEquals(WearableProfile.REDMI_WATCH_6, redmi.options().get(0));
        assertEquals(WearableProfile.REDMI_WATCH_5, redmi.options().get(1));
        assertTrue(redmi.message().contains("REDMI Watch 4"));
        assertTrue(redmi.message().contains("REDMI 手环 3"));
        assertTrue(redmi.message().contains("独立控车"));

        // HarmonyOS 5 must be classified as unsupported NEXT rather than misfiring Xiaomi S5 disambiguation
        assertNull(WearableProfile.disambiguateModelQuery("HarmonyOS 5"));
        assertNotNull(WearableProfile.classifyUnsupported("HarmonyOS 5", ""));

        WearableProfile.DisambiguationHint redmiS4 = WearableProfile.disambiguateModelQuery("红米 S4");
        assertNotNull(redmiS4);
        assertEquals(1, redmiS4.options().size());
        assertTrue(redmiS4.options().contains(WearableProfile.WATCH_S4));
        assertTrue(redmiS4.message().contains("REDMI Watch 4"));

        WearableProfile.DisambiguationHint s5 = WearableProfile.disambiguateModelQuery("S5");
        assertNotNull(s5);
        assertEquals(2, s5.options().size());
        assertTrue(s5.options().contains(WearableProfile.WATCH_S5));
        assertTrue(s5.options().contains(WearableProfile.WATCH_5));

        WearableProfile.DisambiguationHint band8 = WearableProfile.disambiguateModelQuery("小米手环 8");
        assertNotNull(band8);
        assertTrue(band8.options().contains(WearableProfile.BAND_8_PRO));

        WearableProfile.DisambiguationHint active = WearableProfile.disambiguateModelQuery("REDMI Watch 5 Active");
        assertNotNull(active);
        assertTrue(active.message().contains("D 类"));
    }

    @Test
    public void recognizesOlderUnsupportedBroadcastNamesWithTrailingBluetoothHexSuffixes() {
        for (String realBroadcastName : new String[]{
                "Xiaomi Smart Band 8 4F2A",
                "小米手环 8 NFC 9A0B",
                "Mi Smart Band 7 Pro A1B2",
                "Mi Band 6 00FF",
                "Redmi Watch 3 9C01",
                "Redmi Watch 2 7788",
                "Redmi Smart Band 3 1A2B",
                "Xiaomi Watch S1 8DCA",
                "Xiaomi Watch S1 Pro A1B2",
                "小米手表 S2_3F4E",
                "Xiaomi Watch Color 2 E5F6",
                "小米手表 Color 运动版 1A2B",
                "小米手环 9 活力版 1234",
                "REDMI Watch 6 活力版 A0B1",
                "红米手表 3 青春版 5566"
        }) {
            assertNull("Should not match supported profile: " + realBroadcastName,
                    WearableProfile.fromLogMetadata(realBroadcastName, ""));
            assertTrue("Should classify as unsupported: " + realBroadcastName,
                    WearableProfile.isUnsupportedXiaomiRtos(realBroadcastName, ""));
        }
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("我的日常手表", "mijia.watch.l61"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("运动手环", "hmpace.watch.l66"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("手表", "miwear.watch.q65acn"));
    }

    @Test
    public void mapsExtendedInternalCodesAndWatchH1SppV1Cleanly() {
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromLogMetadata("手环", "lchz.watch.m67ys"));
        assertEquals(WearableProfile.WATCH_H1,
                WearableProfile.fromLogMetadata("血压表", "mijia.watch.n60"));
        assertEquals(WearableProfile.WATCH_H1,
                WearableProfile.fromLogMetadata("血压表", "mijia.watch.n60e"));
        assertEquals(WearableProfile.WATCH_H1,
                WearableProfile.fromBluetoothName("小米腕部心电血压记录仪 12AB"));
        assertTrue(WearableProfile.WATCH_H1.prefersV1Spp());
        assertEquals(InstallTarget.BAND_LITE, WearableProfile.WATCH_H1.target);
        assertEquals(WearableProfile.Category.VELA_LITE_DEFAULT, WearableProfile.WATCH_H1.category);
        assertEquals(WearableProfile.WATCH_S3,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62lte"));
        assertEquals(WearableProfile.WATCH_S3,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62car"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.o63"));
        assertEquals(WearableProfile.WATCH_S5,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.p62lte"));
        assertEquals(WearableProfile.WATCH_S5,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.q63"));
        assertNull(WearableProfile.fromLogMetadata("阿强的 Redmi Watch 4 8DCA", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("阿强的 Redmi Watch 4 8DCA", ""));
    }
}
