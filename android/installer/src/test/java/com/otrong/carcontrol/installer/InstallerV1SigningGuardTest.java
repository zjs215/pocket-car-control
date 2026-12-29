package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 守卫车控安装助手（android/installer）在 minSdk >= 24 下显式开启 JAR V1 签名（enableV1Signing true），
 * 防止华为 HarmonyOS 4.x（如 P50）系统安装器因缺失 META-INF 证书块报错「该安装包未包含任何证书」。
 */
public class InstallerV1SigningGuardTest {

    @Test
    public void installerSigningConfigsExplicitlyEnableV1V2V3Signing() throws IOException {
        File gradleFile = resolveInstallerBuildGradle();
        String content = stripGroovyComments(readUtf8(gradleFile));

        assertFalse("installer/build.gradle must never disable V1 JAR signing",
                Pattern.compile("enableV1Signing\\s*(=\\s*)?false").matcher(content).find());
        assertFalse("installer/build.gradle must never disable V2 APK signing",
                Pattern.compile("enableV2Signing\\s*(=\\s*)?false").matcher(content).find());
        assertFalse("installer/build.gradle must never disable V3 APK signing",
                Pattern.compile("enableV3Signing\\s*(=\\s*)?false").matcher(content).find());

        String debugBlock = extractNamedBlock(content, "debug");
        assertTrue("debug signingConfig must exist inside signingConfigs for CI/local fallback release signing",
                debugBlock != null && debugBlock.contains("enableV1Signing"));
        assertSigningTripletEnabled("debug signingConfig", debugBlock);

        String installerKeyBlock = extractNamedBlock(content, "installerKey");
        assertTrue("installerKey signingConfig must exist for official release keystore signing",
                installerKeyBlock != null && installerKeyBlock.contains("storeFile installerStore"));
        assertSigningTripletEnabled("installerKey signingConfig", installerKeyBlock);

        assertEquals("Both debug and installerKey signingConfigs must enable V1 signing",
                2, countMatches(content, "enableV1Signing\\s*(?:=\\s*)?true"));
    }

    @Test
    public void jarV1SignatureDetectorDistinguishesSignedAndUnsignedMetaInf() throws IOException {
        byte[] v2OnlyApk = buildSyntheticApk(new String[]{
                "AndroidManifest.xml",
                "classes.dex",
                "META-INF/com/android/build/gradle/app-metadata.properties"
        });
        assertFalse("APK without META-INF/*.SF and cert block must fail V1 JAR signature check",
                hasJarV1SignatureEntries(v2OnlyApk));

        byte[] manifestOnlyApk = buildSyntheticApk(new String[]{
                "AndroidManifest.xml",
                "META-INF/MANIFEST.MF",
                "META-INF/CERT.SF"
        });
        assertFalse("APK missing META-INF/*.RSA|.DSA|.EC block must fail V1 JAR signature check",
                hasJarV1SignatureEntries(manifestOnlyApk));

        byte[] v1SignedRsaApk = buildSyntheticApk(new String[]{
                "AndroidManifest.xml",
                "classes.dex",
                "META-INF/MANIFEST.MF",
                "META-INF/CERT.SF",
                "META-INF/CERT.RSA"
        });
        assertTrue("APK with MANIFEST.MF + *.SF + *.RSA must pass V1 JAR signature check",
                hasJarV1SignatureEntries(v1SignedRsaApk));

        byte[] v1SignedEcApk = buildSyntheticApk(new String[]{
                "AndroidManifest.xml",
                "META-INF/MANIFEST.MF",
                "META-INF/ANDROIDD.SF",
                "META-INF/ANDROIDD.EC"
        });
        assertTrue("APK with MANIFEST.MF + *.SF + *.EC must pass V1 JAR signature check",
                hasJarV1SignatureEntries(v1SignedEcApk));
    }

    private static String stripGroovyComments(String src) {
        String noBlock = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return noBlock.replaceAll("(?m)^\\s*//.*$", "");
    }

    private static void assertSigningTripletEnabled(String label, String block) {
        assertTrue(label + " must explicitly enable V1 signing",
                Pattern.compile("enableV1Signing\\s*(?:=\\s*)?true").matcher(block).find());
        assertTrue(label + " must explicitly enable V2 signing",
                Pattern.compile("enableV2Signing\\s*(?:=\\s*)?true").matcher(block).find());
        assertTrue(label + " must explicitly enable V3 signing",
                Pattern.compile("enableV3Signing\\s*(?:=\\s*)?true").matcher(block).find());
    }

    /**
     * 提取 signingConfigs 块内指定名称子块的内容（不跨出 signingConfigs 作用域）。
     */
    private static String extractNamedBlock(String gradleContent, String blockName) {
        int signingIdx = gradleContent.indexOf("signingConfigs");
        if (signingIdx < 0) {
            return null;
        }
        String signingSection = extractBraceBody(gradleContent, signingIdx);
        if (signingSection == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("\\b" + Pattern.quote(blockName) + "\\s*\\{").matcher(signingSection);
        if (!matcher.find()) {
            return null;
        }
        return extractBraceBody(signingSection, matcher.start());
    }

    private static String extractBraceBody(String text, int startFrom) {
        int openIdx = text.indexOf('{', startFrom);
        if (openIdx < 0) {
            return null;
        }
        int depth = 0;
        for (int i = openIdx; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return text.substring(openIdx + 1, i);
                }
            }
        }
        return null;
    }

    private static int countMatches(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }

    static boolean hasJarV1SignatureEntries(byte[] apkBytes) throws IOException {
        boolean hasManifest = false;
        boolean hasSignatureFile = false;
        boolean hasSignatureBlock = false;
        ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(apkBytes));
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String upper = entry.getName().toUpperCase(Locale.ROOT);
                if ("META-INF/MANIFEST.MF".equals(upper)) {
                    hasManifest = true;
                } else if (upper.startsWith("META-INF/") && upper.indexOf('/', 9) < 0) {
                    if (upper.endsWith(".SF")) {
                        hasSignatureFile = true;
                    } else if (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC")) {
                        hasSignatureBlock = true;
                    }
                }
            }
        } finally {
            zis.close();
        }
        return hasManifest && hasSignatureFile && hasSignatureBlock;
    }

    private static byte[] buildSyntheticApk(String[] entryNames) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(baos);
        try {
            for (int i = 0; i < entryNames.length; i++) {
                ZipEntry entry = new ZipEntry(entryNames[i]);
                zos.putNextEntry(entry);
                zos.write(("entry-" + i).getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        } finally {
            zos.close();
        }
        return baos.toByteArray();
    }

    private static File resolveInstallerBuildGradle() {
        File direct = new File("build.gradle");
        if (direct.isFile()) {
            return direct;
        }
        File fromRoot = new File("android/installer/build.gradle");
        if (fromRoot.isFile()) {
            return fromRoot;
        }
        throw new AssertionError("Cannot locate android/installer/build.gradle from " + new File(".").getAbsolutePath());
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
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
