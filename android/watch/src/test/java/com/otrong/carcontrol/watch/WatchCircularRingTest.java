package com.otrong.carcontrol.watch;

import android.view.Display;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WatchCircularRingTest {

    @Test
    public void keepsSquareScreensAndDefaultDialCompletelyDisabled() throws Exception {
        JSONObject vehicle = new JSONObject().put("totalKm", 520).put("electricPercent", 82);
        assertEquals(
                WatchCircularRingSpec.Spec.DISABLED,
                WatchCircularRingSpec.resolve(true, null, vehicle, false, null));
        assertEquals(
                WatchCircularRingSpec.Spec.DISABLED,
                WatchCircularRingSpec.resolve(true, new JSONObject().put("ring", "none"), vehicle, false, null));
        assertEquals(
                WatchCircularRingSpec.Spec.DISABLED,
                WatchCircularRingSpec.resolve(false, new JSONObject().put("ring", "arc_270").put("ringPct", 82),
                        vehicle, false, null));
    }

    @Test
    public void resolvesPrecomputedWirePayloadsForStarRingDualSplitAndOrbitalChronoTicks() throws Exception {
        // 1. Scheme A: 270° Star-Ring (charging state)
        JSONObject starDial = new JSONObject()
                .put("ring", "arc_270")
                .put("roundLayout", "cockpit_card")
                .put("ringCh", "ev")
                .put("ringPct", 76)
                .put("ringState", "charging");
        WatchCircularRingSpec.Spec starSpec = WatchCircularRingSpec.resolve(true, starDial, null, false, null);
        assertTrue(starSpec.enabled());
        assertEquals(WatchCircularRingSpec.RingStyle.ARC_270, starSpec.style());
        assertEquals(WatchCircularRingSpec.RoundLayout.COCKPIT_CARD, starSpec.roundLayout());
        assertEquals(76, starSpec.primaryPct());
        assertEquals(WatchCircularRingSpec.RingState.CHARGING, starSpec.state());
        assertEquals("⚡ 76%", starSpec.bottomBadgeText());

        // 2. Scheme B: Split-Arc Dual-Energy EREV (EV low 14% amber, Fuel 72% normal)
        JSONObject dualDial = new JSONObject()
                .put("ring", "dual_split")
                .put("roundLayout", "chrono_numeral")
                .put("ringCh", "dual")
                .put("ringPct", 14)
                .put("ringSubPct", 72)
                .put("ringState", "normal")
                .put("ringLow", true)
                .put("ringSubLow", false);
        WatchCircularRingSpec.Spec dualSpec = WatchCircularRingSpec.resolve(true, dualDial, null, false, null);
        assertTrue(dualSpec.enabled());
        assertTrue(dualSpec.hasSecondary());
        assertEquals(14, dualSpec.primaryPct());
        assertEquals(72, dualSpec.secondaryPct());
        assertTrue(dualSpec.primaryLow());
        assertFalse(dualSpec.secondaryLow());
        assertTrue(dualSpec.bottomBadgeText().contains("电14% · 油72%"));

        // Honest % badge rules (FB-261229-D8KW): suppress km-estimated % text while keeping visual arc percentages,
        // and explicitly label single real percentage as 电% or 油%
        JSONObject deepalDualEstimatedFuel = new JSONObject()
                .put("ring", "dual_split")
                .put("ringCh", "dual")
                .put("ringPct", 53)
                .put("ringSubPct", 28)
                .put("ringSubEst", true)
                .put("ringState", "normal");
        WatchCircularRingSpec.Spec deepalSpec = WatchCircularRingSpec.resolve(
                true, deepalDualEstimatedFuel, null, false, null);
        assertEquals(53, deepalSpec.primaryPct());
        assertEquals(28, deepalSpec.secondaryPct());
        assertEquals("电53%", deepalSpec.bottomBadgeText());

        JSONObject voyahBothEstimated = new JSONObject()
                .put("ring", "dual_split")
                .put("ringCh", "dual")
                .put("ringPct", 34)
                .put("ringEst", true)
                .put("ringSubPct", 1)
                .put("ringSubEst", true)
                .put("ringState", "normal");
        WatchCircularRingSpec.Spec voyahSpec = WatchCircularRingSpec.resolve(
                true, voyahBothEstimated, null, false, null);
        assertEquals(34, voyahSpec.primaryPct());
        assertEquals(1, voyahSpec.secondaryPct());
        assertEquals("", voyahSpec.bottomBadgeText());

        JSONObject singleFuelArc = new JSONObject()
                .put("ring", "arc_270")
                .put("ringCh", "fuel")
                .put("ringPct", 71)
                .put("ringState", "normal");
        assertEquals("油71%",
                WatchCircularRingSpec.resolve(true, singleFuelArc, null, false, null).bottomBadgeText());

        JSONObject kmOnlyConfigPush = new JSONObject().put("ring", "dual_split");
        JSONObject voyahKmOnlyVehicle = new JSONObject()
                .put("totalKm", 178)
                .put("electricKm", 170)
                .put("fuelKm", 8);
        WatchCircularRingSpec.Spec kmOnlyDerived = WatchCircularRingSpec.resolve(
                true, kmOnlyConfigPush, voyahKmOnlyVehicle, false, null);
        assertEquals(34, kmOnlyDerived.primaryPct());
        assertEquals("", kmOnlyDerived.bottomBadgeText());

        WatchCircularRingSpec.RingColors dualColors = WatchCircularRingSpec.resolveColors(
                dualSpec, false, false, 2.0f, 466);
        assertEquals(0xFFF59E0B, dualColors.primaryColor());
        assertEquals(0xFF60A5FA, dualColors.secondaryColor());
        assertTrue(dualColors.showGlowAndBadge());

        // 3. Scheme C: 360° 36-Tick Orbital Dock
        JSONObject ticksDial = new JSONObject()
                .put("ring", "ticks_360")
                .put("roundLayout", "orbital_dock")
                .put("ringCh", "ev")
                .put("ringPct", 50)
                .put("ringState", "normal");
        WatchCircularRingSpec.Spec ticksSpec = WatchCircularRingSpec.resolve(true, ticksDial, null, false, null);
        assertTrue(ticksSpec.enabled());
        assertTrue(ticksSpec.isOrbitalDock());
        assertEquals("", ticksSpec.bottomBadgeText());
        assertEquals(18, WatchCircularRingSpec.activeTickCount(50));
        assertEquals(1, WatchCircularRingSpec.activeTickCount(1));
        assertEquals(0, WatchCircularRingSpec.activeTickCount(0));
        assertArrayEquals(new int[]{18, 2, 2, 18}, WatchCircularRingSpec.orbitalButtonBottomLift336(4));
    }

    @Test
    public void fallsBackToCachedVehiclePercentagesOnLiveConfigPushWithoutFlicker() throws Exception {
        // Simulates receiving a status frame first (bars=false stripped percentages from vehicle, cached in lastRingPercentages),
        // followed by a live Studio 2.0 config push switching arc_270 -> dual_split without ringPct in configPush!
        JSONObject initialStatusDial = new JSONObject()
                .put("ring", "arc_270")
                .put("ringCh", "dual")
                .put("ringPct", 83)
                .put("ringSubPct", 65)
                .put("ringState", "normal");
        WatchCircularRingSpec.Spec first = WatchCircularRingSpec.resolve(true, initialStatusDial, null, false, null);
        WatchCircularRingSpec.CachedPercentages cached = first.toCachedPercentages();

        JSONObject liveConfigPushDial = new JSONObject()
                .put("rev", 9)
                .put("ring", "dual_split")
                .put("ringMetric", "dual_energy")
                .put("roundLayout", "chrono_numeral");
        WatchCircularRingSpec.Spec afterConfigPush = WatchCircularRingSpec.resolve(
                true, liveConfigPushDial, new JSONObject().put("totalKm", 920), false, cached);
        assertTrue(afterConfigPush.enabled());
        assertEquals(WatchCircularRingSpec.RingStyle.DUAL_SPLIT, afterConfigPush.style());
        assertEquals(83, afterConfigPush.primaryPct());
        assertEquals(65, afterConfigPush.secondaryPct());
    }

    @Test
    public void enforces15DpMonochromeThinRingInWearOsAmbientDozeStates() throws Exception {
        assertTrue(WatchCircularRingSpec.isAmbientDisplayState(Display.STATE_DOZE));
        assertTrue(WatchCircularRingSpec.isAmbientDisplayState(Display.STATE_DOZE_SUSPEND));
        assertTrue(WatchCircularRingSpec.isAmbientDisplayState(Display.STATE_OFF));
        assertFalse(WatchCircularRingSpec.isAmbientDisplayState(Display.STATE_ON));

        JSONObject dial = new JSONObject()
                .put("ring", "arc_270")
                .put("ringCh", "ev")
                .put("ringPct", 64)
                .put("ringState", "normal");
        WatchCircularRingSpec.Spec spec = WatchCircularRingSpec.resolve(true, dial, null, false, null);

        WatchCircularRingSpec.RingColors aodColors = WatchCircularRingSpec.resolveColors(
                spec, false, true, 2.0f, 466);
        assertEquals(3.0f, aodColors.strokeWidthPx(), 0.01f);
        assertFalse("AOD mode must hide solid glowing beads and text badges", aodColors.showGlowAndBadge());
        assertEquals(0xB8C8D8E6, aodColors.primaryColor());
        assertEquals(0x20FFFFFF, aodColors.trackColor());
    }

    @Test
    public void enforcesTouchPassthroughAndLiftedRoundCarMarginsWhenRingEnabled() throws Exception {
        String ringViewSrc = readWatchMainJava("WatchCircularRingView.java");
        assertTrue("WatchCircularRingView must disable clickable flag",
                ringViewSrc.contains("setClickable(false);"));
        assertTrue("WatchCircularRingView must override onTouchEvent returning false so pager swipes & single-page taps pass through",
                ringViewSrc.contains("public boolean onTouchEvent(MotionEvent event)")
                        && ringViewSrc.contains("return false;"));

        String dashboardSrc = readWatchMainJava("WatchDashboardViews.java");
        assertTrue("Round carImageView must lift bottom clearance above motion status label when outer ring is enabled",
                dashboardSrc.contains("r(outerRingSpec.enabled() ? 10 : 4)"));
    }

    private static String readWatchMainJava(String fileName) throws IOException {
        File[] candidates = new File[]{
                new File("src/main/java/com/otrong/carcontrol/watch/" + fileName),
                new File("watch/src/main/java/com/otrong/carcontrol/watch/" + fileName),
                new File("android/watch/src/main/java/com/otrong/carcontrol/watch/" + fileName)
        };
        for (File f : candidates) {
            if (f.isFile()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                try (FileInputStream in = new FileInputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        throw new IOException("Unable to locate " + fileName);
    }
}
