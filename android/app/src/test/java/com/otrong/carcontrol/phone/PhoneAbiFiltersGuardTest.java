package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 守卫手机端 Gradle 配置仅保留真机 ARM ABI（arm64-v8a / armeabi-v7a），
 * 防止 ML Kit 等原生库重新引入 x86 / x86_64 模拟器架构导致主应用与安装助手超限。
 */
public class PhoneAbiFiltersGuardTest {

    @Test
    public void defaultConfigKeepsOnlyArmAbiFilters() throws IOException {
        File gradleFile = resolveAppBuildGradle();
        String content = readUtf8(gradleFile);

        Pattern ndkBlockPattern = Pattern.compile("ndk\\s*\\{([^}]*)\\}", Pattern.DOTALL);
        Matcher matcher = ndkBlockPattern.matcher(content);
        assertTrue("android/app/build.gradle must declare ndk { abiFilters ... }", matcher.find());

        String ndkBlock = matcher.group(1);
        assertTrue("ndk block must include arm64-v8a", ndkBlock.contains("'arm64-v8a'") || ndkBlock.contains("\"arm64-v8a\""));
        assertTrue("ndk block must include armeabi-v7a", ndkBlock.contains("'armeabi-v7a'") || ndkBlock.contains("\"armeabi-v7a\""));
        assertFalse("ndk block must exclude x86 emulator ABI", ndkBlock.contains("'x86'") || ndkBlock.contains("\"x86\""));
        assertFalse("ndk block must exclude x86_64 emulator ABI", ndkBlock.contains("'x86_64'") || ndkBlock.contains("\"x86_64\""));
    }

    private static File resolveAppBuildGradle() {
        File direct = new File("build.gradle");
        if (direct.isFile()) {
            return direct;
        }
        File fromRoot = new File("android/app/build.gradle");
        if (fromRoot.isFile()) {
            return fromRoot;
        }
        throw new AssertionError("Cannot locate android/app/build.gradle from " + new File(".").getAbsolutePath());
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
