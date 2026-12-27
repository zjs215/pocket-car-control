package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertTrue;

/**
 * 纯 Java 8 契约守卫（禁用 Java 9+ API 与 Robolectric）：
 * 确保 ocr-pack 构建桥接源码、16KB 页对齐 NDK 配置、打包签发脚本与 GitHub Actions workflow
 * 严格对齐客户端 ParkingOcrEngine 的反射签名及安全校验协议。
 */
public class OcrPackBuilderContractGuardTest {

    @Test
    public void ocrPackEntryAndBuildPipelineAlignWithParkingOcrEngineContract() throws IOException {
        File entryJava = resolveRepoFile("ocr-pack/java/com/otrong/carcontrol/ocr/OcrPackEntry.java");
        String entrySource = readUtf8(entryJava);
        assertTrue("OcrPackEntry package must match DEFAULT_ENTRY_CLASS",
                entrySource.contains("package com.otrong.carcontrol.ocr;"));
        assertTrue("OcrPackEntry must expose public static String recognize(Context, File, Bitmap)",
                entrySource.contains("public static String recognize(Context context, File modelsDir, Bitmap bitmap)"));

        File cmakeFile = resolveRepoFile("ocr-pack/cpp/CMakeLists.txt");
        String cmakeSource = readUtf8(cmakeFile);
        assertTrue("Native OCR library must enforce 16KB ELF page alignment for Android 15/16+",
                cmakeSource.contains("max-page-size=16384"));

        File buildScript = resolveRepoFile("scripts/build-ocr-pack.sh");
        String scriptSource = readUtf8(buildScript);
        assertTrue("Build script must emit parking-ocr-pack domain type",
                scriptSource.contains("\"type\": \"parking-ocr-pack\""));
        assertTrue("Build script must lock dexSha256, nativeSha256, and modelsSha256",
                scriptSource.contains("\"dexSha256\"")
                        && scriptSource.contains("\"nativeSha256\"")
                        && scriptSource.contains("\"modelsSha256\""));
        assertTrue("Build script must sign ocr-manifest.sig into parking-ocr-arm64-v8a.ocrpack",
                scriptSource.contains("ocr-manifest.sig")
                        && scriptSource.contains("parking-ocr-${ABI}.ocrpack"));

        File workflowFile = resolveRepoFile(".github/workflows/build-ocr-pack.yml");
        String workflowSource = readUtf8(workflowFile);
        assertTrue("Workflow must support manual workflow_dispatch signing & artifact upload",
                workflowSource.contains("workflow_dispatch:")
                        && workflowSource.contains("parking-ocr-pack-unsigned")
                        && workflowSource.contains("parking-ocr-pack-signed"));
    }

    private static File resolveRepoFile(String repoRelativePath) {
        String normalized = repoRelativePath.replace('/', File.separatorChar);
        File[] candidates = new File[]{
                new File(normalized),
                new File(new File(".."), normalized),
                new File(new File("..", ".."), normalized)
        };
        for (File candidate : candidates) {
            if (candidate.isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Cannot locate " + repoRelativePath + " from " + new File(".").getAbsolutePath());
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
