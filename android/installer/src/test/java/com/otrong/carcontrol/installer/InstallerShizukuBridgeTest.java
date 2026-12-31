package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for Shizuku 2.0 (F4) installer silent APK installation,
 * Xiaomi HyperOS {@code -i com.android.shell} compliance, MediaTek + Shizuku 13.6.0 preflight guard,
 * and Wear OS / HarmonyOS watch SoftAP helper guidance.
 */
public final class InstallerShizukuBridgeTest {

    private static final int MIN_SHIZUKU_INSTALLER_VERSION_CODE = 108;
    private static final Pattern VERSION_CODE_PATTERN =
            Pattern.compile("(?m)^\\s*versionCode\\s+(\\d+)\\b");
    private static final Pattern VERSION_NAME_PATTERN =
            Pattern.compile("(?m)^\\s*versionName\\s+['\"](\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}(?:-[0-9A-Za-z.-]+)?)['\"]");

    @Test
    public void buildStreamingPmInstallCommandDeclaresComAndroidShellInstallerForHyperOs() {
        String[] cmd = InstallerShizukuBridge.buildStreamingPmInstallCommand(8_388_608);
        assertArrayEquals(
                new String[]{"pm", "install", "-r", "-i", "com.android.shell", "-S", "8388608"},
                cmd);
    }

    @Test
    public void preflightBlocksMediaTekWithOfficialShizuku1360AndAllowsHealthyCombinations() {
        assertTrue(InstallerShizukuBridge.isMediaTekPlatform("mt6989", "", "", ""));
        assertTrue(InstallerShizukuBridge.isMediaTekPlatform("qcom", "", "MediaTek", "Dimensity 9300"));
        assertFalse(InstallerShizukuBridge.isMediaTekPlatform("qcom", "kalama", "Qualcomm", "SM8650"));

        assertTrue(InstallerShizukuBridge.isOfficialShizuku1360("13.6.0"));
        assertTrue(InstallerShizukuBridge.isOfficialShizuku1360("13.6.0.r1086"));
        assertFalse(InstallerShizukuBridge.isOfficialShizuku1360("13.5.4"));
        assertFalse(InstallerShizukuBridge.isOfficialShizuku1360("13.6.0-shizuku-next"));

        InstallerShizukuBridge.PreflightVerdict mtk1360 =
                InstallerShizukuBridge.evaluateSilentInstallPreflight(
                        true, "mt6897", "k6897v1_64", "MediaTek", "MT6897", "13.6.0");
        assertFalse(mtk1360.allowed());
        assertTrue(mtk1360.fallbackReason().contains("天玑"));
        assertTrue(mtk1360.fallbackReason().contains("13.6.0"));

        InstallerShizukuBridge.PreflightVerdict mtk1354 =
                InstallerShizukuBridge.evaluateSilentInstallPreflight(
                        true, "mt6897", "k6897v1_64", "MediaTek", "MT6897", "13.5.4");
        assertTrue(mtk1354.allowed());

        InstallerShizukuBridge.PreflightVerdict snapdragon1360 =
                InstallerShizukuBridge.evaluateSilentInstallPreflight(
                        true, "qcom", "pineapple", "Qualcomm", "SM8650", "13.6.0");
        assertTrue(snapdragon1360.allowed());
    }

    @Test
    public void parsePmInstallOutputHandlesSuccessUserRestrictedDowngradeAndSignatureConflict() {
        InstallerShizukuBridge.SilentInstallResult ok =
                InstallerShizukuBridge.parsePmInstallOutput(0, "Success\n");
        assertTrue(ok.succeeded());
        assertEquals("", ok.fallbackNotice());

        InstallerShizukuBridge.SilentInstallResult hyperOsRestricted =
                InstallerShizukuBridge.parsePmInstallOutput(
                        1, "Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]");
        assertFalse(hyperOsRestricted.succeeded());
        assertTrue(hyperOsRestricted.fallbackNotice().contains("USB 安装"));
        assertTrue(hyperOsRestricted.fallbackNotice().contains("USB 调试（安全设置）"));

        InstallerShizukuBridge.SilentInstallResult colorOsRestricted =
                InstallerShizukuBridge.parsePmInstallOutput(
                        1, "java.lang.SecurityException: The permission of ADB is limited");
        assertFalse(colorOsRestricted.succeeded());
        assertTrue(colorOsRestricted.fallbackNotice().contains("禁止权限监控"));

        InstallerShizukuBridge.SilentInstallResult downgrade =
                InstallerShizukuBridge.parsePmInstallOutput(
                        1, "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]");
        assertFalse(downgrade.succeeded());
        assertTrue(downgrade.fallbackNotice().contains("更高构建号"));

        InstallerShizukuBridge.SilentInstallResult sigMismatch =
                InstallerShizukuBridge.parsePmInstallOutput(
                        1, "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package signatures do not match]");
        assertFalse(sigMismatch.succeeded());
        assertTrue(sigMismatch.fallbackNotice().contains("签名来源不一致"));
    }

