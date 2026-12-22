package com.otrong.carcontrol.installer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
        assertEquals(WearableProfile.WATCH_S4,
                WearableProfile.fromBluetoothName("小米 Watch S4 eSIM 41mm"));
        assertEquals(WearableProfile.BAND_10_PRO,
                WearableProfile.fromLogMetadata("阿强的小米手环 10 Pro", ""));
        assertEquals(WearableProfile.VELA_WATCH,
                WearableProfile.fromLogMetadata("日常手表", "REDMI Watch 5 eSIM"));
    }

    @Test
    public void excludesActiveAndLiteNonVelaVariantsFromAutoClaim() {
        assertNull(WearableProfile.fromLogMetadata("Xiaomi Smart Band 9 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Active", ""));
        assertNull(WearableProfile.fromLogMetadata("REDMI Watch 5 Lite", ""));
        assertNull(WearableProfile.fromLogMetadata("LynkCoVehicle_1234", ""));
    }
}
