package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeStyles;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public final class LegalDocumentsTest {

    private static String readSharedAsset(String relativePath) throws Exception {
        File file = new File("../shared/src/main/assets/" + relativePath);
        if (!file.isFile()) {
            file = new File("android/shared/src/main/assets/" + relativePath);
        }
        assertTrue("Missing legal asset: " + relativePath, file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static double relativeLuminance(int argb) {
        double r = channelLinear((argb >> 16) & 0xFF);
        double g = channelLinear((argb >> 8) & 0xFF);
        double b = channelLinear(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double channelLinear(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    private static double contrastRatio(int fg, int bg) {
        double l1 = relativeLuminance(fg);
        double l2 = relativeLuminance(bg);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    @Test
    public void metadataMatchesConfirmedParameters() {
        assertEquals("其乐无穷啊", LegalDocuments.DEVELOPER);
        assertEquals(5, LegalDocuments.DEVELOPER.length());
        assertEquals("zjs215@qq.com", LegalDocuments.CONTACT_EMAIL);
        assertEquals("2026-12-23", LegalDocuments.EFFECTIVE_DATE);
        assertEquals("v1.0", LegalDocuments.VERSION);
        assertEquals("https://otrong.com/terms", LegalDocuments.TERMS_URL);
        assertEquals("https://otrong.com/privacy", LegalDocuments.PRIVACY_URL);
        assertEquals("https://otrong.com/sdk", LegalDocuments.SDK_URL);
        assertTrue(LegalDocuments.metadataLine().contains("其乐无穷啊"));
    }

    @Test
    public void mergedHubMetadataAndTabRoutingAreConsistent() {
        assertEquals("协议与隐私声明", LegalDocuments.HUB_ROW_TITLE);
        assertEquals("用户协议、隐私协议与第三方 SDK 清单", LegalDocuments.HUB_ROW_SUBTITLE);

        LegalDocuments.Document[] docs = LegalDocuments.Document.values();
        assertEquals(3, docs.length);
        assertEquals("用户协议", docs[0].tabLabel);
        assertEquals("隐私协议", docs[1].tabLabel);
        assertEquals("第三方 SDK", docs[2].tabLabel);

        assertEquals(LegalDocuments.Document.TERMS, LegalDocuments.initialDocumentOrDefault(null));
        assertEquals(LegalDocuments.Document.PRIVACY,
                LegalDocuments.initialDocumentOrDefault(LegalDocuments.Document.PRIVACY));
        assertEquals(LegalDocuments.Document.SDK,
                LegalDocuments.initialDocumentOrDefault(LegalDocuments.Document.SDK));
    }

    @Test
    public void dayAndNightPalettesProvideReadableContrastForLegalViewer() {
        ThemeStyles.Palette miuixDay = new ThemeStyles.Palette(
                0xfff5f6fa, 0xfffcfdff, 0xffeff2f7, 0xffdce9ff,
                0xff11141c, 0xff646e80, 0xff256ff0, 0xffdce2ec);
        ThemeStyles.Palette resolvedDay = LegalDocuments.resolvePalette(miuixDay);
        assertNotEquals("Day mode must never use night white ink",
                PhoneUiKit.INK, resolvedDay.ink());
        assertTrue("Day body ink on reading card must exceed WCAG AAA (7:1)",
                contrastRatio(resolvedDay.ink(), resolvedDay.control()) >= 12.0);
        assertTrue("Day body ink on sheet surface must exceed WCAG AAA (7:1)",
                contrastRatio(resolvedDay.ink(), resolvedDay.surface()) >= 14.0);
        assertTrue("Day muted metadata on reading card must exceed WCAG AA (4.5:1)",
                contrastRatio(resolvedDay.muted(), resolvedDay.control()) >= 4.5);
        assertTrue("Day link accent on sheet surface must exceed WCAG AA (4.5:1)",
                contrastRatio(resolvedDay.accent(), resolvedDay.surface()) >= 4.5);

        ThemeStyles.Palette fallbackDark = LegalDocuments.resolvePalette((ThemeStyles.Palette) null);
        assertTrue("Night fallback body ink on reading card must exceed WCAG AAA (7:1)",
                contrastRatio(fallbackDark.ink(), fallbackDark.control()) >= 10.0);
    }

    @Test
    public void markdownFormatterStripsRawHashesAndClassifiesHierarchy() throws Exception {
        for (LegalDocuments.Document doc : LegalDocuments.Document.values()) {
            String raw = readSharedAsset(doc.assetPath);
            List<LegalDocuments.FormattedLine> lines = LegalDocuments.parseMarkdownLines(raw);
            assertFalse(lines.isEmpty());
            assertEquals(LegalDocuments.LineKind.H1, lines.get(0).kind());

            String formatted = LegalDocuments.plainFormattedPreview(raw);
            assertFalse("Raw H1/H2 hash prefixes should be stripped: " + doc,
                    formatted.contains("# ") || formatted.contains("## "));
            assertTrue(formatted.contains("其乐无穷啊"));
            assertTrue(formatted.contains("zjs215@qq.com"));
        }
    }

    @Test
    public void offlineLegalAssetsExistAndContainRequiredDisclosures() throws Exception {
        String terms = readSharedAsset(LegalDocuments.Document.TERMS.assetPath);
        assertTrue(terms.contains("其乐无穷啊"));
        assertTrue(terms.contains("zjs215@qq.com"));
        assertTrue(terms.contains("非官方"));
        assertTrue(terms.contains("不索取"));
        assertTrue(terms.contains("AppWidgetHost"));
        assertTrue(terms.contains("严禁在驾驶过程中操作"));

        String privacy = readSharedAsset(LegalDocuments.Document.PRIVACY.assetPath);
        assertTrue(privacy.contains("其乐无穷啊"));
        assertTrue(privacy.contains("zjs215@qq.com"));
        assertTrue(privacy.contains("allowBackup=\"false\""));
        assertTrue(privacy.contains("feedback.otrong.com"));
        assertTrue(privacy.contains(".pccsnap.json"));
        assertTrue(privacy.contains("90 天"));

        String sdk = readSharedAsset(LegalDocuments.Document.SDK.assetPath);
        assertTrue(sdk.contains("其乐无穷啊"));
        assertTrue(sdk.contains("zjs215@qq.com"));
        assertTrue(sdk.contains("xms-wearable-lib_1.4_release.aar"));
        assertTrue(sdk.contains("libadb-android-bc 3.5.1"));
        assertTrue(sdk.contains("Bouncy Castle 1.84"));
        assertTrue(sdk.contains("Cloudflare Workers / D1"));
        assertTrue(sdk.contains("飞书开放平台"));
        assertTrue(sdk.contains("未集成任何第三方广告"));
    }
}
