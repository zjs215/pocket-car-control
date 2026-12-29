package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class SquareAndBandDialConfigStudioTest {

    @Test
    public void defaultProfileEmitsZeroSquareOrBandKeysAndRoundTripsAllPresets() throws Exception {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();
        WearDialConfig config = new WearDialConfig(prefs);

        WearDialConfig.Snapshot def = config.load("GALAXY");
        assertTrue(def.isDefault());
        assertEquals(WearDialConfig.SquareStyle.NONE, def.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.CLASSIC, def.brandProfile().squareLayout());
        assertEquals(WearDialConfig.BandStyle.NONE, def.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, def.brandProfile().rectCarView());
        assertEquals(WearDialConfig.BandStyle.NONE, def.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, def.brandProfile().capsuleCarView());
        assertEquals("none", def.brandProfile().diagnosticGaugeSummary());

        JSONObject rawPhev = new JSONObject()
                .put("totalKm", 920)
                .put("electricKm", 155)
                .put("electricPercent", 84)
                .put("fuelKm", 765)
                .put("fuelPercent", 62)
                .put("motion", "已驻车");
        JSONObject defDial = def.toDialJson(rawPhev, 4);
        assertFalse(defDial.has("sqStyle"));
        assertFalse(defDial.has("sqLayout"));
        assertFalse(defDial.has("bdStyle"));
        assertFalse(defDial.has("bdCar"));
        assertFalse(defDial.has("rectStyle"));
        assertFalse(defDial.has("capStyle"));
        assertFalse(defDial.has("ringPct"));

        // 1. Square Preset A: SQUIRCLE_BENTO
        WearDialConfig.Snapshot sqBento = def.applyPreset(WearDialConfig.Preset.SQUIRCLE_BENTO);
        assertEquals(WearDialConfig.SquareStyle.SQUIRCLE_HALO, sqBento.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.BENTO_2X2, sqBento.brandProfile().squareLayout());
        assertFalse(sqBento.brandProfile().showEnergyBars());
        assertTrue(sqBento.buttonSummaryLabel().contains("超椭圆环"));
        assertEquals("sq:squircle_halo/bento_2x2", sqBento.brandProfile().diagnosticGaugeSummary());

        config.saveForVehicle("veh_1", "GALAXY", sqBento.textScale(), sqBento.brandProfile(), false);
        WearDialConfig.Snapshot reloaded = config.loadForVehicle("veh_1", "GALAXY");
        assertEquals(WearDialConfig.SquareStyle.SQUIRCLE_HALO, reloaded.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.BENTO_2X2, reloaded.brandProfile().squareLayout());

        // 2. Square Preset B: SQUARE_HUD (Dual Rail EREV/PHEV)
        WearDialConfig.Snapshot sqHud = sqBento.applyPreset(WearDialConfig.Preset.SQUARE_HUD);
        assertEquals(WearDialConfig.SquareStyle.DUAL_RAIL, sqHud.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.HUD_DOCK, sqHud.brandProfile().squareLayout());
        assertEquals(WearDialConfig.RingMetric.DUAL_ENERGY, sqHud.brandProfile().ringMetric());
        JSONObject sqHudDial = sqHud.toDialJson(rawPhev, 4);
        assertEquals("dual_rail", sqHudDial.getString("sqStyle"));
        assertEquals("hud_dock", sqHudDial.getString("sqLayout"));
        assertEquals("dual", sqHudDial.getString("ringCh"));
        assertEquals(84, sqHudDial.getInt("ringPct"));
        assertEquals(62, sqHudDial.getInt("ringSubPct"));

        // 3. Narrow-Rect Pro Band Presets isolate rectStyle/rectCarView without mutating capsuleStyle/capsuleCarView
        WearDialConfig.Snapshot proBand = def.applyPreset(WearDialConfig.Preset.PRO_TWIN_RAIL);
        assertEquals(WearDialConfig.BandStyle.TWIN_RAIL, proBand.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, proBand.brandProfile().rectCarView());
        assertEquals(WearDialConfig.BandStyle.NONE, proBand.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, proBand.brandProfile().capsuleCarView());
        JSONObject proDial = proBand.toDialJson(rawPhev, 4);
        assertEquals("twin_rail", proDial.getString("rectStyle"));
        assertEquals("none", proDial.getString("capStyle"));
        assertEquals("twin_rail", proDial.getString("bdStyle"));
        assertEquals("dual", proDial.getString("ringCh"));
        assertEquals(84, proDial.getInt("ringPct"));
        assertEquals(62, proDial.getInt("ringSubPct"));

        // 4. Pill Capsule Band Preset CAPSULE_HEADLIGHT coexists alongside Narrow-Rect config without overwriting it
        WearDialConfig.Snapshot bothBands = proBand.applyPreset(WearDialConfig.Preset.CAPSULE_HEADLIGHT);
        assertEquals(WearDialConfig.BandStyle.TWIN_RAIL, bothBands.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, bothBands.brandProfile().rectCarView());
        assertEquals(WearDialConfig.BandStyle.CROWN_ARC, bothBands.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, bothBands.brandProfile().capsuleCarView());
        assertTrue(bothBands.brandProfile().diagnosticGaugeSummary().contains("rect:twin_rail/standard"));
        assertTrue(bothBands.brandProfile().diagnosticGaugeSummary().contains("cap:crown_arc/headlight_crop"));

        config.saveForVehicle("veh_both", "GALAXY", bothBands.textScale(), bothBands.brandProfile(), false);
        WearDialConfig.Snapshot reloadedBoth = config.loadForVehicle("veh_both", "GALAXY");
        assertEquals(WearDialConfig.BandStyle.TWIN_RAIL, reloadedBoth.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, reloadedBoth.brandProfile().rectCarView());
        assertEquals(WearDialConfig.BandStyle.CROWN_ARC, reloadedBoth.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, reloadedBoth.brandProfile().capsuleCarView());

        // 5. Pill Capsule Band Preset CAPSULE_PILLAR
        WearDialConfig.Snapshot capPillar = def.applyPreset(WearDialConfig.Preset.CAPSULE_PILLAR);
        assertEquals(WearDialConfig.BandStyle.SIDE_PILLAR, capPillar.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandStyle.NONE, capPillar.brandProfile().rectStyle());
        assertEquals(WearDialConfig.CarMode.OFF, capPillar.brandProfile().carMode());
        assertEquals(WearDialConfig.TextScale.LARGE, capPillar.textScale());
        assertFalse(capPillar.brandProfile().showTitle());
        assertTrue(capPillar.brandProfile().minimalMeta());
    }

    @Test
    public void crownArcAndSidePillarAutoResolveDualFuelAndElectricOnPhevWhileHonoringExplicitSingleMetric() throws Exception {
        JSONObject starship7Phev = new JSONObject()
                .put("totalKm", 824)
                .put("electricKm", 145)
                .put("electricPercent", 84)
                .put("fuelKm", 679)
                .put("fuelPercent", 62)
                .put("motion", "已插枪")
                .put("updatedAt", 1766920000L);

        // 1. Narrow-Rect PRO_CROWN_AERO under default RingMetric.AUTO emits RingChannel.DUAL (Electric 84% + Fuel 62%)
        WearDialConfig.Snapshot rectCrown = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.PRO_CROWN_AERO);
        JSONObject rectCrownDial = rectCrown.toDialJson(starship7Phev, 4, VehicleType.CAR);
        assertEquals("crown_arc", rectCrownDial.getString("rectStyle"));
        assertEquals("topdown_aero", rectCrownDial.getString("rectCar"));
        assertEquals("dual", rectCrownDial.getString("ringCh"));
        assertEquals("charging", rectCrownDial.getString("ringState"));
        assertEquals(84, rectCrownDial.getInt("ringPct"));
        assertEquals(62, rectCrownDial.getInt("ringSubPct"));

        // 2. Capsule CAPSULE_HEADLIGHT (CROWN_ARC) under default RingMetric.AUTO also emits RingChannel.DUAL
        WearDialConfig.Snapshot capCrown = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.CAPSULE_HEADLIGHT);
        JSONObject capCrownDial = capCrown.toDialJson(starship7Phev, 4, VehicleType.CAR);
        assertEquals("crown_arc", capCrownDial.getString("capStyle"));
        assertEquals("dual", capCrownDial.getString("ringCh"));
        assertEquals(84, capCrownDial.getInt("ringPct"));
        assertEquals(62, capCrownDial.getInt("ringSubPct"));

        // 3. Narrow-Rect PRO_PILLAR_HUD (SIDE_PILLAR) under default RingMetric.AUTO also emits RingChannel.DUAL
        WearDialConfig.Snapshot rectPillar = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.PRO_PILLAR_HUD);
        JSONObject rectPillarDial = rectPillar.toDialJson(starship7Phev, 4, VehicleType.CAR);
        assertEquals("side_pillar", rectPillarDial.getString("rectStyle"));
        assertEquals("dual", rectPillarDial.getString("ringCh"));
        assertEquals(84, rectPillarDial.getInt("ringPct"));
        assertEquals(62, rectPillarDial.getInt("ringSubPct"));

        // 4. Explicit RingMetric.ELEC_PCT or RingMetric.FUEL_PCT renders single channel without forcing dual
        WearDialConfig.BrandProfile explicitEvCrown = rectCrown.brandProfile()
                .withRectBandDial(WearDialConfig.BandStyle.CROWN_ARC,
                        WearDialConfig.RingMetric.ELEC_PCT,
                        WearDialConfig.BandCarView.STANDARD);
        WearDialConfig.RingTelemetry evOnly = WearDialConfig.resolveRingTelemetry(
                starship7Phev, explicitEvCrown, VehicleType.CAR);
        assertNotNull(evOnly);
        assertEquals(WearDialConfig.RingChannel.EV, evOnly.channel());
        assertEquals(84, evOnly.primaryPct());
        assertFalse(evOnly.hasSecondary());

        WearDialConfig.BrandProfile explicitFuelCrown = rectCrown.brandProfile()
                .withRectBandDial(WearDialConfig.BandStyle.CROWN_ARC,
                        WearDialConfig.RingMetric.FUEL_PCT,
                        WearDialConfig.BandCarView.STANDARD);
        WearDialConfig.RingTelemetry fuelOnly = WearDialConfig.resolveRingTelemetry(
                starship7Phev, explicitFuelCrown, VehicleType.CAR);
        assertNotNull(fuelOnly);
        assertEquals(WearDialConfig.RingChannel.FUEL, fuelOnly.channel());
        assertEquals(62, fuelOnly.primaryPct());
        assertFalse(fuelOnly.hasSecondary());
    }

    @Test
    public void emitsHeadlightCropHashAlongsideFullCarHashOnlyWhenHeadlightCropActiveAndStaysUnder2048Bytes() throws Exception {
        JSONObject rawVehicle = new JSONObject()
                .put("totalKm", 824)
                .put("electricKm", 135)
                .put("electricPercent", 85)
                .put("fuelKm", 689)
                .put("fuelPercent", 60)
                .put("motion", "已插枪")
                .put("updatedAt", 1766920000L);

        CarImage.Packaged fullCar = new CarImage.Packaged("fullCarHash12", Arrays.asList("AAAA", "BBBB"));
        CarImage.Packaged cropCar = new CarImage.Packaged("cropHeadHash", Collections.singletonList("CCCC"));

        WearDialConfig.Snapshot capHead = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.CAPSULE_HEADLIGHT);
        JSONObject reply = BandMessage.reply("sts_cap_1", "ready", "ok")
                .put("brand", "GALAXY")
                .put("vehicleName", "星舰7")
                .put("carImageHash", fullCar.hash())
                .put("carImageChunks", fullCar.chunks().size())
                .put("mapped", new JSONArray(Arrays.asList("lock", "climate", "window_vent", "trunk")))
                .put("vehicle", rawVehicle);

        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, capHead, reply, false, null, cropCar);

        assertEquals("fullCarHash12", reply.getString("carImageHash"));
        assertEquals(2, reply.getInt("carImageChunks"));
        assertEquals("cropHeadHash", reply.getString("carCropHash"));
        assertEquals(1, reply.getInt("carCropChunks"));

        JSONObject dial = reply.getJSONObject("dial");
        assertEquals("crown_arc", dial.getString("capStyle"));
        assertEquals("headlight_crop", dial.getString("capCar"));
        assertEquals("dual", dial.getString("ringCh"));
        assertEquals("charging", dial.getString("ringState"));
        assertEquals(85, dial.getInt("ringPct"));
        assertEquals(60, dial.getInt("ringSubPct"));
        assertTrue(reply.toString().getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);

        // Switching back to STANDARD bandCarView on both band bezels removes carCropHash cleanly
        WearDialConfig.Snapshot standardSnap = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.PRO_TWIN_RAIL);
        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, standardSnap, reply, false, null, cropCar);
        assertFalse(reply.has("carCropHash"));
        assertFalse(reply.has("carCropChunks"));
        assertEquals("fullCarHash12", reply.getString("carImageHash"));
    }

    @Test
    public void cropsFront58PercentHeadlightSilhouetteForBothLeftAndRightFacingVehiclesWithSmoothRearDissolve() {
        int w = 200;
        int h = 80;
        int[] leftFacing = buildSyntheticSuvSilhouette(w, h, false);
        assertFalse(CarImage.detectFrontOnRight(leftFacing, w, h));

        CarImage.NormalizedPixels leftCrop = CarImage.cropCapsuleHeadlightPixels(leftFacing, w, h);
        assertNotNull(leftCrop);
        assertEquals(93, leftCrop.width());
        int midRow = (leftCrop.height() / 2) * leftCrop.width();
        int frontBumperAlpha = (leftCrop.pixels()[midRow + 2] >>> 24) & 0xFF;
        int rearCutAlpha = (leftCrop.pixels()[midRow + leftCrop.width() - 1] >>> 24) & 0xFF;
        assertEquals("Front headlight edge must remain 100% crisp", 255, frontBumperAlpha);
        assertTrue("Trailing rear cut edge must softly dissolve (< 64 alpha)", rearCutAlpha < 64);

        int[] rightFacing = buildSyntheticSuvSilhouette(w, h, true);
        assertTrue(CarImage.detectFrontOnRight(rightFacing, w, h));

        CarImage.NormalizedPixels rightCrop = CarImage.cropCapsuleHeadlightPixels(rightFacing, w, h);
        assertNotNull(rightCrop);
        assertEquals(93, rightCrop.width());
        int rMidRow = (rightCrop.height() / 2) * rightCrop.width();
        int rightFrontBumperAlpha = (rightCrop.pixels()[rMidRow + rightCrop.width() - 3] >>> 24) & 0xFF;
        int leftRearCutAlpha = (rightCrop.pixels()[rMidRow] >>> 24) & 0xFF;
        assertEquals("Right-facing front headlight edge must remain 100% crisp", 255, rightFrontBumperAlpha);
        assertTrue("Leading rear cut edge must softly dissolve (< 64 alpha)", leftRearCutAlpha < 64);
    }

    @Test
    public void separatesRectBandAndCapsuleBandStudioControlsWithZeroCrossBezelJumping() throws Exception {
        assertEquals(
                Arrays.asList(
                        WearDialStudioModel.PreviewFrame.ROUND,
                        WearDialStudioModel.PreviewFrame.SQUARE,
                        WearDialStudioModel.PreviewFrame.RECT,
                        WearDialStudioModel.PreviewFrame.CAPSULE),
                WearDialStudioModel.PreviewFrame.wearableBezels());

        assertEquals(
                WearDialStudioModel.PreviewFrame.CAPSULE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("小米手环 9")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("小米手环 9 Pro")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("REDMI Watch 5")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.AUTO, Collections.singletonList("vivo WATCH GT")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("Xiaomi Watch S4")));

        // Narrow-Rect (RECT) and Capsule (CAPSULE) have distinct section headers, card titles, pill labels, and preset lists
        assertEquals("窄矩手环一键方案",
                WearDialStudioModel.formFactorPresetSectionTitle(WearDialStudioModel.PreviewFrame.RECT));
        assertEquals("胶囊手环一键方案",
                WearDialStudioModel.formFactorPresetSectionTitle(WearDialStudioModel.PreviewFrame.CAPSULE));
        assertEquals("窄矩手环光轨与车图",
                WearDialStudioModel.formFactorGaugeCardTitle(WearDialStudioModel.PreviewFrame.RECT));
        assertEquals("胶囊手环光轨与特写",
                WearDialStudioModel.formFactorGaugeCardTitle(WearDialStudioModel.PreviewFrame.CAPSULE));
        assertEquals("窄矩手环车图视角",
                WearDialStudioModel.bandCarViewSectionTitle(WearDialStudioModel.PreviewFrame.RECT));
        assertEquals("胶囊手环车图特写",
                WearDialStudioModel.bandCarViewSectionTitle(WearDialStudioModel.PreviewFrame.CAPSULE));
        assertEquals("窄矩液态立柱",
                WearDialStudioModel.bandStylePillLabel(
                        WearDialStudioModel.PreviewFrame.RECT, WearDialConfig.BandStyle.SIDE_PILLAR));
        assertEquals("胶囊液态立柱",
                WearDialStudioModel.bandStylePillLabel(
                        WearDialStudioModel.PreviewFrame.CAPSULE, WearDialConfig.BandStyle.SIDE_PILLAR));

        // Every preset exposed on Narrow-Rect (RECT) stays strictly on PreviewFrame.RECT (never jumps to CAPSULE)
        List<WearDialConfig.Preset> rectPresets =
                WearDialStudioModel.formFactorPresetsForBezel(WearDialStudioModel.PreviewFrame.RECT);
        assertEquals(4, rectPresets.size());
        assertTrue(rectPresets.contains(WearDialConfig.Preset.PRO_PERIMETER_RING));
        for (WearDialConfig.Preset preset : rectPresets) {
            assertEquals("Narrow-Rect preset " + preset + " must never jump to CAPSULE",
                    WearDialStudioModel.PreviewFrame.RECT,
                    WearDialStudioModel.targetBezelForPreset(preset, WearDialStudioModel.PreviewFrame.RECT));
        }

        // Every preset exposed on Capsule (CAPSULE) stays strictly on PreviewFrame.CAPSULE (never jumps to RECT)
        List<WearDialConfig.Preset> capPresets =
                WearDialStudioModel.formFactorPresetsForBezel(WearDialStudioModel.PreviewFrame.CAPSULE);
        assertEquals(4, capPresets.size());
        assertTrue(capPresets.contains(WearDialConfig.Preset.CAPSULE_PERIMETER_RING));
        for (WearDialConfig.Preset preset : capPresets) {
            assertEquals("Capsule preset " + preset + " must never jump to RECT",
                    WearDialStudioModel.PreviewFrame.CAPSULE,
                    WearDialStudioModel.targetBezelForPreset(preset, WearDialStudioModel.PreviewFrame.CAPSULE));
        }

        // Static guard on WearDialStudioDialog.java: dedicated rect handlers stay on PreviewFrame.RECT
        Path dialogPath = resolveSourcePath("WearDialStudioDialog.java");
        String dialogSrc = new String(Files.readAllBytes(dialogPath), StandardCharsets.UTF_8);
        assertTrue(dialogSrc.contains("private void onRectBandStylePillTapped("));
        assertTrue(dialogSrc.contains("private void onCapsuleBandStylePillTapped("));
        assertTrue(dialogSrc.contains("private void onRectBandCarViewPillTapped("));
        assertTrue(dialogSrc.contains("private void onCapsuleBandCarViewPillTapped("));
        int rectHandlerStart = dialogSrc.indexOf("private void onRectBandStylePillTapped(");
        int capHandlerStart = dialogSrc.indexOf("private void onCapsuleBandStylePillTapped(");
        assertTrue(rectHandlerStart > 0 && capHandlerStart > rectHandlerStart);
        String rectStyleHandlerBody = dialogSrc.substring(rectHandlerStart, capHandlerStart);
        assertTrue(rectStyleHandlerBody.contains("wearableBezel = WearDialStudioModel.PreviewFrame.RECT;"));
        assertFalse("Narrow-Rect style pill handler must never jump wearableBezel to CAPSULE",
                rectStyleHandlerBody.contains("PreviewFrame.CAPSULE"));
        assertTrue(dialogSrc.contains("drawHighContrastEnergyPill("));
        assertTrue(dialogSrc.contains("botArcCy = bottom - inset - arcR"));
        assertEquals("上下天际弧", WearDialConfig.BandStyle.CROWN_ARC.label);
        assertTrue(WearDialStudioModel.describeBandDialHint(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialConfig.BandStyle.CROWN_ARC,
                WearDialConfig.BandCarView.STANDARD,
                VehicleType.CAR).contains("上弧翡翠绿纯电 + 下弧冰晶蓝燃油"));

        // Preserves custom car image when applying CAPSULE_HEADLIGHT
        WearDialConfig.Snapshot customSaved = WearDialStudioModel.applyPresetPreservingCustomCar(
                WearDialConfig.Snapshot.DEFAULT, WearDialConfig.Preset.CAPSULE_HEADLIGHT, true);
        assertEquals(WearDialConfig.CarMode.CUSTOM, customSaved.brandProfile().carMode());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, customSaved.brandProfile().capsuleCarView());

        // Square Bento 2x2 exposes 4 quick tiles on Screen 1 even when twoPage is true
        List<CarAction> actions = Arrays.asList(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK, CarAction.FIND);
        WearDialStudioModel.DualScreenPreviewSpec sqBentoSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        actions,
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.SQUARE,
                        true,
                        true,
                        false,
                        WearDialConfig.RingStyle.NONE,
                        WearDialConfig.RoundLayout.CLASSIC_STACK,
                        WearDialConfig.SquareStyle.SQUIRCLE_HALO,
                        WearDialConfig.SquareLayout.BENTO_2X2,
                        WearDialConfig.BandStyle.NONE,
                        WearDialConfig.BandCarView.STANDARD);
        assertEquals(4, sqBentoSpec.screen1QuickButtons().size());
        assertTrue(sqBentoSpec.relationCaption().contains("2×2 毛玻璃方格"));
    }


    @Test
    public void outerPerimeterProgressRingSupportsSquareNarrowRectAndCapsuleInBothSingle360AndDualPhevModes() throws Exception {
        JSONObject yao8Phev = new JSONObject()
                .put("totalKm", 1303)
                .put("electricPercent", 58)
                .put("fuelPercent", 88)
                .put("motion", "已驻车")
                .put("updatedAt", 1766920000L);
        JSONObject bevOnly = new JSONObject()
                .put("totalKm", 510)
                .put("electricKm", 510)
                .put("electricPercent", 76)
                .put("motion", "已驻车")
                .put("updatedAt", 1766920000L);

        // 1. Square Watch SQUIRCLE_BENTO (SQUIRCLE_HALO): dual C-ring on PHEV, single 360° clockwise on BEV
        WearDialConfig.Snapshot sqHalo = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.SQUIRCLE_BENTO);
        JSONObject sqPhevDial = sqHalo.toDialJson(yao8Phev, 4, VehicleType.CAR);
        assertEquals("squircle_halo", sqPhevDial.getString("sqStyle"));
        assertEquals("dual", sqPhevDial.getString("ringCh"));
        assertEquals(58, sqPhevDial.getInt("ringPct"));
        assertEquals(88, sqPhevDial.getInt("ringSubPct"));

        JSONObject sqBevDial = sqHalo.toDialJson(bevOnly, 4, VehicleType.CAR);
        assertEquals("ev", sqBevDial.getString("ringCh"));
        assertEquals(76, sqBevDial.getInt("ringPct"));
        assertFalse(sqBevDial.has("ringSubPct"));

        // 2. Narrow-Rect Band PRO_PERIMETER_RING ("perimeter_ring"): isolated from capsule, dual on PHEV, single on BEV
        WearDialConfig.Snapshot rectPerim = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.PRO_PERIMETER_RING);
        assertEquals(WearDialConfig.BandStyle.PERIMETER_RING, rectPerim.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandStyle.NONE, rectPerim.brandProfile().capsuleStyle());
        assertEquals("贴边外圈环", WearDialStudioModel.bandStylePillLabel(
                WearDialStudioModel.PreviewFrame.RECT, WearDialConfig.BandStyle.PERIMETER_RING));
        assertEquals(WearDialConfig.Preset.PRO_PERIMETER_RING,
                WearDialStudioModel.matchingPreset(
                        rectPerim.textScale(),
                        rectPerim.brandProfile().carMode(),
                        rectPerim.brandProfile().heroMetric(),
                        rectPerim.brandProfile().showEnergyBars(),
                        rectPerim.brandProfile().showTitle(),
                        rectPerim.brandProfile().minimalMeta(),
                        rectPerim.brandProfile().ringStyle(),
                        rectPerim.brandProfile().ringMetric(),
                        rectPerim.brandProfile().roundLayout(),
                        rectPerim.brandProfile().squareStyle(),
                        rectPerim.brandProfile().squareLayout(),
                        rectPerim.brandProfile().rectStyle(),
                        rectPerim.brandProfile().rectCarView(),
                        rectPerim.brandProfile().capsuleStyle(),
                        rectPerim.brandProfile().capsuleCarView(),
                        WearDialStudioModel.PreviewFrame.RECT));
        JSONObject rectPerimDial = rectPerim.toDialJson(yao8Phev, 4, VehicleType.CAR);
        assertEquals("perimeter_ring", rectPerimDial.getString("rectStyle"));
        assertEquals("none", rectPerimDial.getString("capStyle"));
        assertEquals("dual", rectPerimDial.getString("ringCh"));
        assertEquals(58, rectPerimDial.getInt("ringPct"));
        assertEquals(88, rectPerimDial.getInt("ringSubPct"));

        // 3. Capsule Band CAPSULE_PERIMETER_RING ("perimeter_ring" + HEADLIGHT_CROP): coexists with rect config
        WearDialConfig.Snapshot bothPerim = rectPerim.applyPreset(WearDialConfig.Preset.CAPSULE_PERIMETER_RING);
        assertEquals(WearDialConfig.BandStyle.PERIMETER_RING, bothPerim.brandProfile().rectStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, bothPerim.brandProfile().rectCarView());
        assertEquals(WearDialConfig.BandStyle.PERIMETER_RING, bothPerim.brandProfile().capsuleStyle());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, bothPerim.brandProfile().capsuleCarView());
        assertEquals("跑道外圈环", WearDialStudioModel.bandStylePillLabel(
                WearDialStudioModel.PreviewFrame.CAPSULE, WearDialConfig.BandStyle.PERIMETER_RING));
        assertEquals(WearDialConfig.Preset.CAPSULE_PERIMETER_RING,
                WearDialStudioModel.matchingPreset(
                        bothPerim.textScale(),
                        bothPerim.brandProfile().carMode(),
                        bothPerim.brandProfile().heroMetric(),
                        bothPerim.brandProfile().showEnergyBars(),
                        bothPerim.brandProfile().showTitle(),
                        bothPerim.brandProfile().minimalMeta(),
                        bothPerim.brandProfile().ringStyle(),
                        bothPerim.brandProfile().ringMetric(),
                        bothPerim.brandProfile().roundLayout(),
                        bothPerim.brandProfile().squareStyle(),
                        bothPerim.brandProfile().squareLayout(),
                        bothPerim.brandProfile().rectStyle(),
                        bothPerim.brandProfile().rectCarView(),
                        bothPerim.brandProfile().capsuleStyle(),
                        bothPerim.brandProfile().capsuleCarView(),
                        WearDialStudioModel.PreviewFrame.CAPSULE));

        Path dialogPath = resolveSourcePath("WearDialStudioDialog.java");
        String dialogSrc = new String(Files.readAllBytes(dialogPath), StandardCharsets.UTF_8);
        assertTrue(dialogSrc.contains("drawRoundedPerimeterProgressRing("));
        assertTrue(dialogSrc.contains("WearDialConfig.BandStyle.PERIMETER_RING"));
    }

    @Test
    public void isolatesPerimeterGaugesToTwoPageAndRendersBottomFuelReadoutOnSkylineArc() throws Exception {
        // 1. All form-factor bezel presets require two-page layout, whereas universal presets do not
        assertFalse(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.CLASSIC));
        assertFalse(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.BIG_NUMERAL));
        assertFalse(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.COMPACT_KEYS));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.PRO_PERIMETER_RING));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.PRO_CROWN_AERO));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.PRO_TWIN_RAIL));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.PRO_PILLAR_HUD));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.CAPSULE_PERIMETER_RING));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.SQUIRCLE_BENTO));
        assertTrue(WearDialStudioModel.presetRequiresTwoPageLayout(WearDialConfig.Preset.STAR_RING));

        // 2. Single-page mode suppresses square/band outer gauges and communicates auto-hide clearly
        assertTrue(WearDialStudioModel.isSquareOrBandPerimeterSuppressedOnSinglePage(
                WearDialStudioModel.PreviewFrame.RECT,
                false,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.BandStyle.PERIMETER_RING,
                WearDialConfig.BandStyle.NONE));
        assertFalse(WearDialStudioModel.isSquareOrBandPerimeterSuppressedOnSinglePage(
                WearDialStudioModel.PreviewFrame.RECT,
                true,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.BandStyle.PERIMETER_RING,
                WearDialConfig.BandStyle.NONE));
        assertTrue(WearDialStudioModel.isSquareOrBandPerimeterSuppressedOnSinglePage(
                WearDialStudioModel.PreviewFrame.CAPSULE,
                false,
                WearDialConfig.SquareStyle.NONE,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandStyle.CROWN_ARC));
        assertTrue(WearDialStudioModel.isSquareOrBandPerimeterSuppressedOnSinglePage(
                WearDialStudioModel.PreviewFrame.SQUARE,
                false,
                WearDialConfig.SquareStyle.SQUIRCLE_HALO,
                WearDialConfig.BandStyle.NONE,
                WearDialConfig.BandStyle.NONE));
        assertTrue(WearDialStudioModel.formatWearPageLayoutHint(false, true).contains("仅在「双屏分页」生效"));

        List<CarAction> actions = Arrays.asList(
                CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.TRUNK);
        WearDialStudioModel.DualScreenPreviewSpec singleRectWithGauge =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        actions,
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.RECT,
                        false,
                        true,
                        false,
                        WearDialConfig.RingStyle.NONE,
                        WearDialConfig.RoundLayout.CLASSIC_STACK,
                        WearDialConfig.SquareStyle.NONE,
                        WearDialConfig.SquareLayout.CLASSIC,
                        WearDialConfig.BandStyle.CROWN_ARC,
                        WearDialConfig.BandCarView.STANDARD,
                        WearDialConfig.BandStyle.NONE,
                        WearDialConfig.BandCarView.STANDARD);
        assertFalse(singleRectWithGauge.twoPageLayout());
        assertEquals(Arrays.asList("车锁", "寻车"), singleRectWithGauge.screen1QuickButtons());
        assertTrue(singleRectWithGauge.relationCaption().contains("外圈光轨已自动隐藏"));
        assertFalse(singleRectWithGauge.relationCaption().contains("顶冠弧"));

        // 3. Static guards on WearDialStudioDialog.java: single-page preview hides square/band gauges & crown_arc splits top EV + bottom Fuel pills
        Path dialogPath = resolveSourcePath("WearDialStudioDialog.java");
        String dialogSrc = new String(Files.readAllBytes(dialogPath), StandardCharsets.UTF_8);
        assertTrue(dialogSrc.contains("boolean squareGaugeOn = spec.twoPageLayout() && square && draftSquareStyle.isEnabled();"));
        assertTrue(dialogSrc.contains("boolean bandGaugeOn = spec.twoPageLayout() && band && activeBandStyle.isEnabled();"));
        assertTrue(dialogSrc.contains("WearDialStudioModel.presetRequiresTwoPageLayout(preset)"));
        assertTrue(dialogSrc.contains("crownDualSplitPills"));
        assertTrue(dialogSrc.contains("drawSingleChannelEnergyPill("));
    }

    private static Path resolveSourcePath(String fileName) {
        Path direct = Paths.get("src/main/java/com/otrong/carcontrol/phone/" + fileName);
        if (Files.exists(direct)) return direct;
        Path fromRoot = Paths.get("app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
        if (Files.exists(fromRoot)) return fromRoot;
        return Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
    }

    private static int[] buildSyntheticSuvSilhouette(int w, int h, boolean frontOnRight) {
        int[] px = new int[w * h];
        int minX = 20;
        int maxX = 179;
        int bottomY = 66;
        for (int x = minX; x <= maxX; x++) {
            float rel = (x - minX) / (float) (maxX - minX);
            float fromFront = frontOnRight ? (1f - rel) : rel;
            int topY;
            if (fromFront < 0.36f) {
                topY = 36;
            } else if (fromFront < 0.48f) {
                float t = (fromFront - 0.36f) / 0.12f;
                topY = Math.round(36 - t * 22f);
            } else {
                topY = 14;
            }
            for (int y = topY; y <= bottomY; y++) {
                px[y * w + x] = 0xFFF2F6FA;
            }
        }
        return px;
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("contains".equals(name)) return data.containsKey(args[0]);
                            if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                            if ("getString".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof String ? v : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Boolean ? v : args[1];
                            }
                            if ("getInt".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Integer ? v : args[1];
                            }
                            if ("getLong".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Long ? v : args[1];
                            }
                            if ("getFloat".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Float ? v : args[1];
                            }
                            if ("edit".equals(name)) return editor();
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }

        private SharedPreferences.Editor editor() {
            final Map<String, Object> staged = new HashMap<String, Object>();
            final boolean[] clear = new boolean[]{false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("putString".equals(name) || "putBoolean".equals(name)
                                    || "putInt".equals(name) || "putLong".equals(name)
                                    || "putFloat".equals(name)) {
                                staged.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                staged.put((String) args[0], null);
                                return proxy;
                            }
                            if ("clear".equals(name)) {
                                clear[0] = true;
                                staged.clear();
                                return proxy;
                            }
                            if ("apply".equals(name) || "commit".equals(name)) {
                                if (clear[0]) data.clear();
                                for (Map.Entry<String, Object> entry : staged.entrySet()) {
                                    if (entry.getValue() == null) data.remove(entry.getKey());
                                    else data.put(entry.getKey(), entry.getValue());
                                }
                                return Boolean.TRUE;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }
    }
}
