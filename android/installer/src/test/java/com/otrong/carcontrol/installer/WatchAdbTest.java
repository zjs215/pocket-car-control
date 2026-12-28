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
    public void installsOntoAndroidWearOsSamsungTicWatchPixelOppoOnePlusAndHarmonyWatchesWhileRejectingPhonesAndNonApkWatches() {
        assertTrue(WatchAdb.isWatch("M2501W1", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 6", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 2 Pro", ""));
        assertTrue(WatchAdb.isWatch("Wear OS", "feature:android.hardware.type.watch\r\n"));

        // Samsung Galaxy Watch4-8 / Ultra / FE (Wear OS Powered by Samsung)
        assertTrue(WatchAdb.isWatch("SM-R860", ""));
        assertTrue(WatchAdb.isWatch("SM-R861", ""));
        assertTrue(WatchAdb.isWatch("SM-R890", ""));
        assertTrue(WatchAdb.isWatch("SM-R910", ""));
        assertTrue(WatchAdb.isWatch("SM-R920", ""));
        assertTrue(WatchAdb.isWatch("SM-R960", ""));
        assertTrue(WatchAdb.isWatch("SM-L300", ""));
        assertTrue(WatchAdb.isWatch("SM-L315F", ""));
        assertTrue(WatchAdb.isWatch("SM-L500", ""));
        assertTrue(WatchAdb.isWatch("SM-L7050", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch4", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch5 Pro", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch6 Classic (A1B2)", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch7", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch Ultra", ""));
        assertTrue(WatchAdb.isWatch("Galaxy Watch FE", ""));

        // Mobvoi TicWatch Wear OS & Google Pixel Watch / standard Wear OS watches
        assertTrue(WatchAdb.isWatch("TicWatch Pro 3 Ultra", ""));
        assertTrue(WatchAdb.isWatch("TicWatch Pro X", ""));
        assertTrue(WatchAdb.isWatch("TicWatch Pro 5", ""));
        assertTrue(WatchAdb.isWatch("TicWatch Pro 5 Enduro", ""));
        assertTrue(WatchAdb.isWatch("TicWatch Atlas", ""));
        assertTrue(WatchAdb.isWatch("TicWatch E3", ""));
        assertTrue(WatchAdb.isWatch("TicWatch C2+", ""));
        assertTrue(WatchAdb.isWatch("WH12018", ""));
        assertTrue(WatchAdb.isWatch("Google Pixel Watch", ""));
        assertTrue(WatchAdb.isWatch("Google Pixel Watch 2", ""));
        assertTrue(WatchAdb.isWatch("Pixel Watch 3", ""));
        assertTrue(WatchAdb.isWatch("Fossil Gen 6", ""));
        assertTrue(WatchAdb.isWatch("Montblanc Summit 3", ""));
        assertTrue(WatchAdb.isWatch("Suunto 7", ""));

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

        // Phones, tablets, Tizen, BlueOS, and RTOS-only watches must be strictly rejected
        assertFalse(WatchAdb.isWatch("Android phone", "feature:android.hardware.type.watch.fake\n"));
        assertFalse(WatchAdb.isWatch("ALN-AL10", "default", ""));
        assertFalse(WatchAdb.isWatch("SM-S9280", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("Galaxy Watch3", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("Galaxy Watch Active2", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("Galaxy Fit3", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("SM-R840", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("SM-R820", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("SM-R500", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("TicWatch GTH", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("TicWatch GTK", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("vivo WATCH 5", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("iQOO WATCH GT", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("OPPO Find X8 Pro", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("OPPO Watch Free", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("OPPO Watch S", "nosdcard,watch", ""));
        assertFalse(WatchAdb.isWatch("OnePlus Watch", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI Mate 60 Pro+", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH GT 4", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH 5", "default", ""));
    }

    @Test
    public void prioritizesDaemonlessDadbForPort5555AndLegacyDirectChannels() {
        assertTrue(WatchAdb.shouldTryDadbFirst(WatchAdb.LEGACY_ADB_PORT, false));
        assertTrue(WatchAdb.shouldTryDadbFirst(WatchAdb.LEGACY_ADB_PORT, true));
        assertTrue(WatchAdb.shouldTryDadbFirst(41235, true));
        assertFalse(WatchAdb.shouldTryDadbFirst(41235, false));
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

    @Test
    public void parsesSelfUpdateAppOpsAndDumpsysPermissionAcrossAndroid9ToAndroid16() {
        assertEquals("appops set com.otrong.carcontrol.watch REQUEST_INSTALL_PACKAGES allow",
                WatchAdb.GRANT_SELF_UPDATE_APPOPS_COMMAND);
        assertEquals("appops get com.otrong.carcontrol.watch REQUEST_INSTALL_PACKAGES",
                WatchAdb.QUERY_SELF_UPDATE_APPOPS_COMMAND);

        assertTrue(WatchAdb.isSelfUpdateAppOpsAllowed("REQUEST_INSTALL_PACKAGES: allow; time=+1s240ms ago\n"));
        assertTrue(WatchAdb.isSelfUpdateAppOpsAllowed("Uid mode: allow\r\n"));
        assertTrue(WatchAdb.isSelfUpdateAppOpsAllowed(
                "Uid mode: allow\nREQUEST_INSTALL_PACKAGES: allow; time=+5m ago; rejectTime=+1d ago\n"));

        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed("REQUEST_INSTALL_PACKAGES: default\n"));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed("REQUEST_INSTALL_PACKAGES: ignore; rejectTime=+2s ago\n"));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed("Uid mode: deny\nREQUEST_INSTALL_PACKAGES: allow\n"));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed("No operations.\n"));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed("Error: Unknown operation string: REQUEST_INSTALL_PACKAGES\n"));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed(""));
        assertFalse(WatchAdb.isSelfUpdateAppOpsAllowed(null));

        String newWatchDumpsys = "Packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (7f2a190):\n"
                + "    versionCode=176 minSdk=28 targetSdk=35\n"
                + "    versionName=1.1.3\n"
                + "    requested permissions:\n"
                + "      android.permission.BLUETOOTH_CONNECT\n"
                + "      android.permission.REQUEST_INSTALL_PACKAGES\n";
        assertTrue(WatchAdb.dumpsysDeclaresSelfUpdatePermission(newWatchDumpsys));

        String oldWatchDumpsys = "Packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (7f2a190):\n"
                + "    versionCode=173 minSdk=28 targetSdk=35\n"
                + "    versionName=1.1.0\n"
                + "    requested permissions:\n"
                + "      android.permission.BLUETOOTH_CONNECT\n"
                + "Hidden system packages:\n"
                + "  Package [com.otrong.carcontrol.watch] (hidden):\n"
                + "      android.permission.REQUEST_INSTALL_PACKAGES\n";
        assertFalse(WatchAdb.dumpsysDeclaresSelfUpdatePermission(oldWatchDumpsys));
        assertFalse(WatchAdb.dumpsysDeclaresSelfUpdatePermission(""));
        assertFalse(WatchAdb.dumpsysDeclaresSelfUpdatePermission(null));
    }
}
