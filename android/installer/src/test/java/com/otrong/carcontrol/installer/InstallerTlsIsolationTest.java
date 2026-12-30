package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Guards the boundary audited in PStack item 6: {@code libadb-android-bc} and {@code dadb} use
 * peer-key / SPAKE2 self-signed certificates solely on local wireless debugging sockets, while
 * online release checks and APK/RPK downloads in {@link GitHubRelease} must always rely on the
 * platform default {@code HttpsURLConnection} CA verification without global SSL overrides.
 */
public final class InstallerTlsIsolationTest {
    @Test
    public void onlineReleaseDownloadsNeverOverrideDefaultHttpsTrustOrMutateGlobalSslDefaults() throws IOException {
        File srcRoot = resolveInstallerMainJavaDir();
        List<File> javaFiles = new ArrayList<>();
        collectJavaFiles(srcRoot, javaFiles);
        assertFalse("Expected installer Java sources under " + srcRoot, javaFiles.isEmpty());

        String releaseSrc = null;
        for (File file : javaFiles) {
            String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            assertFalse(file.getName() + " must not replace process-wide SSLContext.setDefault",
                    content.contains("SSLContext.setDefault("));
            assertFalse(file.getName() + " must not replace HttpsURLConnection.setDefaultSSLSocketFactory",
                    content.contains("setDefaultSSLSocketFactory("));
            assertFalse(file.getName() + " must not replace HttpsURLConnection.setDefaultHostnameVerifier",
                    content.contains("setDefaultHostnameVerifier("));
            assertFalse(file.getName() + " must not define custom X509TrustManager in first-party installer code",
                    content.contains("X509TrustManager"));
            if ("GitHubRelease.java".equals(file.getName())) {
                releaseSrc = content;
            }
        }

        assertNotNull("GitHubRelease.java must exist", releaseSrc);
        assertTrue(releaseSrc.contains("!\"https\".equals(url.getProtocol())"));
        assertTrue(releaseSrc.contains("HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();"));
        assertFalse(releaseSrc.contains("setSSLSocketFactory("));
        assertFalse(releaseSrc.contains("setHostnameVerifier("));
    }

    private static File resolveInstallerMainJavaDir() {
        File cwd = new File(System.getProperty("user.dir", "."));
        File[] candidates = new File[]{
                new File(cwd, "src/main/java/com/otrong/carcontrol/installer"),
                new File(cwd, "android/installer/src/main/java/com/otrong/carcontrol/installer")
        };
        for (File candidate : candidates) {
            if (candidate.isDirectory()) return candidate;
        }
        throw new IllegalStateException("Cannot locate installer source dir from " + cwd.getAbsolutePath());
    }

    private static void collectJavaFiles(File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                collectJavaFiles(child, out);
            } else if (child.getName().endsWith(".java")) {
                out.add(child);
            }
        }
    }
}
