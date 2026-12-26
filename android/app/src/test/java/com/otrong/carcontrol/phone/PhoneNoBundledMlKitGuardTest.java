package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 纯 Java 8 源码守卫：确保手机端主包不再静态捆绑 com.google.mlkit:text-recognition-*
 * 或 GMS play-services-mlkit-text-recognition-* 依赖，防止手机端 APK 从约 4 MiB 回弹膨胀至 18~46 MiB。
 */
public class PhoneNoBundledMlKitGuardTest {

    @Test
    public void appGradleAndParkingPhotoDoNotBundleMlKitOcr() throws IOException {
        File gradleFile = resolveFile("build.gradle", "android/app/build.gradle");
        String gradleContent = readUtf8(gradleFile);

        assertFalse("android/app/build.gradle must not bundle com.google.mlkit:text-recognition",
                gradleContent.contains("com.google.mlkit:text-recognition"));
        assertFalse("android/app/build.gradle must not depend on GMS-only play-services-mlkit-text-recognition",
                gradleContent.contains("play-services-mlkit-text-recognition"));

        File parkingPhotoFile = resolveFile(
                "src/main/java/com/otrong/carcontrol/phone/ParkingPhoto.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/ParkingPhoto.java");
        String photoSource = readUtf8(parkingPhotoFile);

        assertFalse("ParkingPhoto.java must not statically import com.google.mlkit",
                photoSource.contains("com.google.mlkit."));
        assertTrue("ParkingPhoto.java must route OCR through pluggable ParkingOcrProvider",
                photoSource.contains("ParkingOcrProvider"));
    }

    private static File resolveFile(String fromAppModule, String fromRepoRoot) {
        File direct = new File(fromAppModule);
        if (direct.isFile()) {
            return direct;
        }
        File fromRoot = new File(fromRepoRoot);
        if (fromRoot.isFile()) {
            return fromRoot;
        }
        throw new AssertionError("Cannot locate " + fromRepoRoot + " from " + new File(".").getAbsolutePath());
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
