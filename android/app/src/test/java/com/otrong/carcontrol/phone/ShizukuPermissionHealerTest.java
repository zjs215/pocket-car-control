package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for Shizuku 2.0 (F2) L1/L2 permission auto-healer,
 * append-only component normalization (preventing ColorOS observer loops),
 * and ColorOS ADB permission-monitoring firewall detection.
 */
public final class ShizukuPermissionHealerTest {

    @Test
    public void canonicalizeComponentTokenNormalizesShortAndFullClassNames() {
        assertEquals(
                "com.otrong.carcontrol.phone/com.otrong.carcontrol.phone.MyAccService",
                ShizukuPermissionHealer.canonicalizeComponentToken(
                        "com.otrong.carcontrol.phone/.MyAccService"));
        assertEquals(
                "com.otrong.carcontrol.phone/com.otrong.carcontrol.phone.MyAccService",
                ShizukuPermissionHealer.canonicalizeComponentToken(
                        " com.otrong.carcontrol.phone/com.otrong.carcontrol.phone.MyAccService "));
        assertEquals(
                "com.otrong.carcontrol.phone/com.garage.bandcontrol.MiHomeNotificationListener",
                ShizukuPermissionHealer.canonicalizeComponentToken(
                        "com.otrong.carcontrol.phone/com.garage.bandcontrol.MiHomeNotificationListener"));
        assertEquals("", ShizukuPermissionHealer.canonicalizeComponentToken(null));
        assertEquals("", ShizukuPermissionHealer.canonicalizeComponentToken(""));
        assertEquals("", ShizukuPermissionHealer.canonicalizeComponentToken("invalid_no_slash"));
        assertEquals("", ShizukuPermissionHealer.canonicalizeComponentToken("/.OnlyClass"));
        assertEquals("", ShizukuPermissionHealer.canonicalizeComponentToken("pkgOnly/"));
    }

    @Test
    public void buildNormalizedAppendValueAppendsWithoutOverwritingAndSkipsExistingShortOrFullForms() {
        String pkg = "com.otrong.carcontrol.phone";
        String fullAcc = "com.otrong.carcontrol.phone.CarControlAccessibilityService";
        String listenerCls = "com.garage.bandcontrol.MiHomeNotificationListener";

        // 1. Empty or null list creates single canonical entry
        assertEquals(
                pkg + "/" + listenerCls,
                ShizukuPermissionHealer.buildNormalizedAppendValue(null, pkg, listenerCls));
        assertEquals(
                pkg + "/" + listenerCls,
                ShizukuPermissionHealer.buildNormalizedAppendValue("   ", pkg, listenerCls));

        // 2. Preserves third-party services verbatim and appends target at tail
        String thirdParty = "com.third.helper/.KeepService:com.other.tool/com.other.tool.Watcher";
        assertEquals(
                thirdParty + ":" + pkg + "/" + fullAcc,
                ShizukuPermissionHealer.buildNormalizedAppendValue(thirdParty, pkg, fullAcc));

        // 3. Already present in ColorOS short notation (pkg/.Class) -> MUST return null (zero write!)
        String withShortForm = thirdParty + ":" + pkg + "/.CarControlAccessibilityService";
        assertNull(ShizukuPermissionHealer.buildNormalizedAppendValue(withShortForm, pkg, fullAcc));

        // 4. Already present in full notation -> MUST return null (zero write!)
        String withFullForm = pkg + "/" + listenerCls + ":" + thirdParty;
        assertNull(ShizukuPermissionHealer.buildNormalizedAppendValue(withFullForm, pkg, listenerCls));
    }

    @Test
    public void colorOsAdbFirewallDetectorCatchesBinderAndShellDenials() {
        assertTrue(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(
                "java.lang.SecurityException: The permission of ADB is limited"));
        assertTrue(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(
                "Permission Denial: requires oppo.permission.OPPO_COMPONENT_SAFE"));
        assertTrue(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(
                new RuntimeException("invocation failed",
                        new SecurityException("The permission of ADB is limited by ColorOS"))));

        assertFalse(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(""));
        assertFalse(ShizukuPermissionHealer.isColorOsAdbPermissionLimited((String) null));
        assertFalse(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(
                "NameNotFoundException: com.unknown.app"));
        assertFalse(ShizukuPermissionHealer.isColorOsAdbPermissionLimited(
                new IllegalArgumentException("bad argument")));
    }

    @Test
    public void summarizeHealFeedbackDistinguishesFullHealPartialVendorAndColorOsFirewall() {
        ShizukuPermissionHealer.HealOutcome fullOk = new ShizukuPermissionHealer.HealOutcome(
                true, false, true, true,
                Arrays.asList("省电无限制", "后台运行限制解除", "L1 重启防杀自愈"),
                "");
        String fullMsg = ShizukuPermissionHealer.summarizeHealFeedback(
                "口袋车控", true, fullOk, false, false);
        assertTrue(fullMsg.contains("已通过 Shizuku 一键修复「口袋车控」"));
        assertTrue(fullMsg.contains("省电无限制"));
        assertTrue(fullMsg.contains("L1 重启防杀自愈"));

        String partialVendorMsg = ShizukuPermissionHealer.summarizeHealFeedback(
                "长城汽车", false, fullOk, false, true);
        assertTrue(partialVendorMsg.contains("请继续核对厂商私有自启动/后台弹窗开关"));

        ShizukuPermissionHealer.HealOutcome blocked = new ShizukuPermissionHealer.HealOutcome(
                true, true, false, false,
                Collections.<String>emptyList(),
                "coloros_adb_limited_deviceidle;");
        assertEquals(
                ShizukuPermissionHealer.COLOROS_ADB_FIREWALL_GUIDANCE,
                ShizukuPermissionHealer.summarizeHealFeedback("口袋车控", true, blocked, true, true));
    }

    @Test
    public void sourceGuardsVerifyL1ManifestPermissionAndAutoHealWiring() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        Path manifestPath = phoneDir.resolve("../../../../../AndroidManifest.xml").normalize();
        String manifest = new String(Files.readAllBytes(manifestPath), StandardCharsets.UTF_8);
        String inspector = new String(
                Files.readAllBytes(phoneDir.resolve("JumpPermissionInspector.java")),
                StandardCharsets.UTF_8);
        String keepAlive = new String(
                Files.readAllBytes(phoneDir.resolve("VendorKeepAlive.java")),
                StandardCharsets.UTF_8);
        String listener = new String(
                Files.readAllBytes(phoneDir.resolve("MiHomeNotificationListener.java")),
                StandardCharsets.UTF_8);

        assertTrue(manifest.contains("android.permission.WRITE_SECURE_SETTINGS"));
        assertTrue(inspector.contains("ShizukuPermissionHealer.healSubjectPermissions("));
        assertTrue(keepAlive.contains("ShizukuPermissionHealer.healSubjectPermissions("));
        assertTrue(listener.contains("ShizukuPermissionHealer.tryHealNotificationListenerAccess("));
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            File dir = candidate.toFile();
            if (dir.isDirectory()) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
