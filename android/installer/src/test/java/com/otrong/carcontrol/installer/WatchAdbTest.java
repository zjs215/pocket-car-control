package com.otrong.carcontrol.installer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;

public class WatchAdbTest {
    @Test
    public void installsOntoAndroidWearOsOppoOnePlusAndHarmonyDualFrameworkWatchesWhileRejectingPhones() {
        assertTrue(WatchAdb.isWatch("M2501W1", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 6", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 2 Pro", ""));
        assertTrue(WatchAdb.isWatch("Wear OS", "feature:android.hardware.type.watch\r\n"));

        // OPPO Watch full-smart series & OnePlus Watch 2/3 hardware models and internal codes
        assertTrue(WatchAdb.isWatch("OPPO Watch", "nosdcard,watch", ""));
        assertTrue(WatchAdb.isWatch("OW19W1", ""));
        assertTrue(WatchAdb.isWatch("OW20W1", ""));
        assertTrue(WatchAdb.isWatch("OWW231", ""));
        assertTrue(WatchAdb.isWatch("OWW251", ""));
        assertTrue(WatchAdb.isWatch("OWWE261", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch 3 Pro", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch 4 Pro", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch SE", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch X2", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch X2 Mini", ""));
        assertTrue(WatchAdb.isWatch("OPPO Watch X3", ""));
        assertTrue(WatchAdb.isWatch("OnePlus Watch 2", ""));
        assertTrue(WatchAdb.isWatch("OnePlus Watch 2R", ""));
        assertTrue(WatchAdb.isWatch("OnePlus Watch 3", ""));
        assertTrue(WatchAdb.isWatch("OPWWE231", ""));

        // Huawei WATCH 3 / 4 HarmonyOS 2-4 dual-framework hardware model codes & names
        assertTrue(WatchAdb.isWatch("GLL-AL04", ""));
        assertTrue(WatchAdb.isWatch("GLL-AL01", ""));
        assertTrue(WatchAdb.isWatch("MDS-AL00", ""));
        assertTrue(WatchAdb.isWatch("ARC-AL00", ""));
        assertTrue(WatchAdb.isWatch("MDS-AL10", ""));
        assertTrue(WatchAdb.isWatch("LNA-AL00", ""));
        assertTrue(WatchAdb.isWatch("HUAWEI WATCH 3 Pro", ""));
        assertTrue(WatchAdb.isWatch("HUAWEI WATCH 4 Pro", ""));
        assertTrue(WatchAdb.isWatch("Unknown DualOS Watch", "nosdcard,watch", ""));

        // Phones, tablets, and RTOS-only watches must be strictly rejected
        assertFalse(WatchAdb.isWatch("Android phone", "feature:android.hardware.type.watch.fake\n"));
        assertFalse(WatchAdb.isWatch("ALN-AL10", "default", ""));
        assertFalse(WatchAdb.isWatch("OPPO Find X8 Pro", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("OPPO Watch Free", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("OPPO Watch S", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("OnePlus Watch", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI Mate 60 Pro+", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH GT 4", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH 5", "default", ""));
    }

    @Test
    public void acceptsPrivateNumericAdbEndpointsAndLegacyPort5555() throws Exception {
        assertEquals("192.168.1.24", WatchAdb.localIp(" 192.168.1.24 "));
        assertTrue(WatchAdb.localIp("[fd23::9012]").startsWith("fd23:"));
        assertEquals(38155, WatchAdb.port("38155"));
        assertEquals(WatchAdb.LEGACY_ADB_PORT, WatchAdb.port("5555"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("300.168.1.24"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("8.8.8.8"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("watch.example.com"));
        assertThrows(IllegalArgumentException.class, () -> WatchAdb.port("65536"));
    }

    @Test
    public void readsOnlyTheExactInstalledPackageAndDistinguishesCommandErrors() throws Exception {
        assertEquals(53, WatchAdb.installedCode("package:com.otrong.carcontrol.watch.preview versionCode:72\r\n"
                + "package:com.otrong.carcontrol.watch versionCode:53\r\n"));
        assertEquals(0, WatchAdb.installedCode(""));
        assertEquals(0, WatchAdb.installedCode("package:com.otrong.carcontrol.watch.preview versionCode:72\n"
                + "package:com.garage.bandcontrol versionCode:71\n"
                + "package:com.otrong.carcontrol.phone versionCode:70\n"));
        assertThrows(IOException.class, () -> WatchAdb.installedCode("Error: command unavailable\n"));
        assertThrows(IOException.class, () -> WatchAdb.installedCode("package:com.otrong.carcontrol.watch versionCode:unknown\n"));
    }

    @Test
    public void parsesDumpsysPackageAcrossApi27ToApi36WithoutRequiringShowVersionCodeFlag() {
        String android8Dumpsys = "Packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (7f2a190):\n"
                + "    userId=10084\n"
                + "    versionCode=159 minSdk=26 targetSdk=34\n"
                + "    versionName=0.9.5\n"
                + "Hidden system packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (old):\n"
                + "    versionCode=100 minSdk=26 targetSdk=34\n"
                + "    versionName=0.5.0\n";
        AppUpdate.Installed parsed = WatchAdb.parseDumpsysInstalled(android8Dumpsys);
        assertNotNull(parsed);
        assertEquals(159L, parsed.code());
        assertEquals("0.9.5", parsed.version());

        assertNull(WatchAdb.parseDumpsysInstalled("Packages:\n  Unable to find package: com.otrong.carcontrol.watch\n"));
        assertNull(WatchAdb.parseDumpsysInstalled("Hidden system packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (old):\n    versionCode=100\n    versionName=0.5.0\n"));
    }

    @Test
    public void resolvesActiveLauncherAliasWhenUserSwitchedWatchIconStyle() {
        assertEquals("am start -n com.otrong.carcontrol.watch/com.garage.bandcontrol.LauncherIconCoral",
                WatchAdb.resolveLaunchCommand("priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
                        + "com.otrong.carcontrol.watch/com.garage.bandcontrol.LauncherIconCoral\n"));
        assertEquals(WatchAdb.WATCH_LAUNCH_COMMAND,
                WatchAdb.resolveLaunchCommand("No activity found\n"));
        assertEquals(WatchAdb.WATCH_LAUNCH_COMMAND,
                WatchAdb.resolveLaunchCommand(""));
    }

    @Test
    public void flagsSignatureConflictAndExtractsWlanIpv4ForUsbToWirelessBridge() {
        InstallFailure sigConflict = WatchAdb.toInstallFailure("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package signatures do not match]");
        assertTrue(sigConflict.isSignatureConflict());
        assertTrue(sigConflict.getMessage().contains("卸载旧版"));

        InstallFailure restricted = WatchAdb.toInstallFailure("Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]");
        assertFalse(restricted.isSignatureConflict());
        assertTrue(restricted.getMessage().contains("监控 ADB 安装应用"));

        assertEquals("192.168.43.128",
                WatchAdb.extractWlanIpv4("9: wlan0    inet 192.168.43.128/24 brd 192.168.43.255 scope global wlan0"));
        assertEquals("", WatchAdb.extractWlanIpv4("1: lo    inet 127.0.0.1/8 scope host lo"));
    }
}
