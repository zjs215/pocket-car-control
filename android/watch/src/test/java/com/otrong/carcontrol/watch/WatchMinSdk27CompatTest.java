package com.otrong.carcontrol.watch;

import android.content.pm.PackageManager;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Guards {@code android/watch} {@code minSdk 27} (Android 8.1 Oreo) compatibility:
 * build config, V1+V2+V3 signing enablement, API 27 fallback flags/versionCode/certificate digests,
 * and out-of-line API 28 ({@code Build.VERSION_CODES.P}) isolation.
 */
public class WatchMinSdk27CompatTest {

    @Test
    public void watchBuildGradleMaintainsMinSdk27AndV1V2V3Signing() throws IOException {
        String gradle = stripComments(readRepoFile("android/watch/build.gradle"));
        assertTrue("watch/build.gradle must declare minSdk 27 for Android 8.1 watches",
                Pattern.compile("\\bminSdk\\s+27\\b").matcher(gradle).find());
        assertFalse("watch/build.gradle must not regress back to minSdk 28+",
                Pattern.compile("\\bminSdk\\s+(?:2[89]|[3-9]\\d)\\b").matcher(gradle).find());

        assertFalse("watch/build.gradle must never disable V1 JAR signing",
                Pattern.compile("enableV1Signing\\s*(?:=\\s*)?false").matcher(gradle).find());
        assertFalse("watch/build.gradle must never disable V2 APK signing",
                Pattern.compile("enableV2Signing\\s*(?:=\\s*)?false").matcher(gradle).find());
        assertFalse("watch/build.gradle must never disable V3 APK signing",
                Pattern.compile("enableV3Signing\\s*(?:=\\s*)?false").matcher(gradle).find());

        assertTrue("localPair must explicitly enable V1 signing",
                Pattern.compile("enableV1Signing\\s*(?:=\\s*)?true").matcher(gradle).find());
        assertTrue("localPair must explicitly enable V2 signing",
                Pattern.compile("enableV2Signing\\s*(?:=\\s*)?true").matcher(gradle).find());
        assertTrue("localPair must explicitly enable V3 signing",
                Pattern.compile("enableV3Signing\\s*(?:=\\s*)?true").matcher(gradle).find());
    }

    @Test
    public void signingQueryFlagsAndLegacyVersionCodeSupportApi27AndApi28() {
        assertEquals(PackageManager.GET_SIGNATURES, WatchSelfInstaller.selfSigningQueryFlags(27));
        assertEquals(PackageManager.GET_SIGNING_CERTIFICATES, WatchSelfInstaller.selfSigningQueryFlags(28));
        assertEquals(PackageManager.GET_SIGNING_CERTIFICATES, WatchSelfInstaller.selfSigningQueryFlags(35));

        assertEquals(PackageManager.GET_SIGNATURES | PackageManager.GET_CONFIGURATIONS,
                WatchSelfInstaller.archiveQueryFlags(27));
        assertEquals(PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_CONFIGURATIONS,
                WatchSelfInstaller.archiveQueryFlags(28));

        assertEquals(180L, WatchSelfInstaller.legacyVersionCodeToLong(180));
        assertEquals(0L, WatchSelfInstaller.legacyVersionCodeToLong(0));
        assertEquals(0x80000001L, WatchSelfInstaller.legacyVersionCodeToLong(0x80000001));
    }

    @Test
    public void rawCertificateDigestExtractionMatchesSingleSignerAndBlocksMultiSignerSubsetSpoof() {
        byte[] certA = "watch-official-cert-v1v2".getBytes(StandardCharsets.UTF_8);
        byte[] certB = "watch-extra-co-signer".getBytes(StandardCharsets.UTF_8);
        byte[] attacker = "watch-attacker-cert".getBytes(StandardCharsets.UTF_8);

        Set<String> singleSelf = WatchSelfInstaller.collectRawCertificateDigests(
                Collections.singletonList(certA));
        Set<String> singleUpdate = WatchSelfInstaller.collectRawCertificateDigests(
                Arrays.asList(certA, certA));
        assertEquals(1, singleSelf.size());
        assertEquals(singleSelf, singleUpdate);
        assertTrue(WatchSelfInstaller.areSigningDigestsCompatible(singleSelf, singleUpdate));

        Set<String> singleAttacker = WatchSelfInstaller.collectRawCertificateDigests(
                Collections.singletonList(attacker));
        assertFalse(WatchSelfInstaller.areSigningDigestsCompatible(singleSelf, singleAttacker));

        // Multi-signer archive containing [certA, attacker] must NOT match single-signer [certA]
        Set<String> spoofedMulti = WatchSelfInstaller.collectRawCertificateDigests(
                Arrays.asList(certA, attacker));
        assertFalse("Multi-signer subset must not match single-signer installed app",
                WatchSelfInstaller.areSigningDigestsCompatible(singleSelf, spoofedMulti));

        // Identical multi-signer sets regardless of certificate order must match
        Set<String> multiOrder1 = WatchSelfInstaller.collectRawCertificateDigests(
                Arrays.asList(certA, certB));
        Set<String> multiOrder2 = WatchSelfInstaller.collectRawCertificateDigests(
                Arrays.asList(certB, certA));
        assertEquals(multiOrder1, multiOrder2);
        assertTrue(WatchSelfInstaller.areSigningDigestsCompatible(multiOrder1, multiOrder2));

        List<byte[]> emptyList = new ArrayList<>();
        assertTrue(WatchSelfInstaller.collectRawCertificateDigests(null).isEmpty());
        assertTrue(WatchSelfInstaller.collectRawCertificateDigests(emptyList).isEmpty());
    }

