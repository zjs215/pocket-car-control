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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 纯 Java 8 回归测试：
 * 1. 验证 Cloudflare Pages SPA HTTP 200 HTML 兜底页不会误报「离线识别引擎清单格式无效」，
 *    并自动回退至 otrong.com 官方清单完成在线解析；
 * 2. 静态守卫 ParkingActivity 已全面接入澎湃 MIUIX 日夜自适应毛玻璃、28dp 底部抽屉、
 *    无下划线内嵌输入框与 SuperSwitch，彻底消除硬编码深色底色与原生灰框弹窗；
 * 3. 校验离线 OCR 顶部卡片「未安装显著引导」与「已安装紧凑单行弱化 + 管理抽屉可达」双态视图策略。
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
    public void uninstalledOcrStateKeepsProminentGuidanceAndDownloadImportEntryPoints() {
        ParkingOcrCardPolicy.UiSpec uninstalledArm64 = ParkingOcrCardPolicy.resolveInventoryState(
                false, true, null, 0, false, true, "", null);

        assertEquals(ParkingOcrCardPolicy.Phase.UNINSTALLED, uninstalledArm64.phase);
        assertFalse(uninstalledArm64.compactInstalledMode);
        assertEquals("拍照识别车位", uninstalledArm64.primaryTitle);
        assertFalse("Uninstalled header title must stay a static card heading",
                uninstalledArm64.primaryActionClickable);
        assertNull(uninstalledArm64.primaryContentDescription);

        assertEquals("首次按需加载", uninstalledArm64.badgeLabel);
        assertEquals(ParkingOcrCardPolicy.BadgeTone.MUTED_STATIC, uninstalledArm64.badgeTone);
        assertFalse(uninstalledArm64.badgeClickable);
        assertNull(uninstalledArm64.badgeContentDescription);

        assertTrue(uninstalledArm64.cameraButtonVisible);
        assertTrue(uninstalledArm64.cameraButtonEnabled);
        assertTrue(uninstalledArm64.cameraButtonActivated);
        assertEquals("拍照识别车位（首次准备离线引擎）", uninstalledArm64.cameraButtonText);
        assertTrue("arm64 devices must show Quark Netdisk + local import row when uninstalled",
                uninstalledArm64.setupRowVisible);
        assertFalse(uninstalledArm64.engineManageButtonVisible);
        assertTrue(uninstalledArm64.infoVisible);
        assertTrue(uninstalledArm64.infoText.contains("夸克网盘"));
        assertTrue(uninstalledArm64.infoText.contains(".ocrpack"));

        // Residual packs when not ready (e.g. non-arm64 fallback) keep cleanup button reachable
        ParkingOcrCardPolicy.UiSpec residualNonArm64 = ParkingOcrCardPolicy.resolveInventoryState(
                false, false, null, 2, false, true, "", null);
        assertFalse(residualNonArm64.setupRowVisible);
        assertTrue(residualNonArm64.engineManageButtonVisible);
        assertEquals("管理已安装引擎（共 2 个版本） ›", residualNonArm64.engineManageButtonText);

        // Transitional download & import states keep expanded progress feedback intact
        ParkingOcrCardPolicy.UiSpec downloading = ParkingOcrCardPolicy.resolveTransitionalState(
                ParkingOcrCardPolicy.Phase.DOWNLOADING, "正在下载离线引擎 45%");
        assertFalse(downloading.compactInstalledMode);
        assertTrue(downloading.cameraButtonVisible);
        assertTrue(downloading.cameraButtonEnabled);
        assertEquals("取消下载离线识别引擎", downloading.cameraButtonText);
        assertEquals("下载中", downloading.badgeLabel);
        assertEquals(ParkingOcrCardPolicy.BadgeTone.ACCENT_PROGRESS, downloading.badgeTone);
        assertTrue(downloading.infoVisible);
        assertEquals("正在下载离线引擎 45%", downloading.infoText);

        ParkingOcrCardPolicy.UiSpec importing = ParkingOcrCardPolicy.resolveTransitionalState(
                ParkingOcrCardPolicy.Phase.IMPORTING, "正在校验签名…");
        assertFalse(importing.compactInstalledMode);
        assertTrue(importing.cameraButtonVisible);
        assertFalse(importing.cameraButtonEnabled);
        assertEquals("正在验签并导入引擎…", importing.cameraButtonText);
        assertEquals("验签中", importing.badgeLabel);
    }

    @Test
    public void installedOcrStateCompactsCardHidesDuplicateControlsAndExposesMutedVersionDrawer() {
        ParkingOcrCardPolicy.UiSpec installedSingle = ParkingOcrCardPolicy.resolveInventoryState(
                true, true, "1.0.0", 1, false, true, "", null);

        assertEquals(ParkingOcrCardPolicy.Phase.INSTALLED, installedSingle.phase);
        assertTrue(installedSingle.compactInstalledMode);

        // 1. Single-row primary action directly triggers camera capture without duplicate button below
        assertEquals("拍照识别车位", installedSingle.primaryTitle);
        assertTrue(installedSingle.primaryActionClickable);
        assertTrue(installedSingle.primaryActionEnabled);
        assertEquals("拍照识别车位", installedSingle.primaryContentDescription);
        assertFalse("Duplicate full-width camera button must be hidden when installed",
                installedSingle.cameraButtonVisible);

        // 2. Full-width engine management button & persistent 2-line photography tutorial copy hidden
        assertFalse(installedSingle.setupRowVisible);
        assertFalse("Full-width engine management button must be hidden when installed",
                installedSingle.engineManageButtonVisible);
        assertEquals("", installedSingle.engineManageButtonText);
        assertFalse("Persistent photography tutorial copy must be hidden when installed",
                installedSingle.infoVisible);
        assertEquals("", installedSingle.infoText);

        // 3. Top-right badge toned down to low-key muted version entry opening management drawer
        assertEquals("v1.0.0 ›", installedSingle.badgeLabel);
        assertFalse(installedSingle.badgeLabel.contains("已就绪"));
        assertEquals(ParkingOcrCardPolicy.BadgeTone.MUTED_ACTION, installedSingle.badgeTone);
        assertTrue(installedSingle.badgeClickable);
        assertNotNull(installedSingle.badgeContentDescription);
        assertTrue(installedSingle.badgeContentDescription.contains("v1.0.0"));
        assertTrue(installedSingle.badgeContentDescription.contains("切换版本"));
        assertTrue(installedSingle.badgeContentDescription.contains("清理缓存"));

        // Multi-version installed state stays compact while enriching accessibility description
        ParkingOcrCardPolicy.UiSpec installedMulti = ParkingOcrCardPolicy.resolveInventoryState(
                true, true, "1.0.2", 3, false, true, "", null);
        assertTrue(installedMulti.compactInstalledMode);
        assertFalse(installedMulti.engineManageButtonVisible);
        assertEquals("v1.0.2 ›", installedMulti.badgeLabel);
        assertTrue(installedMulti.badgeClickable);
        assertTrue(installedMulti.badgeContentDescription.contains("共 3 个版本"));

        // Transitioning from uninstalled to installed without resetInfo strips stale onboarding copy
        ParkingOcrCardPolicy.UiSpec afterFreshInstall = ParkingOcrCardPolicy.resolveInventoryState(
                true, true, "1.0.0", 1, false, false,
                ParkingOcrCardPolicy.UNINSTALLED_GUIDANCE_COPY, null);
        assertFalse(afterFreshInstall.infoVisible);

        // In-flight photo recognition temporarily locks primary action & drawer while showing progress
        ParkingOcrCardPolicy.UiSpec recognizing = ParkingOcrCardPolicy.resolveInventoryState(
                true, true, "1.0.0", 1, true, false, "", null);
        assertTrue(recognizing.compactInstalledMode);
        assertEquals("正在识别车位…", recognizing.primaryTitle);
        assertFalse(recognizing.primaryActionClickable);
        assertFalse(recognizing.primaryActionEnabled);
        assertFalse(recognizing.badgeClickable);
        assertTrue(recognizing.infoVisible);
        assertEquals("正在本机离线识别车位…", recognizing.infoText);

        // Transient version-switch / recognition outcomes still surface cleanly below compact row
        ParkingOcrCardPolicy.UiSpec switched = ParkingOcrCardPolicy.resolveInventoryState(
                true, true, "1.0.1", 2, false, false, "", "已切换至离线识别引擎 v1.0.1");
        assertTrue(switched.compactInstalledMode);
        assertTrue(switched.infoVisible);
        assertEquals("已切换至离线识别引擎 v1.0.1", switched.infoText);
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

        // Guard compact installed OCR card wiring & muted version drawer reachability
        assertTrue("ParkingActivity must apply ParkingOcrCardPolicy view-state spec",
                src.contains("ParkingOcrCardPolicy.resolveInventoryState(")
                        && src.contains("applyOcrCardSpec("));
        assertTrue("Compact primary action must launch camera in one tap with contentDescription",
                src.contains("ocrPrimaryAction.setOnClickListener(v -> onCameraClicked())")
                        && src.contains("ocrPrimaryAction.setContentDescription(spec.primaryContentDescription)"));
        assertTrue("Muted top-right version badge must open installed engine management drawer with contentDescription",
                src.contains("ocrStatusBadge.setOnClickListener(v -> showInstalledEngineMenu())")
                        && src.contains("ocrStatusBadge.setContentDescription(spec.badgeContentDescription)"));
        assertTrue("Installed version badge must use MUTED secondary gray tone without bright-blue highlight",
                src.contains("ParkingOcrCardPolicy.BadgeTone.MUTED_ACTION")
                        && !src.contains("已就绪 · v")
                        && !src.contains("版本与清理 ›")
                        && !src.contains("对准车位柱或地面上的楼层、分区与编号拍照"));
        assertTrue("Existing multi-version switch, local import, and cache cleanup drawer actions must remain intact",
                src.contains("showVersionActionDialog(")
                        && src.contains("openLocalOcrPackPicker(false)")
                        && src.contains("ParkingOcrEngine.clearCache(context)"));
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