    @Test
    public void formatWatchHotspotGuidanceAppendsActionOnlyWhenShizukuIsRunning() {
        String base = "暂未收到手表广播，路由器可能开启了 AP 隔离";
        assertEquals(base, InstallerShizukuBridge.formatWatchHotspotGuidance(base, false, false));

        String unauthorized = InstallerShizukuBridge.formatWatchHotspotGuidance(base, true, false);
        assertTrue(unauthorized.startsWith(base));
        assertTrue(unauthorized.contains("授权 Shizuku 一键开启手机热点"));

        String authorized = InstallerShizukuBridge.formatWatchHotspotGuidance(base, true, true);
        assertTrue(authorized.startsWith(base));
        assertTrue(authorized.contains("通过 Shizuku 一键开启手机热点"));
    }

    @Test
    public void installerSourceGuardsVerifyManifestIconVersionAndWiring() throws Exception {
        Path installerRoot = locateInstallerRoot();
        String buildGradle = new String(
                Files.readAllBytes(installerRoot.resolve("build.gradle")), StandardCharsets.UTF_8);
        String manifest = new String(
                Files.readAllBytes(installerRoot.resolve("src/main/AndroidManifest.xml")),
                StandardCharsets.UTF_8);
        String releaseCtrl = new String(
                Files.readAllBytes(installerRoot.resolve(
                        "src/main/java/com/otrong/carcontrol/installer/ReleaseUpdateController.java")),
                StandardCharsets.UTF_8);
        String watchCtrl = new String(
                Files.readAllBytes(installerRoot.resolve(
                        "src/main/java/com/otrong/carcontrol/installer/WatchInstallController.java")),
                StandardCharsets.UTF_8);

        assertTrue(buildGradle.contains("dev.rikka.shizuku:api:13.1.5"));
        assertTrue("installer/build.gradle must declare valid monotonic versionCode/versionName",
                hasValidInstallerVersionDeclaration(buildGradle));

        // Must preserve original purple adaptive launcher icon and declare ShizukuProvider
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_installer\""));
        assertTrue(manifest.contains("android:roundIcon=\"@mipmap/ic_installer\""));
        assertTrue(manifest.contains("rikka.shizuku.ShizukuProvider"));
        assertTrue(manifest.contains("${applicationId}.shizuku"));

        assertTrue(releaseCtrl.contains("InstallerShizukuBridge.trySilentInstallApk("));
        assertTrue(watchCtrl.contains("InstallerShizukuBridge.tryStartWifiHotspotViaShizuku()"));
    }

    @Test
    public void versionDeclarationGuardAcceptsPreviewAndReleaseBumpsWhileRejectingDowngrade() {
        assertTrue(hasValidInstallerVersionDeclaration(
                "    defaultConfig {\n        versionCode 108\n        versionName '1.0.4'\n    }\n"));
        assertTrue(hasValidInstallerVersionDeclaration(
                "    defaultConfig {\n        versionCode 109\n        versionName '1.0.5'\n    }\n"));
        assertTrue(hasValidInstallerVersionDeclaration(
                "    defaultConfig {\n        versionCode 120\n        versionName '1.2.0-rc.1'\n    }\n"));

        assertFalse(hasValidInstallerVersionDeclaration(
                "    defaultConfig {\n        versionCode 107\n        versionName '1.0.3'\n    }\n"));
        assertFalse(hasValidInstallerVersionDeclaration(
                "    defaultConfig {\n        versionCode 109\n        versionName ''\n    }\n"));
    }

    private static boolean hasValidInstallerVersionDeclaration(String buildGradle) {
        Matcher codeMatcher = VERSION_CODE_PATTERN.matcher(buildGradle);
        if (!codeMatcher.find()) {
            return false;
        }
        int code;
        try {
            code = Integer.parseInt(codeMatcher.group(1));
        } catch (NumberFormatException ex) {
            return false;
        }
        if (code < MIN_SHIZUKU_INSTALLER_VERSION_CODE) {
            return false;
        }
        Matcher nameMatcher = VERSION_NAME_PATTERN.matcher(buildGradle);
        return nameMatcher.find();
    }

    private static Path locateInstallerRoot() {
        List<Path> candidates = Arrays.asList(
                Paths.get("."),
                Paths.get("installer"),
                Paths.get("android/installer"));
        for (int i = 0; i < candidates.size(); i++) {
            Path p = candidates.get(i);
            File bg = p.resolve("build.gradle").toFile();
            File mf = p.resolve("src/main/AndroidManifest.xml").toFile();
            if (bg.isFile() && mf.isFile()) {
                return p;
            }
        }
        throw new AssertionError("Cannot locate android/installer root");
    }
}
