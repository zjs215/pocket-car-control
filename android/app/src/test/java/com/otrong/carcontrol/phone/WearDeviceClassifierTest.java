package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;
import com.otrong.carcontrol.wear.WearDeviceClassifier.Classification;
import com.otrong.carcontrol.wear.WearDeviceClassifier.Ecosystem;
import com.otrong.carcontrol.wear.WearDeviceClassifier.ScreenFormFactor;
import com.otrong.carcontrol.wear.WearDeviceClassifier.VelaGeneration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WearDeviceClassifierTest {

    @Test
    public void classifiesFourSupportedEcosystemsWithExactInstallerProfilesAndVelaGenerations() {
        Classification band8Pro = WearDeviceClassifier.classify("Xiaomi Smart Band 8 Pro 3A1C");
        assertEquals(Ecosystem.XIAOMI_VELA, band8Pro.ecosystem());
        assertEquals(VelaGeneration.SPP_V1, band8Pro.velaGeneration());
        assertEquals(ScreenFormFactor.RECT, band8Pro.screenFormFactor());
        assertEquals("BAND_8_PRO", band8Pro.installerProfileKey());
        assertTrue(band8Pro.prefersLiteRpk());

        Classification band10Pro = WearDeviceClassifier.classify("小米手环 10 Pro NFC");
        assertEquals(Ecosystem.XIAOMI_VELA, band10Pro.ecosystem());
        assertEquals(VelaGeneration.VELA_V2, band10Pro.velaGeneration());
        assertEquals(ScreenFormFactor.RECT, band10Pro.screenFormFactor());
        assertEquals("BAND_10_PRO", band10Pro.installerProfileKey());
        assertFalse(band10Pro.prefersLiteRpk());

        Classification band11 = WearDeviceClassifier.classify("小米手环11 陶瓷版");
        assertEquals(Ecosystem.XIAOMI_VELA, band11.ecosystem());
        assertEquals(ScreenFormFactor.CAPSULE, band11.screenFormFactor());
        assertEquals("STRAIGHT_BAND", band11.installerProfileKey());
        assertTrue(band11.prefersLiteRpk());

        Classification redmiWatch6 = WearDeviceClassifier.classify("REDMI Watch 6 88AB");
        assertEquals(Ecosystem.XIAOMI_VELA, redmiWatch6.ecosystem());
        assertEquals(ScreenFormFactor.SQUARE, redmiWatch6.screenFormFactor());
        assertEquals("REDMI_WATCH_6", redmiWatch6.installerProfileKey());

        Classification watchS4 = WearDeviceClassifier.classify("Xiaomi Watch S4 41mm");
        assertEquals(Ecosystem.XIAOMI_VELA, watchS4.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, watchS4.screenFormFactor());
        assertEquals("WATCH_S4", watchS4.installerProfileKey());

        Classification watch5 = WearDeviceClassifier.classify("Xiaomi Watch 5 eSIM");
        assertEquals(Ecosystem.ANDROID_WATCH_APK, watch5.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, watch5.screenFormFactor());
        assertEquals("WATCH_5", watch5.installerProfileKey());
        assertTrue(watch5.xiaomiAndroidWatch());

        Classification huaweiMds20 = WearDeviceClassifier.classify("HUAWEI MDS-AL20");
        assertEquals(Ecosystem.ANDROID_WATCH_APK, huaweiMds20.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, huaweiMds20.screenFormFactor());
        assertEquals("HUAWEI_WATCH_3_4", huaweiMds20.installerProfileKey());

        Classification vivoWatch6 = WearDeviceClassifier.classify("vivo WATCH 6 C5F");
        assertEquals(Ecosystem.VIVO_BLUEOS, vivoWatch6.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, vivoWatch6.screenFormFactor());

        Classification amazfitBalance = WearDeviceClassifier.classify("Amazfit Balance");
        assertEquals(Ecosystem.HUAMI_ZEPP, amazfitBalance.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, amazfitBalance.screenFormFactor());
    }

    @Test
    public void distinguishesSquareVersusRoundAcrossOppoVivoHuaweiAndAmazfitFamilies() {
        // OPPO Watch 1-4 Pro / SE are square, whereas OPPO Watch X / X2 / X3 & OnePlus Watch 2/3 are round
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("OPPO Watch 4 Pro").screenFormFactor());
        assertEquals("OPPO_ONEPLUS_WATCH",
                WearDeviceClassifier.classify("OPPO Watch 4 Pro").installerProfileKey());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("OPPO Watch SE").screenFormFactor());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("OWW221").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("OPPO Watch X2").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("OnePlus Watch 2R").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("OWW251").screenFormFactor());

        // vivo WATCH GT / GT 2 are square, whereas HUAWEI WATCH GT series & vivo WATCH 3/5/6 are round
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("vivo WATCH GT 2").screenFormFactor());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("iQOO WATCH GT").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 4-8AB").screenFormFactor());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 4-8AB").ecosystem());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 7-E64").ecosystem());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 7-E64").screenFormFactor());
        assertTrue(WearDeviceClassifier.classify("HUAWEI WATCH GT 7-E64").isSupportedWearable());
        assertFalse(WearDeviceClassifier.classify("HUAWEI WATCH GT 7-E64").ecosystem().isInstallerSupported());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 6 Pro-3F2").ecosystem());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH GT Runner").ecosystem());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("WATCH GT Cyber").ecosystem());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH Ultimate-9C0").ecosystem());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH FIT 3-A12").ecosystem());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("HUAWEI WATCH FIT 3-A12").screenFormFactor());
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("华为 WATCH FIT 4 Pro").ecosystem());

        // HarmonyOS NEXT Stage smartwatches (WATCH 5 / 6+ / Ultimate 2 / SOC-AL00 / RTS-AL00)
        Classification hwWatch5 = WearDeviceClassifier.classify("HUAWEI WATCH 5-A3F");
        assertEquals(Ecosystem.HUAWEI_STAGE, hwWatch5.ecosystem());
        assertEquals(ScreenFormFactor.ROUND, hwWatch5.screenFormFactor());
        assertTrue(hwWatch5.isSupportedWearable());
        assertFalse(hwWatch5.ecosystem().isInstallerSupported());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("华为 WATCH 5 Pro").ecosystem());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("华为 WATCH 十周年款").ecosystem());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("HUAWEI WATCH 6-88A").ecosystem());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("SOC-AL00").ecosystem());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("RTS-AL00").ecosystem());
        assertEquals(Ecosystem.HUAWEI_STAGE,
                WearDeviceClassifier.classify("HUAWEI WATCH Ultimate 2-9C0").ecosystem());
        // Ensure WATCH GT 5 Pro and 1st-gen Ultimate remain HUAWEI_LITE
        assertEquals(Ecosystem.HUAWEI_LITE,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 5 Pro").ecosystem());

        // Amazfit Bip / GTS / Active (1st gen) / Active 2 Square are square; GTR / T-Rex / Active 2 (round) are round
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("Amazfit Bip 5").screenFormFactor());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("Amazfit GTS 4 Mini").screenFormFactor());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("Amazfit Active").screenFormFactor());
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.classify("Amazfit Active 2 Square").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("Amazfit Active 2").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("Amazfit GTR 4").screenFormFactor());
        assertEquals(ScreenFormFactor.ROUND,
                WearDeviceClassifier.classify("Amazfit T-Rex 3").screenFormFactor());
    }

    @Test
    public void excludesClosedRtosModelsAndNonWearableAudioOrCarInfotainment() {
        assertEquals(Ecosystem.UNSUPPORTED_REDMI_WATCH_4,
                WearDeviceClassifier.classify("Redmi Watch 4 32DA").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_REDMI_WATCH_4,
                WearDeviceClassifier.classify("lchz.watch.n65").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_XIAOMI_RTOS,
                WearDeviceClassifier.classify("Xiaomi Smart Band 8 4F2A").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("OPPO Watch S2").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("OWW265").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH GT-1A2").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 2-8AB").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 2 Pro").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH GT 2e").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH FIT-123").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH FIT mini").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI Band 9-1A2").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH D2").ecosystem());
        assertEquals(Ecosystem.UNSUPPORTED_OTHER_RTOS,
                WearDeviceClassifier.classify("HUAWEI WATCH Buds").ecosystem());

        assertEquals(Ecosystem.NON_WEARABLE,
                WearDeviceClassifier.classify("AirPods Pro").ecosystem());
        assertEquals(Ecosystem.NON_WEARABLE,
                WearDeviceClassifier.classify("LYNK&CO Vehicle").ecosystem());
        assertEquals(Ecosystem.NON_WEARABLE,
                WearDeviceClassifier.classify("My Car", 0, WearDeviceClassifier.BT_CLASS_CAR_AUDIO).ecosystem());
        assertEquals(Ecosystem.UNKNOWN_WEARABLE,
                WearDeviceClassifier.classify("Custom Wrist", WearDeviceClassifier.BT_MAJOR_WEARABLE, 0).ecosystem());
    }

    @Test
    public void classifiesWatchH1AsSppV1PreferringLiteAndRoutesLiteAutoLaunchDirectlyToRound() {
        WearDeviceClassifier.Classification h1Bt = WearDeviceClassifier.classify("Xiaomi Watch H1 E B0F9");
        assertEquals(Ecosystem.XIAOMI_VELA, h1Bt.ecosystem());
        assertEquals(WearDeviceClassifier.ScreenFormFactor.ROUND, h1Bt.screenFormFactor());
        assertEquals(WearDeviceClassifier.VelaGeneration.SPP_V1, h1Bt.velaGeneration());
        assertEquals("WATCH_H1", h1Bt.installerProfileKey());
        assertTrue(h1Bt.prefersLiteRpk());

        WearDeviceClassifier.Classification h1Code = WearDeviceClassifier.classify("mijia.watch.n60e");
        assertEquals(Ecosystem.XIAOMI_VELA, h1Code.ecosystem());
        assertEquals(WearDeviceClassifier.ScreenFormFactor.ROUND, h1Code.screenFormFactor());
        assertTrue(h1Code.prefersLiteRpk());

        assertEquals("/round", XiaomiLink.resolveAutoLaunchEntryPath(
                true, java.util.Collections.<String>emptyList(), "小米 Watch H1 / H1 E（血压手表）"));
        assertEquals("/round", XiaomiLink.resolveAutoLaunchEntryPath(
                true, java.util.Collections.singletonList("Xiaomi Watch H1 E"), ""));
        assertEquals("/garage", XiaomiLink.resolveAutoLaunchEntryPath(
                false, java.util.Collections.singletonList("Xiaomi Watch S4"), "小米 Watch S4"));
        assertEquals("/garage", XiaomiLink.resolveAutoLaunchEntryPath(
                true, java.util.Collections.singletonList("小米手环 8 Pro"), "小米手环 8 Pro"));
    }
}
