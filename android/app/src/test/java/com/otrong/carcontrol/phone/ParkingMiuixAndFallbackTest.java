package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 纯 Java 8 回归测试：
 * 1. 验证 Cloudflare Pages SPA HTTP 200 HTML 兜底页不会误报「离线识别引擎清单格式无效」，
 *    并自动回退至 otrong.com 官方清单完成在线解析；
 * 2. 静态守卫 ParkingActivity 已全面接入澎湃 MIUIX 日夜自适应毛玻璃、28dp 底部抽屉、
 *    无下划线内嵌输入框与 SuperSwitch，彻底消除硬编码深色底色与原生灰框弹窗。
 */
public final class ParkingMiuixAndFallbackTest {

    @Test
    public void spaHtmlFallbackClassifiesAsNotPublishedAndFailsOverToSecondaryMirror() throws Exception {
        final String spaHtml = "<!doctype html>\n<html lang=\"zh-CN\"><head><title>口袋车控 · 下载</title></head><body></body></html>";
        assertTrue(ParkingOcrEngine.looksLikeHtmlDocument(spaHtml));
        assertTrue(ParkingOcrEngine.looksLikeHtmlDocument("\uFEFF  <HTML><body>404</body></HTML>"));
        assertFalse(ParkingOcrEngine.looksLikeHtmlDocument("{\"schema\":1}"));
        assertTrue(ParkingOcrEngine.isHtmlContentType("text/html; charset=utf-8"));
        assertFalse(ParkingOcrEngine.isHtmlContentType("application/json; charset=utf-8"));

        // Direct parse of SPA HTML fallback must classify as NOT_PUBLISHED_YET instead of INTEGRITY_FAILED
        try {
            ParkingOcrEngine.parseManifest(spaHtml, new String[]{"arm64-v8a"}, 242);
            fail("Expected SPA HTML fallback to throw NOT_PUBLISHED_YET");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.NOT_PUBLISHED_YET, expected.kind);
            assertFalse(expected.getMessage().contains("清单格式无效"));
        }

        // Primary mirror returns HTTP 200 SPA HTML -> seamlessly fails over to otrong.com fallback JSON
        final String validSha = "296459ae06cd5be31ed3769355a5ac50951a0a59bc58d14e8d36645c85a54e08";
        final String fallbackJson = new JSONObject()
                .put("schema", 1)
                .put("engineId", "rapidocr-ncnn-zh")
                .put("version", "1.0.0")
                .put("minPhoneVersionCode", 242)
                .put("abi", "arm64-v8a")
                .put("size", 8934953L)
                .put("sha256", validSha)
                .put("downloadUrl", "https://otrong.com/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack")
                .put("entryClass", ParkingOcrEngine.DEFAULT_ENTRY_CLASS)
                .toString();

        ParkingOcrEngine.ManifestSpec resolved = ParkingOcrEngine.resolveManifestWithFallback(
                new ParkingOcrEngine.ManifestTextFetcher() {
                    @Override
                    public String fetch(String manifestUrl) throws IOException {
                        if (ParkingOcrEngine.PRIMARY_MANIFEST_URL.equals(manifestUrl)) {
                            return spaHtml;
                        }
                        if (ParkingOcrEngine.FALLBACK_MANIFEST_URL.equals(manifestUrl)) {
                            return fallbackJson;
                        }
                        throw new IOException("Unexpected URL: " + manifestUrl);
                    }
                },
                Arrays.asList(ParkingOcrEngine.PRIMARY_MANIFEST_URL, ParkingOcrEngine.FALLBACK_MANIFEST_URL),
                new String[]{"arm64-v8a"},
                242);

        assertEquals("rapidocr-ncnn-zh", resolved.engineId);
        assertEquals("1.0.0", resolved.version);
        assertEquals(8934953L, resolved.size);
        assertEquals(validSha, resolved.sha256);
        assertEquals("https://otrong.com/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack", resolved.downloadUrl);
    }

    @Test
    public void bothMirrorsReturningHtmlSurfacesCleanNotPublishedGuidance() {
        final String spaHtml = "<!DOCTYPE html><html><body>SPA Fallback</body></html>";
        try {
            ParkingOcrEngine.resolveManifestWithFallback(
                    new ParkingOcrEngine.ManifestTextFetcher() {
                        @Override
                        public String fetch(String manifestUrl) {
                            return spaHtml;
                        }
                    },
                    Arrays.asList(ParkingOcrEngine.PRIMARY_MANIFEST_URL, ParkingOcrEngine.FALLBACK_MANIFEST_URL),
                    new String[]{"arm64-v8a"},
                    242);
            fail("Expected NOT_PUBLISHED_YET when all mirrors return HTML");
        } catch (IOException failure) {
            assertEquals(ParkingOcrEngine.FailureKind.NOT_PUBLISHED_YET,
                    ParkingOcrEngine.classifyFailure(failure));
            assertTrue(ParkingOcrEngine.describeFailure(failure).contains("夸克网盘"));
        }
    }

    @Test
    public void parkingActivityUsesMiuixDayNightGlassAndBottomSheetDialogs() throws IOException {
        File parkingFile = resolveRepoFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/ParkingActivity.java");
        String src = readUtf8(parkingFile);

        assertTrue("ParkingActivity must enable MIUIX 28dp bottom-sheet dialogs",
                src.contains("dialogs.setMiuixBottomSheetEnabled(true)"));
        assertTrue("ParkingActivity must bind live day/night ThemeClock",
                src.contains("new ThemeClock(this, app::phoneTheme, this::renderParkingTheme)"));
        assertTrue("ParkingActivity must use HyperOS SuperSwitch instead of legacy CheckBox",
                src.contains("ui.styledSwitch(") && !src.contains("new CheckBox("));
        assertTrue("ParkingActivity inputs must be borderless inset tiles without Holo underline",
                src.contains("field.setBackground(null)"));
        assertFalse("ParkingActivity must not create raw unstyled AlertDialog.Builder instances",
                src.contains("new AlertDialog.Builder("));
        assertFalse("ParkingActivity must not hardcode legacy dark navy background",
                src.contains("0xff09101e") || src.contains("0xff17283e"));
    }

    private static File resolveRepoFile(String repoRelativePath) {
        String normalized = repoRelativePath.replace('/', File.separatorChar);
        File[] candidates = new File[]{
                new File(normalized),
                new File(new File(".."), normalized),
                new File(new File("..", ".."), normalized)
        };
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].isFile()) {
                return candidates[i];
            }
        }
        throw new AssertionError("Cannot locate " + repoRelativePath);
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
