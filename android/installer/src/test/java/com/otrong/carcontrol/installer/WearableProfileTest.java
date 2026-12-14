package com.otrong.carcontrol.installer;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WearableProfileTest {
    @Test
    public void manualChoicesCoverEachWearablePackageOnce() {
        WearableProfile[] choices = WearableProfile.manualChoices();
        assertEquals(3, choices.length);
        assertEquals(InstallTarget.BAND_LITE, choices[0].target);
        assertEquals(InstallTarget.BAND, choices[1].target);
        assertEquals(WearableProfile.WATCH_5, choices[2]);
    }
}
