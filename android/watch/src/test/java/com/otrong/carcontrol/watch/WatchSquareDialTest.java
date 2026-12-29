package com.otrong.carcontrol.watch;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WatchSquareDialTest {

    @Test
    public void roundAndNarrowScreensKeepSquareDialDisabled() throws Exception {
        JSONObject dial = new JSONObject()
                .put("sqStyle", "squircle_halo")
                .put("sqLayout", "bento_2x2")
                .put("ringPct", 82);
        JSONObject vehicle = new JSONObject().put("electricPercent", 82);

        WatchSquareDialSpec.Spec roundSpec = WatchSquareDialSpec.resolve(
                true, false, dial, vehicle, false, null);
        assertFalse(roundSpec.enabled());
        assertFalse(roundSpec.perimeterEnabled());

        WatchSquareDialSpec.Spec narrowSpec = WatchSquareDialSpec.resolve(
                false, true, dial, vehicle, false, null);
        assertFalse(narrowSpec.enabled());
    }

    @Test
    public void squircleHaloAndBento2x2ResolveChargingAndAodBurnInProtection() throws Exception {
        JSONObject dial = new JSONObject()
                .put("sqStyle", "squircle_halo")
                .put("sqLayout", "bento_2x2")
                .put("ringCh", "ev")
                .put("ringPct", 86)
                .put("ringState", "charging");
        WatchSquareDialSpec.Spec spec = WatchSquareDialSpec.resolve(
                false, false, dial, null, false, null);

        assertTrue(spec.enabled());
        assertTrue(spec.perimeterEnabled());
        assertEquals(WatchSquareDialSpec.SquareStyle.SQUIRCLE_HALO, spec.style());
        assertTrue(spec.isBentoLayout());
        assertEquals(86, spec.primaryPct());
        assertEquals("⚡ 86%", spec.badgeText());

        WatchSquareDialSpec.FrameColors active = WatchSquareDialSpec.resolveColors(
                spec, false, false, 2.0f);
        assertEquals(0xFF10B981, active.primaryColor());
        assertTrue(active.showGlowAndBadge());
        assertTrue(active.strokeWidthPx() >= 6.0f);

        WatchSquareDialSpec.FrameColors aod = WatchSquareDialSpec.resolveColors(
                spec, false, true, 2.0f);
        assertEquals(3.0f, aod.strokeWidthPx(), 0.01f);
        assertFalse(aod.showGlowAndBadge());
        assertEquals(0xB8C8D8E6, aod.primaryColor());
    }

    @Test
    public void dualRailAndHudDockResolveErevVehicleFallbackAndSuppressBadgeForHud() throws Exception {
        JSONObject dial = new JSONObject()
                .put("sqStyle", "dual_rail")
                .put("sqLayout", "hud_dock");
        JSONObject vehicle = new JSONObject()
                .put("electricPercent", 74)
                .put("fuelPercent", 58)
                .put("motion", "已驻车");

        WatchSquareDialSpec.Spec spec = WatchSquareDialSpec.resolve(
                false, false, dial, vehicle, false, null);
        assertTrue(spec.enabled());
        assertTrue(spec.perimeterEnabled());
        assertEquals(WatchSquareDialSpec.SquareStyle.DUAL_RAIL, spec.style());
        assertTrue(spec.isHudDock());
        assertTrue(spec.hasSecondary());
        assertEquals(74, spec.primaryPct());
        assertEquals(58, spec.secondaryPct());
        assertEquals("", spec.badgeText());
    }

    @Test
    public void watchSquareFrameViewNeverInterceptsTouchEvents() throws Exception {
        Path src = Paths.get("src/main/java/com/otrong/carcontrol/watch/WatchSquareFrameView.java");
        if (!Files.exists(src)) {
            src = Paths.get("android/watch/src/main/java/com/otrong/carcontrol/watch/WatchSquareFrameView.java");
        }
        String content = new String(Files.readAllBytes(src), StandardCharsets.UTF_8);
        assertTrue(content.contains("setClickable(false);"));
        assertTrue(content.contains("setFocusable(false);"));
        assertTrue(content.contains("public boolean onTouchEvent(MotionEvent event)"));
        assertTrue(content.contains("return false;"));
        assertTrue(content.contains("buildDualFlankRoundRect("));

        JSONObject phevHaloDial = new JSONObject()
                .put("sqStyle", "squircle_halo")
                .put("sqLayout", "bento_2x2");
        JSONObject phevVehicle = new JSONObject()
                .put("electricPercent", 58)
                .put("fuelPercent", 88)
                .put("motion", "已驻车");
        WatchSquareDialSpec.Spec phevHalo = WatchSquareDialSpec.resolve(
                false, false, phevHaloDial, phevVehicle, false, null);
        assertTrue(phevHalo.hasSecondary());
        assertEquals(58, phevHalo.primaryPct());
        assertEquals(88, phevHalo.secondaryPct());
        assertEquals("电58% · 油88%", phevHalo.badgeText());
    }
}
