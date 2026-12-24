package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearInstallStatusStoreTest {

    @Test
    public void recordsAndReadsVelaStandardLiteAndAndroidWatchInstalls() {
        Map<String, String> backing = new HashMap<>();
        WearInstallStatusStore.Store store = WearInstallStatusStore.mapStore(backing);

        assertNull(WearInstallStatusStore.read(store));

        // Vela Lite RPK install
        assertTrue(WearInstallStatusStore.recordInstall(
                store, InstallTarget.BAND_LITE, " 0.8.0 ", " 小米手环 9 ", 1766500000123L));
        WearInstallStatusStore.Record lite = WearInstallStatusStore.read(store);
        assertNotNull(lite);
        assertEquals("0.8.0", lite.version());
        assertEquals("vela", lite.targetHint());
        assertTrue(lite.lite());
        assertEquals("小米手环 9", lite.deviceLabel());
        assertEquals(1766500000123L, lite.installedAtMs());

        // Android Watch APK install overwrites with non-lite watch hint
        assertTrue(WearInstallStatusStore.recordInstall(
                store, InstallTarget.WATCH, "0.8.2", "小米 Watch S4 Sport", 1766500099000L));
        WearInstallStatusStore.Record watch = WearInstallStatusStore.read(store);
        assertNotNull(watch);
        assertEquals("0.8.2", watch.version());
        assertEquals("android_watch", watch.targetHint());
        assertFalse(watch.lite());
        assertEquals("小米 Watch S4 Sport", watch.deviceLabel());
        assertEquals(1766500099000L, watch.installedAtMs());
    }

    @Test
    public void rejectsPhoneTargetAndMalformedOrEmptyLocalPackageVersions() {
        Map<String, String> backing = new HashMap<>();
        WearInstallStatusStore.Store store = WearInstallStatusStore.mapStore(backing);

        assertTrue(WearInstallStatusStore.recordInstall(
                store, InstallTarget.BAND, "0.7.9", "REDMI Watch 5", 1766400000000L));

        assertFalse(WearInstallStatusStore.recordInstall(
                store, InstallTarget.PHONE, "0.9.1", "手机端", 1766400001000L));
        assertFalse(WearInstallStatusStore.recordInstall(
                store, InstallTarget.BAND, "", "本地未署名包", 1766400002000L));
        assertFalse(WearInstallStatusStore.recordInstall(
                store, InstallTarget.BAND, "custom-dev", "测试包", 1766400003000L));

        // Previous valid wearable record remains intact
        WearInstallStatusStore.Record preserved = WearInstallStatusStore.read(store);
        assertNotNull(preserved);
        assertEquals("0.7.9", preserved.version());
    }

    @Test
    public void enforcesCallerPackageAndUidOwnership() {
        String self = "com.otrong.carcontrol.installer";
        String phone = "com.otrong.carcontrol.phone";

        assertTrue(WearInstallStatusStore.isAuthorizedCaller(
                self, phone, phone, new String[]{phone}));
        assertTrue(WearInstallStatusStore.isAuthorizedCaller(
                self, phone, self, new String[]{self}));
        assertFalse("rejects third-party package",
                WearInstallStatusStore.isAuthorizedCaller(
                        self, phone, "com.evil.reader", new String[]{"com.evil.reader"}));
        assertFalse("rejects spoofed callingPackage mismatching Binder UID",
                WearInstallStatusStore.isAuthorizedCaller(
                        self, phone, phone, new String[]{"com.evil.reader"}));
        assertFalse(WearInstallStatusStore.isAuthorizedCaller(
                self, phone, "", new String[]{phone}));
        assertFalse(WearInstallStatusStore.isAuthorizedCaller(
                self, phone, phone, new String[]{}));
    }
}
