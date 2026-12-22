package com.otrong.carcontrol.installer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
    }

    @Test
    public void recognizesEditionSuffixesAndLogMetadata() {
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromBluetoothName("小米手环 9 陶瓷版"));
        assertEquals(WearableProfile.BAND_9_PRO,
                WearableProfile.fromBluetoothName("小米手环 9 Pro NFC版"));
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromBluetoothName("小米手环 8 Pro 原神定制版") == null
                        ? WearableProfile.fromLogMetadata("小米手环 8 Pro 原神定制版", "")
                        : WearableProfile.fromBluetoothName("小米手环 8 Pro 原神定制版"));
        assertEquals(WearableProfile.REDMI_WATCH_4,
                WearableProfile.fromBluetoothName("REDMI Watch 4 eSIM"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromBluetoothName("小米 Watch S4 eSIM 41mm"));
        assertEquals(WearableProfile.BAND_10_PRO,
                WearableProfile.fromLogMetadata("阿强的小米手环 10 Pro", ""));
        assertEquals(WearableProfile.VELA_WATCH,
                WearableProfile.fromLogMetadata("日常手表", "REDMI Watch 5 eSIM"));
    }

    @Test
    public void mapsXiaomiInternalModelCodesToExactProtocolProfiles() {
        assertEquals(WearableProfile.BAND_8_PRO,
                WearableProfile.fromLogMetadata("我的手环", "lchz.watch.m67"));
        assertEquals(WearableProfile.REDMI_WATCH_4,
                WearableProfile.fromLogMetadata("日常手表", "lchz.watch.n65"));
        assertEquals(WearableProfile.BAND_10_PRO,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.p67cn"));
        assertEquals(WearableProfile.BAND_9_PRO,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.n67"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.n66"));
        assertEquals(WearableProfile.STRAIGHT_BAND,
                WearableProfile.fromLogMetadata("手环", "miwear.watch.o66nfc"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62s"));
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.o62"));
        assertEquals(WearableProfile.VELA_WATCH,
                WearableProfile.fromLogMetadata("手表", "mijia.watch.n62"));
        assertEquals(WearableProfile.VELA_WATCH,
                WearableProfile.fromLogMetadata("手表", "miwear.watch.o65"));
    }

    @Test
    public void identifiesSppV1PreferredAndFallbackProfiles() {
        assertTrue(WearableProfile.BAND_8_PRO.prefersV1Spp());
        assertTrue(WearableProfile.REDMI_WATCH_4.prefersV1Spp());
        assertFalse(WearableProfile.BAND_9_PRO.prefersV1Spp());
        assertFalse(WearableProfile.BAND_10_PRO.prefersV1Spp());
        assertFalse(WearableProfile.STRAIGHT_BAND.prefersV1Spp());

        assertTrue(WearableProfile.MANUAL_LITE.allowsV1SppFallback());
        assertTrue(WearableProfile.MANUAL_FULL.allowsV1SppFallback());
        assertTrue(WearableProfile.VELA_WATCH.allowsV1SppFallback());
        assertFalse(WearableProfile.BAND_10_PRO.allowsV1SppFallback());
    }

    @Test
    public void excludesActiveLiteAndRtosModelsAndFlagsUnsupportedXiaomiRtos() {
        assertNull(WearableProfile.fromLogMetadata("小米手环 8", "miwear.watch.m66"));
        assertNull(WearableProfile.fromLogMetadata("小米手环 7 Pro", "hqbd3.watch.l67"));
        assertNull(WearableProfile.fromLogMetadata("Xiaomi Smart Band 9 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Lite", ""));
        assertNull(WearableProfile.fromLogMetadata("LynkCoVehicle_1234", ""));

        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("小米手环 8", "miwear.watch.m66"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("Xiaomi Smart Band 8 NFC", ""));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("小米手环 7 Pro", "hqbd3.watch.l67"));
        assertTrue(WearableProfile.isUnsupportedXiaomiRtos("REDMI Watch 5 Active", ""));
        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("小米手环 8 Pro", "lchz.watch.m67"));
        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("红米手表 4", "lchz.watch.n65"));
        assertFalse(WearableProfile.isUnsupportedXiaomiRtos("LynkCoVehicle_1234", ""));
    }
}
