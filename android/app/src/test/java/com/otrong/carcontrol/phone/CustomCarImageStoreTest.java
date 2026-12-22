package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class CustomCarImageStoreTest {

    private static Path resolveAssetsRoot() {
        Path direct = Path.of("src/main/assets");
        if (Files.isDirectory(direct)) return direct;
        Path fromRoot = Path.of("android/app/src/main/assets");
        if (Files.isDirectory(fromRoot)) return fromRoot;
        throw new IllegalStateException("Cannot locate android/app/src/main/assets");
    }

    @Test
    public void loadsAllFourBundledSilhouettesWithinSixChunksAndResolvesByHash() throws Exception {
        Path assetsRoot = resolveAssetsRoot();
        Path tempDir = Files.createTempDirectory("custom_car_store_test");
        CustomCarImageStore store = new CustomCarImageStore(tempDir.toFile(), relPath -> {
            try {
                return Files.readAllBytes(assetsRoot.resolve(relPath));
            } catch (IOException e) {
                return null;
            }
        });

        WearDialConfig.CarMode[] silhouettes = {
                WearDialConfig.CarMode.SEDAN,
                WearDialConfig.CarMode.SUV,
                WearDialConfig.CarMode.MPV,
                WearDialConfig.CarMode.SPORT
        };
        for (WearDialConfig.CarMode mode : silhouettes) {
            assertTrue(mode.isBuiltinSilhouette());
            byte[] png = store.silhouettePngBytes(mode);
            assertNotNull("Missing silhouette asset for " + mode, png);
            assertTrue("Expected PNG header for " + mode,
                    png.length > 100 && (png[0] & 0xFF) == 0x89 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G');

            CarImage.Packaged packaged = store.packagedForMode("GALAXY", mode);
            assertNotNull(packaged);
            assertTrue("Silhouette should transfer in <= 7 chunks, got " + packaged.chunks().size(),
                    packaged.chunks().size() <= 7);
            assertEquals(packaged, store.packagedByHash("GALAXY", WearDialConfig.CarMode.AUTO, packaged.hash()));
        }
    }

    @Test
    public void isolatesCustomPngsPerBrandSanitizesIdsAndSupportsAtomicOverwriteAndClear() throws Exception {
        Path tempDir = Files.createTempDirectory("custom_car_brand_isolation");
        CustomCarImageStore store = new CustomCarImageStore(tempDir.toFile(), rel -> null);

        assertEquals("WULING_V1", CustomCarImageStore.safeBrandId("WULING/V1"));
        assertEquals("GALAXY", CustomCarImageStore.safeBrandId("  "));

        byte[] galaxyCarV1 = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4, 5};
        byte[] galaxyCarV2 = new byte[]{(byte) 0x89, 'P', 'N', 'G', 9, 8, 7, 6, 5, 4};
        byte[] zeekrCar = new byte[]{(byte) 0x89, 'P', 'N', 'G', 11, 22, 33};

        assertFalse(store.hasCustomImage("GALAXY"));
        CarImage.Packaged pGalaxy1 = store.saveCustomPngBytes("GALAXY", galaxyCarV1);
        CarImage.Packaged pZeekr = store.saveCustomPngBytes("ZEEKR", zeekrCar);
        assertNotEquals(pGalaxy1.hash(), pZeekr.hash());

        assertTrue(store.hasCustomImage("GALAXY"));
        assertTrue(store.hasCustomImage("ZEEKR"));
        assertArrayEquals(galaxyCarV1, store.readCustomPngBytes("GALAXY"));
        assertArrayEquals(zeekrCar, store.readCustomPngBytes("ZEEKR"));

        // Fresh store instance reading from disk preserves per-brand custom images
        CustomCarImageStore reloaded = new CustomCarImageStore(tempDir.toFile(), rel -> null);
        assertEquals(pGalaxy1.hash(),
                reloaded.packagedForMode("GALAXY", WearDialConfig.CarMode.CUSTOM).hash());
        assertEquals(pZeekr.hash(),
                reloaded.packagedForMode("ZEEKR", WearDialConfig.CarMode.CUSTOM).hash());

        // Overwriting GALAXY updates hash while ZEEKR remains untouched
        CarImage.Packaged pGalaxy2 = store.saveCustomPngBytes("GALAXY", galaxyCarV2);
        assertNotEquals(pGalaxy1.hash(), pGalaxy2.hash());
        assertEquals(pGalaxy2, store.packagedByHash("GALAXY", WearDialConfig.CarMode.CUSTOM, pGalaxy2.hash()));
        assertArrayEquals(zeekrCar, store.readCustomPngBytes("ZEEKR"));

        // Clearing GALAXY deletes its file without affecting ZEEKR
        assertTrue(store.clearCustomImage("GALAXY"));
        assertFalse(store.hasCustomImage("GALAXY"));
        assertNull(store.packagedForMode("GALAXY", WearDialConfig.CarMode.CUSTOM));
        assertTrue(store.hasCustomImage("ZEEKR"));
    }

    @Test
    public void autoKeysOutWhiteStudioBackdropForAlbumPhotosAndFlatCarIllustrations() {
        int w = 160;
        int h = 90;
        int[] studioPhoto = new int[w * h];
        int whiteBg = 0xFFF7F8FA;
        for (int i = 0; i < studioPhoto.length; i++) {
            studioPhoto[i] = whiteBg;
        }
        // Draw a structured vehicle silhouette + dark window + two dark tires in the center
        for (int y = 30; y < 64; y++) {
            for (int x = 28; x < 132; x++) {
                studioPhoto[y * w + x] = (y < 44 && x > 48 && x < 110) ? 0xFF2B3E52 : 0xFF3E7CB8;
            }
        }
        for (int y = 54; y < 72; y++) {
            for (int x = 42; x < 58; x++) studioPhoto[y * w + x] = 0xFF1D2630;
            for (int x = 102; x < 118; x++) studioPhoto[y * w + x] = 0xFF1D2630;
        }

        CarImage.NormalizedPixels normalized = CarImage.normalizeCustomPixels(studioPhoto, w, h);
        assertNotNull(normalized);
        assertFalse(normalized.rejectedBackdrop());
        assertTrue("Expected white studio backdrop to be keyed out automatically", normalized.mattedBackdrop());
        assertTrue(normalized.width() < w);
        assertTrue(normalized.height() < h);
        // Top-left corner of cropped bounding box (above the roof front hood) must be transparent!
        assertEquals(0, (normalized.pixels()[0] >>> 24) & 0xFF);
        // Center body pixel must remain opaque!
        int mid = (normalized.height() / 2) * normalized.width() + (normalized.width() / 2);
        assertEquals(255, (normalized.pixels()[mid] >>> 24) & 0xFF);
    }

    @Test
    public void injectsOverrideCarImageOnLiveCachedAndReadOnlyRepliesAndBumpsRevisionOnCustomReplace() throws Exception {
        CarImage.Packaged customPkg = CarImage.packagePng(new byte[]{(byte) 0x89, 'P', 'N', 'G', 42, 43, 44});
        assertNotNull(customPkg);

        WearDialConfig.BrandProfile customProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.CUSTOM,
                WearDialConfig.HeroMetric.AUTO,
                true,
                true,
                false,
                List.of(),
                Set.of(),
                Map.of());
        WearDialConfig.Snapshot snap = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM, 7L, customProfile);

        // Even when cardDisablesCarImage=true or brand is read-only / cached without official carImageHash,
        // custom/silhouette overrideCarImage injects carImageHash & carImageChunks and clears noCarImage!
        JSONObject readOnlyReply = BandMessage.reply("ro_1", "ready", "ok")
                .put("brand", "WULING")
                .put("noCarImage", true)
                .put("mapped", new JSONArray())
                .put("vehicle", new JSONObject().put("totalKm", 330).put("updatedAt", 100L));
        WearDialConfig.applyToWireReply(null, snap, readOnlyReply, true, customPkg);
        assertEquals("custom", readOnlyReply.getJSONObject("dial").getString("car"));
        assertEquals(customPkg.hash(), readOnlyReply.getString("carImageHash"));
        assertEquals(customPkg.chunks().size(), readOnlyReply.getInt("carImageChunks"));
        assertFalse(readOnlyReply.has("noCarImage"));

        // Replacing custom car image when CarMode is already CUSTOM forces a revision bump so watches re-sync
        Map<String, Object> map = new HashMap<>();
        SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
                CustomCarImageStoreTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (p, m, args) -> switch (m.getName()) {
                    case "getString" -> map.get(args[0]) instanceof String s ? s : args[1];
                    case "getLong" -> map.get(args[0]) instanceof Long l ? l : args[1];
                    case "edit" -> (SharedPreferences.Editor) Proxy.newProxyInstance(
                            CustomCarImageStoreTest.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class},
                            (ep, em, eargs) -> {
                                if ("putString".equals(em.getName()) || "putLong".equals(em.getName())) {
                                    map.put((String) eargs[0], eargs[1]);
                                    return ep;
                                }
                                if ("remove".equals(em.getName())) {
                                    map.remove((String) eargs[0]);
                                    return ep;
                                }
                                return Boolean.TRUE;
                            });
                    default -> null;
                });
        WearDialConfig cfg = new WearDialConfig(prefs);
        WearDialConfig.Snapshot first = cfg.save("WULING", WearDialConfig.TextScale.MEDIUM, customProfile, false);
        assertEquals(1L, first.revision());
        WearDialConfig.Snapshot unchanged = cfg.save("WULING", WearDialConfig.TextScale.MEDIUM, customProfile, false);
        assertEquals(1L, unchanged.revision());
        WearDialConfig.Snapshot replacedPhoto = cfg.save("WULING", WearDialConfig.TextScale.MEDIUM, customProfile, true);
        assertEquals(2L, replacedPhoto.revision());
    }
}
