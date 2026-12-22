package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class CarImageTest {
    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void packagesPngBytesIntoDeterministicHashAndBoundedChunks() throws Exception {
        byte[] sample = new byte[3500];
        for (int i = 0; i < sample.length; i++) sample[i] = (byte) (i * 31 + 7);

        CarImage.Packaged first = CarImage.packagePng(sample);
        CarImage.Packaged second = CarImage.packagePng(sample);
        assertNotNull(first);
        assertEquals(first.hash(), second.hash());
        assertEquals(12, first.hash().length());
        assertTrue(first.chunks().size() >= 3);

        StringBuilder reassembled = new StringBuilder();
        for (int i = 0; i < first.chunks().size(); i++) {
            String chunk = first.chunks().get(i);
            assertTrue(chunk.length() <= CarImage.CHUNK_CHARS);
            String envelope = BandMessage.carImageReply("img_" + i, first.hash(), i, first.chunks().size(), chunk).toString();
            assertTrue(envelope.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
            reassembled.append(chunk);
        }
        assertArrayEquals(sample, Base64.getDecoder().decode(reassembled.toString()));
    }

    @Test public void supportsHighResolutionPayloadsWithinProtocolChunkLimit() throws Exception {
        byte[] hdSample = new byte[100_000];
        for (int i = 0; i < hdSample.length; i++) hdSample[i] = (byte) (i * 17 + 3);
        CarImage.Packaged packaged = CarImage.packagePng(hdSample);
        assertNotNull(packaged);
        assertTrue(packaged.chunks().size() <= CarImage.MAX_CHUNKS);
        assertNotNull(BandMessage.decode(("{\"v\":1,\"id\":\"img_hd\",\"type\":\"car_image\",\"hash\":\""
                + packaged.hash() + "\",\"index\":" + (packaged.chunks().size() - 1) + "}").getBytes(StandardCharsets.UTF_8)));

        byte[] oversized = new byte[CarImage.MAX_CHUNKS * CarImage.CHUNK_CHARS];
        assertNull(CarImage.packagePng(oversized));
    }

    @Test public void previouslyAdvertisedChunksSurviveAFreshCaptureUntilTheCacheIsClearedOrFull() {
        var cache = new CarImage.Cache(2);
        var advertised = CarImage.packagePng(new byte[3_500]);
        var updated = CarImage.packagePng(new byte[]{1});
        var latest = CarImage.packagePng(new byte[]{2});
        cache.remember(advertised);
        cache.remember(updated);
        assertSame(advertised, cache.get(advertised.hash()));
        cache.remember(latest);
        assertNull(cache.get(advertised.hash()));
        assertSame(updated, cache.get(updated.hash()));
        cache.clear();
        assertNull(cache.get(updated.hash()));
        assertNull(cache.get(latest.hash()));
    }

    @Test public void mattesDarkStudioBackdropAndFeathersRightBottomHalfCarBleed() {
        int w = 320;
        int h = 220;
        int[] src = new int[w * h];
        int darkStudio = argb(255, 14, 20, 34);
        int purpleCar = argb(255, 150, 115, 182);
        int headlight = argb(255, 238, 244, 255);
        int wheelRim = argb(255, 198, 205, 218);

        for (int i = 0; i < src.length; i++) src[i] = darkStudio;
        // Right-bleed purple half-car occupying x in [90..319], y in [70..219] with sloped hood on left.
        for (int y = 70; y < h; y++) {
            int hoodLeft = y < 130 ? 90 + (130 - y) : 90;
            for (int x = hoodLeft; x < w; x++) {
                src[y * w + x] = purpleCar;
            }
        }
        fillRect(src, w, h, 102, 128, 142, 138, headlight);
        drawRing(src, w, h, 224, 178, 34, 22, wheelRim);

        CarImage.NormalizedPixels norm = CarImage.normalizeVehiclePixels(src, w, h);
        assertNotNull(norm);
        assertFalse(norm.rejectedBackdrop());
        assertTrue("Expected contiguous dark studio backdrop to be keyed out", norm.mattedBackdrop());
        assertFalse(norm.opaqueVignette());
        assertFalse("Front bumper on left had studio margin and must stay unfeathered", norm.bleedLeft());
        assertFalse("Roof on top had studio margin and must stay unfeathered", norm.bleedTop());
        assertTrue("Sliced right cabin edge must be detected as bleeding", norm.bleedRight());
        assertTrue("Sliced bottom sill edge must be detected as bleeding", norm.bleedBottom());

        // Left & top studio dead space (~90px and ~70px) must be trimmed away.
        assertTrue("Expected width trimmed from 320, got " + norm.width(), norm.width() <= 240);
        assertTrue("Expected height trimmed from 220, got " + norm.height(), norm.height() <= 160);
        // Outermost right-edge sliced pixels must dissolve smoothly toward transparent.
        int midY = norm.height() / 2;
        int rightEdgeAlpha = (norm.pixels()[midY * norm.width() + (norm.width() - 1)] >>> 24) & 0xFF;
        int interiorAlpha = (norm.pixels()[midY * norm.width() + (norm.width() / 2)] >>> 24) & 0xFF;
        assertTrue("Expected right bleed edge alpha < 24, got " + rightEdgeAlpha, rightEdgeAlpha < 24);
        assertEquals(255, interiorAlpha);
    }

    @Test public void preservesCleanTransparentFullCarCutoutAndTrimsFaintShadowHalo() {
        int w = 400;
        int h = 160;
        int[] src = new int[w * h];
        // Faint alpha=6 invisible shadow halo filling outer margins (as seen in vendor PNG exports).
        int faintHalo = argb(6, 0, 0, 0);
        for (int i = 0; i < src.length; i++) src[i] = faintHalo;

        int silverBody = argb(255, 212, 220, 230);
        int glass = argb(255, 42, 54, 68);
        int tire = argb(255, 28, 32, 38);
        fillRect(src, w, h, 36, 56, 364, 122, silverBody);
        fillRect(src, w, h, 110, 42, 286, 66, glass);
        drawRing(src, w, h, 98, 122, 24, 10, tire);
        drawRing(src, w, h, 302, 122, 24, 10, tire);

        CarImage.NormalizedPixels norm = CarImage.normalizeVehiclePixels(src, w, h);
        assertNotNull(norm);
        assertFalse(norm.rejectedBackdrop());
        assertFalse(norm.mattedBackdrop());
        assertFalse(norm.opaqueVignette());
        assertFalse(norm.bleedLeft());
        assertFalse(norm.bleedRight());
        assertFalse(norm.bleedTop());
        assertFalse(norm.bleedBottom());
        // Faint alpha=6 halo outside [36..364] x [42..146] must be trimmed away.
        assertTrue("Expected width trimmed around 333px, got " + norm.width(), norm.width() <= 340);
        assertTrue("Expected height trimmed around 110px, got " + norm.height(), norm.height() <= 116);
    }

    @Test public void feathersOnlySlicedSideOnTransparentHalfCarCutout() {
        int w = 300;
        int h = 150;
        int[] src = new int[w * h];
        int body = argb(255, 68, 146, 214);
        int window = argb(255, 26, 36, 48);
        // Car starts at x=48 (clean front bumper) and runs flush into x=299 across y=[44..128].
        fillRect(src, w, h, 48, 64, 300, 128, body);
        fillRect(src, w, h, 120, 44, 300, 70, window);

        CarImage.NormalizedPixels norm = CarImage.normalizeVehiclePixels(src, w, h);
        assertNotNull(norm);
        assertFalse(norm.bleedLeft());
        assertTrue(norm.bleedRight());
        assertFalse(norm.bleedTop());
        assertFalse(norm.bleedBottom());

        int sampleY = 50;
        int frontAlpha = (norm.pixels()[sampleY * norm.width() + 6] >>> 24) & 0xFF;
        int slicedRightAlpha = (norm.pixels()[sampleY * norm.width() + (norm.width() - 1)] >>> 24) & 0xFF;
        assertEquals("Intact front bumper must stay crisp opaque", 255, frontAlpha);
        assertTrue("Sliced right edge must dissolve, got " + slicedRightAlpha, slicedRightAlpha < 24);
    }

    @Test public void fallsBackToOpaqueVignetteWithoutPunchingHolesInBlackOnBlackStudioCar() {
        int w = 300;
        int h = 180;
        int[] src = new int[w * h];
        int blackStudio = argb(255, 16, 18, 24);
        int blackPaint = argb(255, 20, 22, 28);
        int chromeTrim = argb(255, 175, 184, 198);
        for (int i = 0; i < src.length; i++) src[i] = blackStudio;
        fillRect(src, w, h, 45, 55, 255, 145, blackPaint);
        drawRing(src, w, h, 95, 138, 24, 16, chromeTrim);
        drawRing(src, w, h, 210, 138, 24, 16, chromeTrim);

        CarImage.NormalizedPixels norm = CarImage.normalizeVehiclePixels(src, w, h);
        assertNotNull(norm);
        assertFalse(norm.rejectedBackdrop());
        assertFalse("Safety valve must prevent flood-fill from eating into black car paint", norm.mattedBackdrop());
        assertTrue("Opaque vignette fallback must soften outer rectangle borders", norm.opaqueVignette());
        int centerAlpha = (norm.pixels()[(norm.height() / 2) * norm.width() + (norm.width() / 2)] >>> 24) & 0xFF;
        int cornerAlpha = (norm.pixels()[0] >>> 24) & 0xFF;
        assertEquals("Interior of black car must have zero holes", 255, centerAlpha);
        assertTrue("Outer corner must dissolve smoothly, got " + cornerAlpha, cornerAlpha < 16);
    }

    @Test public void rejectsPureGradientCardBackdropsAndSoftAmbientGlowBlobs() {
        int w = 320;
        int h = 160;
        int[] gradientCard = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                gradientCard[y * w + x] = argb(255, 16 + x / 16, 22 + y / 8, 40 + (x + y) / 16);
            }
        }
        CarImage.NormalizedPixels rejectedCard = CarImage.normalizeVehiclePixels(gradientCard, w, h);
        assertNotNull(rejectedCard);
        assertTrue(rejectedCard.rejectedBackdrop());
        assertNull(rejectedCard.pixels());

        // Soft semi-transparent radial glow (like Onvo/Firefly iv_lumo).
        int[] glowBlob = new int[w * h];
        float cx = w * 0.5f;
        float cy = h * 0.35f;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float dist = (float) Math.hypot((x - cx) / 120f, (y - cy) / 70f);
                int a = Math.max(0, Math.round(130f * (1f - Math.min(1f, dist))));
                glowBlob[y * w + x] = argb(a, 64, 150, 210);
            }
        }
        CarImage.NormalizedPixels rejectedGlow = CarImage.normalizeVehiclePixels(glowBlob, w, h);
        assertNotNull(rejectedGlow);
        assertTrue(rejectedGlow.rejectedBackdrop());
        assertNull(rejectedGlow.pixels());
    }

    @Test public void brandVehicleImagePoliciesCoverKnownPacksHeuristicsAndSchemaExtension() throws Exception {
        BrandPack onvo = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("onvo-v1.brandpack")));
        BrandPack firefly = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("firefly-v1.brandpack")));
        BrandPack mg = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("mg-v1.brandpack")));
        BrandPack roewe = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("roewe-v1.brandpack")));
        BrandPack zhiji = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("zhiji-v1.brandpack")));
        BrandPack xpeng = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("xpeng-v1.brandpack")));

        assertTrue(WidgetTree.disablesVehicleImageForBrand("ONVO", onvo));
        assertTrue(WidgetTree.disablesVehicleImageForBrand("FIREFLY", firefly));
        assertFalse(WidgetTree.disablesVehicleImageForBrand("XPENG", xpeng));

        assertEquals(List.of("middle_widget_image_placeholder"), WidgetTree.knownBrandVehicleImageIds("MG", mg));
        assertEquals(List.of("middle_widget_image_placeholder"), WidgetTree.knownBrandVehicleImageIds("ROEWE", roewe));
        assertEquals(List.of("iv_car"), WidgetTree.knownBrandVehicleImageIds("ZHIJI", zhiji));

        // Decorative IDs, default gray cars, reload icons, and thin 60x8dp brand wordmarks must be rejected.
        assertTrue(WidgetTree.isNonVehicleImageId("iv_lumo"));
        assertTrue(WidgetTree.isNonVehicleImageId("iv_bg_full"));
        assertTrue(WidgetTree.isNonVehicleImageId("iv_default_car"));
        assertTrue(WidgetTree.isNonVehicleImageId("img_reload"));
        assertTrue(WidgetTree.isNonVehicleImageId("middlewidget_ic_brand"));
        assertFalse(WidgetTree.isHeuristicVehicleCandidate("unnamed_wordmark", 180, 24, 1020, 450));
        assertTrue(WidgetTree.isHeuristicVehicleCandidate("iv_car_render", 540, 240, 1020, 450));

        // Optional fields.vehicleImage supports "none", single ID, and array of IDs, and rejects mixed "none".
        JSONObject base = new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("xpeng.json")), StandardCharsets.UTF_8));
        base.getJSONObject("fields").put("vehicleImage", "none");
        BrandPack explicitNone = BrandPack.parse(base);
        assertTrue(explicitNone.disablesVehicleImage());
        assertTrue(WidgetTree.disablesVehicleImageForBrand("XPENG", explicitNone));

        base.getJSONObject("fields").put("vehicleImage", new JSONArray().put("iv_primary_car").put("iv_secondary_car"));
        BrandPack explicitIds = BrandPack.parse(base);
        assertFalse(explicitIds.disablesVehicleImage());
        assertEquals(List.of("iv_primary_car", "iv_secondary_car"), WidgetTree.knownBrandVehicleImageIds("XPENG", explicitIds));

        base.getJSONObject("fields").put("vehicleImage", new JSONArray().put("iv_primary_car").put("none"));
        try {
            BrandPack.parse(base);
            fail("Expected mixed vehicleImage array containing 'none' to be rejected");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("vehicleImage"));
        }
    }

    @Test public void deduplicatesRapidChunkZeroSyncLogsWithinOneMinuteAndBoundsTargetChunks() {
        assertEquals(48, CarImage.TARGET_CHUNKS);
        assertTrue(GarageApp.shouldLogCarImageSyncStart("", 0L, "VELA:ZEEKR:hash1", 10_000L));
        assertFalse(GarageApp.shouldLogCarImageSyncStart("VELA:ZEEKR:hash1", 10_000L, "VELA:ZEEKR:hash1", 26_000L));
        assertTrue(GarageApp.shouldLogCarImageSyncStart("VELA:ZEEKR:hash1", 10_000L, "VELA:ZEEKR:hash2", 26_000L));
        assertTrue(GarageApp.shouldLogCarImageSyncStart("VELA:ZEEKR:hash1", 10_000L, "VELA:CHERY:hash1", 26_000L));
        assertTrue(GarageApp.shouldLogCarImageSyncStart("VELA:ZEEKR:hash1", 10_000L, "VELA:ZEEKR:hash1", 70_001L));
    }

    private static int argb(int a, int r, int g, int b) {
        return ((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    private static void fillRect(int[] px, int w, int h, int x0, int y0, int x1, int y1, int color) {
        for (int y = Math.max(0, y0); y < Math.min(h, y1); y++) {
            int row = y * w;
            for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) {
                px[row + x] = color;
            }
        }
    }

    private static void drawRing(int[] px, int w, int h, int cx, int cy, int outerR, int innerR, int color) {
        int r2Out = outerR * outerR;
        int r2In = innerR * innerR;
        for (int y = Math.max(0, cy - outerR); y <= Math.min(h - 1, cy + outerR); y++) {
            for (int x = Math.max(0, cx - outerR); x <= Math.min(w - 1, cx + outerR); x++) {
                int d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (d2 <= r2Out && d2 >= r2In) {
                    px[y * w + x] = color;
                }
            }
        }
    }

    @Test public void pixelKeyFingerprintIsDeterministicColonFreeAndDistinguishesDifferentCars() {
        int w = 420;
        int h = 180;
        int[] whiteCar = new int[w * h];
        int[] blackCar = new int[w * h];
        for (int y = 40; y < 150; y++) {
            for (int x = 60; x < 360; x++) {
                whiteCar[y * w + x] = argb(255, 236, 240, 245);
                blackCar[y * w + x] = argb(255, 28, 32, 38);
            }
        }
        String whiteFp1 = CarImage.computePixelKeyFingerprint(whiteCar, w, h);
        String whiteFp2 = CarImage.computePixelKeyFingerprint(whiteCar, w, h);
        String blackFp = CarImage.computePixelKeyFingerprint(blackCar, w, h);

        assertTrue(whiteFp1.startsWith("px_"));
        assertEquals(15, whiteFp1.length());
        assertFalse(whiteFp1.contains(":"));
        assertEquals(whiteFp1, whiteFp2);
        assertFalse(whiteFp1.equals(blackFp));
        assertEquals("", CarImage.computePixelKeyFingerprint(null, w, h));
        assertEquals("", CarImage.computePixelKeyFingerprint(whiteCar, 0, h));
    }
}
