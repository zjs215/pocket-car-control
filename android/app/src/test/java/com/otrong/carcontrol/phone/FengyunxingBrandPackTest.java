package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FengyunxingBrandPackTest {
    private static final String DK7S_LOGO_DIGEST =
            "000010001000381a3bff3b1e71fefbfef95e3bff7d3e7d7a3800200020000000:40696ce66c756040";
    private static final String DK7S_DIGITAL_KEY_DIGEST =
            "00000000018001c001e009b80fb807e001c003f00fb81db001e001c000800000:000c2b0b0e2b260c";
    private static final String DK7S_SERVICE_DIGEST =
            "00000000000000f8008800d830707f207bec79fe7bfe7c7837e0000000000000:0003057227234e00";
    private static final String DK7S_SETTINGS_DIGEST =
            "0000000000000ff00810199813c8366c366c13c8199808100ff003c000000000:00162b55552b1600";
    private static final String DK7S_LOCK_CLOSED_DIGEST =
            "0000000007e00c200c200c201ff8300c200c218c218c200c200c3ff800000000:0016322349494100";
    private static final String DK7S_UNLOCK_OPEN_DIGEST =
            "00000000003e003e002300201ff8300c200c218c218c200c200c3ff800000000:000206454d4d4100";
    private static final String DK7S_CLIMATE_OPEN_DIGEST =
            "000000000f80098009bc0de405843ffc3ffc21a027b03d90019001f000000000:1828290c4f4a0a04";
    private static final String DK7S_CLIMATE_CLOSE_DIGEST =
            "00000000018005a00db01198300c200c2004200c300c10180c3007e000000000:002a2b4141611308";

    private static Path brandPacks() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (String candidate : candidates) {
            Path p = Paths.get(candidate);
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("fengyunxing.json"));
        BrandPack pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("fengyunxing/v2/icon.webp", pack.icon().path());
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(new BrandConfig(pack), null));
        return pack;
    }

    @Test
    public void validatesSignedV2PackAndSmoothUpgradeFromV1() throws Exception {
        Path dir = brandPacks();
        Path signedV2 = dir.resolve("fengyunxing-v2.brandpack");
        assertTrue(Files.isRegularFile(signedV2));
        byte[] signedV2Bytes = Files.readAllBytes(signedV2);
        assertEquals("50d365f3cdc03364",
                new JSONObject(new String(signedV2Bytes, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack packV2 = BrandPackStore.verified(signedV2Bytes);
        byte[] json = Files.readAllBytes(dir.resolve("fengyunxing.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)), packV2.payloadSha256()),
                packV2);

        Path signedV1 = dir.resolve("fengyunxing-v1.brandpack");
        assertTrue(Files.isRegularFile(signedV1));
        BrandPack packV1 = BrandPackStore.verified(Files.readAllBytes(signedV1));
        assertEquals(1, packV1.version());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND,
                BrandResourceCenter.classifyOperation(packV2, false, packV1, true, "FENGYUNXING").operation());
    }

    @Test
    public void matchesDk7sRuntimeCloudBitmapsAndRejectsNonControlChromeIcons() {
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                WidgetIcons.matchFengyunxing4x2Digest16(DK7S_LOCK_CLOSED_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchFengyunxing4x2Digest16(DK7S_UNLOCK_OPEN_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                WidgetIcons.matchFengyunxing4x2Digest16(DK7S_CLIMATE_OPEN_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                WidgetIcons.matchFengyunxing4x2Digest16(DK7S_CLIMATE_CLOSE_DIGEST));

        assertNull(WidgetIcons.matchFengyunxing4x2Digest16(DK7S_LOGO_DIGEST));
        assertNull(WidgetIcons.matchFengyunxing4x2Digest16(DK7S_DIGITAL_KEY_DIGEST));
        assertNull(WidgetIcons.matchFengyunxing4x2Digest16(DK7S_SERVICE_DIGEST));
        assertNull(WidgetIcons.matchFengyunxing4x2Digest16(DK7S_SETTINGS_DIGEST));
    }

    @Test
    public void preservesIconDirectionForGenericLockLabelAndPromotesDk7sFourSlotPairs() throws Exception {
        BrandConfig config = new BrandConfig(rules());
        assertEquals(4, config.slotModels.size());
        assertEquals("clickImage1T", config.slotModels.get(0).icon());
        assertEquals("clickText1", config.slotModels.get(0).labelView());

        // Generic "车锁" text must NOT force Direction.LOCK over padlock icon matching.
        assertNull(config.controls.matchTextLabel("车锁"));

        WidgetIcons.Match lockMatch = config.controls.matchTextLabel("上锁");
        WidgetIcons.Match unlockMatch = config.controls.matchTextLabel("解锁");
        WidgetIcons.Match climateOpenMatch = config.controls.matchTextLabel("开空调");
        WidgetIcons.Match climateCloseMatch = config.controls.matchTextLabel("关空调");

        assertNotNull(lockMatch);
        assertEquals(CarAction.LOCK, lockMatch.action());
        assertEquals(ControlDirection.LOCK, WidgetTree.effectiveLockDirection(lockMatch));

        assertNotNull(unlockMatch);
        assertEquals(CarAction.LOCK, unlockMatch.action());
        assertEquals(ControlDirection.UNLOCK, WidgetTree.effectiveLockDirection(unlockMatch));

        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), climateOpenMatch);
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), climateCloseMatch);

        List<WidgetTree.Button> dk7sButtons = Arrays.asList(
                new WidgetTree.Button(null, "clickLayout1", "fp1", null, "车锁", "", lockMatch, null, null),
                new WidgetTree.Button(null, "clickLayout2", "fp2", null, "车锁", "", unlockMatch, null, null),
                new WidgetTree.Button(null, "clickLayout3", "fp3", null, "空调", "", climateOpenMatch, null, null),
                new WidgetTree.Button(null, "clickLayout4", "fp4", null, "空调", "", climateCloseMatch, null, null));
        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(config, dk7sButtons));

        Map<CarAction, BrandAdapter.Control> live = new LinkedHashMap<>();
        CarAction firstClimate = GalaxyWidgets.resolveSlotAction(
                config, CarAction.CLIMATE, ControlDirection.OPEN, live);
        assertEquals(CarAction.CLIMATE, firstClimate);
        BrandAdapter.Target openTarget = new BrandAdapter.Target(
                config.brand, 1, 1L, "clickLayout3", "fp3", "开启空调", "", ControlDirection.OPEN, null, 0L);
        live.put(CarAction.CLIMATE, new BrandAdapter.Control(
                openTarget, "", "", "", ControlDirection.OPEN, false));

        CarAction secondClimate = GalaxyWidgets.resolveSlotAction(
                config, CarAction.CLIMATE, ControlDirection.CLOSE, live);
        assertEquals(CarAction.CLIMATE_TOGGLE, secondClimate);
    }
}
