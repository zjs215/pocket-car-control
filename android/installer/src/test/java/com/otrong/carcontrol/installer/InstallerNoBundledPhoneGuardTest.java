package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 守卫安装助手构建脚本不再将完整手机端 APK（pocket-car-control.apk）内嵌至 assets。
 */
public class InstallerNoBundledPhoneGuardTest {

    @Test
    public void installerGradleDoesNotBundlePhoneApk() throws IOException {
        File gradleFile = resolveInstallerBuildGradle();
        String content = readUtf8(gradleFile);

        assertFalse("installer/build.gradle must not declare phoneApk asset copy",
                content.contains("def phoneApk"));
        assertFalse("installer/build.gradle must not embed pocket-car-control.apk",
                content.contains("pocket-car-control.apk"));
        assertFalse("installer/build.gradle must not write phone.version metadata",
                content.contains("phone.version"));
        assertTrue("installer/build.gradle must still bundle wearable RPK",
                content.contains("def fullRpk = 'wrist-car-control.rpk'"));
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