    @Test
    public void api28CallsAreGuardedAndIsolatedInWatchAndSharedSources() throws IOException {
        String installerSrc = stripComments(readRepoFile(
                "android/watch/src/main/java/com/otrong/carcontrol/watch/WatchSelfInstaller.java"));
        String receiverSrc = stripComments(readRepoFile(
                "android/watch/src/main/java/com/otrong/carcontrol/watch/WatchUpdateReceiver.java"));
        String dialogsSrc = stripComments(readRepoFile(
                "android/shared/src/main/java/com/otrong/carcontrol/appearance/ThemeDialogs.java"));

        // WatchUpdateReceiver must delegate to WatchSelfInstaller.getPackageVersionCode instead of raw getLongVersionCode
        assertFalse("WatchUpdateReceiver must not call getLongVersionCode() directly on API 27",
                receiverSrc.contains("getLongVersionCode("));
        assertTrue(receiverSrc.contains("WatchSelfInstaller.getPackageVersionCode("));

        // WatchSelfInstaller must isolate SigningInfo & getLongVersionCode inside @TargetApi(P) Api28Impl
        int api28Idx = installerSrc.indexOf("class Api28Impl");
        assertTrue("WatchSelfInstaller must define out-of-line Api28Impl helper", api28Idx > 0);
        String outerInstaller = installerSrc.substring(0, api28Idx);
        assertFalse("Outer WatchSelfInstaller must not call getLongVersionCode directly",
                outerInstaller.contains("getLongVersionCode()"));
        assertFalse("Outer WatchSelfInstaller must not reference PackageInfo.signingInfo directly",
                outerInstaller.contains(".signingInfo"));
        assertFalse("Outer WatchSelfInstaller must not reference GET_SIGNING_CERTIFICATES directly",
                outerInstaller.contains("GET_SIGNING_CERTIFICATES"));
        assertFalse("Outer WatchSelfInstaller method signatures must not reference SigningInfo class",
                Pattern.compile("\\bSigningInfo\\b").matcher(
                        outerInstaller.replace("import android.content.pm.SigningInfo;", "")).find());

        // ThemeDialogs must isolate view.setAccessibilityHeading inside Api28ViewImpl guarded by SDK_INT >= P
        assertFalse("ThemeDialogs must never call heading.setAccessibilityHeading directly",
                dialogsSrc.contains("heading.setAccessibilityHeading("));
        assertEquals("ThemeDialogs must only invoke view.setAccessibilityHeading once inside Api28ViewImpl",
                1, countMatches(dialogsSrc, "\\bview\\.setAccessibilityHeading\\s*\\("));
        assertTrue("ThemeDialogs must guard accessibility heading with VERSION_CODES.P",
                dialogsSrc.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.P"));
    }

    private static String stripComments(String src) {
        String noBlock = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return noBlock.replaceAll("(?m)^\\s*//.*$", "");
    }

    private static int countMatches(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int count = 0;
        while (m.find()) count++;
        return count;
    }

    private static String readRepoFile(String repoRelativePath) throws IOException {
        String[] prefixes = new String[]{"", "../../", "../"};
        File found = null;
        for (String prefix : prefixes) {
            File candidate = new File(prefix + repoRelativePath);
            if (candidate.isFile()) {
                found = candidate;
                break;
            }
        }
        if (found == null && repoRelativePath.startsWith("android/watch/")) {
            File local = new File(repoRelativePath.substring("android/watch/".length()));
            if (local.isFile()) found = local;
        }
        assertTrue("Cannot locate " + repoRelativePath + " from " + new File(".").getAbsolutePath(),
                found != null && found.isFile());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(found);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
