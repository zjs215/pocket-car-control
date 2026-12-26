package com.otrong.carcontrol.phone;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.Test;
import static com.otrong.carcontrol.phone.LedgerChargeSessionTracker.*;
import static org.junit.Assert.*;

public class LedgerSessionIsolationTest {
    private static final long T = 1_800_000_000_000L, H = 3_600_000L;

    private static VehicleStatus reading(int percent, long at, String motion) {
        return new VehicleStatus(null, null, null, percent, null, motion, at, "");
    }

    private static VehicleSessionState observe(VehicleSessionState previous, int percent, long at, String motion) {
        return evaluateObservation(previous, reading(percent, at, motion), false, at);
    }

    @Test public void capacitiesNeverLeakEvenWhenLegacyGlobalSettingsExist() {
        var a = new LedgerPricing.Config(LedgerPricing.FuelGrade.GASOLINE_92, Map.of(),
                BigDecimal.ONE, null, new BigDecimal("80"), new BigDecimal("40"));
        var prefs = LedgerPricing.toStringMap(a, "");
        prefs.putAll(LedgerPricing.toStringMap(a, "a"));
        var unconfigured = LedgerPricing.fromMap(prefs, "b");
        assertNull(unconfigured.batteryCapacityKwh());
        assertNull(unconfigured.fuelTankCapacityLiters());
        assertNotNull(unconfigured.peakElecPrice());
        prefs.putAll(LedgerPricing.toStringMap(new LedgerPricing.Config(a.activeFuelGrade(), Map.of(),
                BigDecimal.ONE, null, new BigDecimal("50"), null), "b"));
        assertEquals(80, LedgerPricing.fromMap(prefs, "a").batteryCapacityKwh().intValueExact());
        var b = LedgerPricing.fromMap(prefs, "b");
        assertEquals(30, LedgerPricing.computeQuantityFromPercent("20", "80", b.batteryCapacityKwh(),
                "电池度数").quantity().intValueExact());
    }

    @Test public void twoTripsProduceSeparateSuggestionsAndOldSaveCannotConsumeNewTrip() {
        var state = observe(null, 20, T, "充电中");
        state = observe(state, 80, T + H, "已拔枪");
        state = observe(state, 40, T + 3 * H, "行驶中");
        state = observe(state, 40, T + 4 * H, "充电中");
        state = observe(state, 60, T + 5 * H, "已拔枪");
        var result = resolvePrefill(state, reading(90, T + H, "充电中"), T + 5 * H, null);
        assertEquals(40, result.startPercent());
        assertEquals(Integer.valueOf(60), result.endPercent());
        assertFalse(matchesSuggestion(state.session(), T));
        assertTrue(matchesSuggestion(state.session(), T + 4 * H));
    }

    @Test public void explicitDisconnectSurvivesReloadWhileCarouselGapCanResume() {
        var initial = observe(null, 20, T, "充电中");
        var gap = observe(initial, 45, T + 1000, "驻车");
        assertEquals(T, observe(gap, 46, T + 60000, "充电中").session().pluggedAtMs());
        var unplug = decodeState(encodeState(observe(initial, 45, T + 1000, "已拔枪")));
        assertEquals(T + 60000, observe(unplug, 46, T + 60000, "充电中").session().pluggedAtMs());
    }

    @Test public void delayedAndOutOfOrderSamplesDoNotRenewSuggestions() {
        var old = reading(20, T, "充电中");
        assertNull(evaluateObservation(null, old, true, T + 72 * H).session());
        var state = evaluateObservation(null, old, true, T + H);
        assertEquals(T, state.session().pluggedAtMs());
        assertSame(state, evaluateObservation(state, reading(98, T - 1, "已拔枪"), false, T + H));
        assertSame(state, evaluateObservation(state, reading(98, T + H, "已拔枪"), false, T));
        assertNull(resolvePrefill(state, null, T + 49 * H, null));
    }
}
