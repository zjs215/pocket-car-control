package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WearSessionRegistryTest {
    @Test
    public void recordsVelaHelloClassificationAndIgnoresOtherTransports() {
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session lite = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-1", 1L);
        WearTransport.Session full = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-2", 2L);
        WearTransport.Session spp = new WearTransport.Session(ModuleRegistry.Wear.SPP, "watch-1", 3L);

        registry.recordHello(lite, "0.7.8", true);
        registry.recordHello(full, "0.7.8", false);
        registry.recordHello(spp, "0.7.8", true);

        assertTrue(registry.isLiteSession(lite));
        assertFalse(registry.hasVersionedHello(lite));
        assertFalse(registry.isLiteSession(full));
        assertTrue(registry.hasVersionedHello(full));
        assertFalse(registry.isLiteSession(spp));
        assertEquals(2, registry.trackedSessionCount());
    }

    @Test
    public void resolvesStatusLiteTransitionsAndClearing() {
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session versionedNoSync = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-a", 10L);
        registry.recordHello(versionedNoSync, "0.7.8", false);

        WearSessionRegistry.StatusLiteDecision first = registry.resolveStatusLiteMode(versionedNoSync, false);
        assertTrue(first.isLiteSession());
        assertEquals(WearSessionRegistry.LiteTransition.MARK_LITE, first.transition());
        assertTrue(registry.isLiteSession(versionedNoSync));

        WearTransport.Session fullSync = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-b", 11L);
        WearSessionRegistry.StatusLiteDecision clear = registry.resolveStatusLiteMode(fullSync, true);
        assertFalse(clear.isLiteSession());
        assertEquals(WearSessionRegistry.LiteTransition.CLEAR_LITE, clear.transition());

        WearTransport.Session unknown = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band-c", 12L);
        WearSessionRegistry.StatusLiteDecision none = registry.resolveStatusLiteMode(unknown, false);
        assertFalse(none.isLiteSession());
        assertEquals(WearSessionRegistry.LiteTransition.NONE, none.transition());
    }

    @Test
    public void isolatesThemeDayPerSessionAndCleansUpOnDisconnect() {
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session s1 = new WearTransport.Session(ModuleRegistry.Wear.VELA, "n1", 1L);
        WearTransport.Session s2 = new WearTransport.Session(ModuleRegistry.Wear.SPP, "n2", 2L);

        registry.recordThemeDay(s1, Boolean.TRUE);
        registry.recordThemeDay(s2, Boolean.FALSE);
        registry.recordThemeDay(s1, null);

        assertEquals(Boolean.TRUE, registry.themeDayFor(s1));
        assertEquals(Boolean.FALSE, registry.themeDayFor(s2));

        registry.onDisconnected(s1);
        assertNull(registry.themeDayFor(s1));
        assertEquals(Boolean.FALSE, registry.themeDayFor(s2));

        registry.clear();
        assertNull(registry.themeDayFor(s2));
        assertEquals(0, registry.trackedSessionCount());
    }

    @Test
    public void exposesDeclaredCapabilitiesPerTransport() {
        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.VELA, WearTransport.Capability.VELA_AUTHORIZE));
        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.VELA, WearTransport.Capability.THEME_SYNC));
        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.VELA, WearTransport.Capability.BAND_DISPLAY));

        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.SPP, WearTransport.Capability.THEME_SYNC));
        assertFalse(WearLink.supportsCapability(ModuleRegistry.Wear.SPP, WearTransport.Capability.BAND_DISPLAY));

        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.BLUEOS_BLE, WearTransport.Capability.BLUEOS_TARGET_BINDING));
        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.BLUEOS_BLE, WearTransport.Capability.COMPACT_CONFIRM_ACK));

        assertTrue(WearLink.supportsCapability(ModuleRegistry.Wear.ZEPP_LOOPBACK, WearTransport.Capability.ZEPP_PAIRING));
        assertFalse(WearLink.supportsCapability(ModuleRegistry.Wear.ZEPP_LOOPBACK, WearTransport.Capability.COMPACT_CONFIRM_ACK));
    }

    @Test
    public void recordsAndClearsBlueOsLiteSessionClassification() {
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session blueLite = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "vivo-1", 21L);

        registry.recordHello(blueLite, "0.7.6", true);
        assertTrue(registry.isLiteSession(blueLite));
        assertEquals(1, registry.trackedSessionCount());

        // Switching the same watch back to Standard BlueOS RPK clears Lite immediately on hello
        registry.recordHello(blueLite, "0.7.6", false);
        assertFalse(registry.isLiteSession(blueLite));
        assertEquals(0, registry.trackedSessionCount());
    }

    @Test
    public void deduplicatesUnchangedBlueOsStateThemePerSessionUntilThemeChangesOrReconnects() throws Exception {
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session blueSession = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blueos:FC:5F", 31L);
        JSONObject skyDay = new JSONObject()
                .put("themeId", "sky")
                .put("mode", "fixed")
                .put("variant", "day")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080);

        // Delivered during hello-reply -> omitted on routine status replies while unchanged
        registry.recordBlueOsTheme(blueSession, skyDay);
        assertNull(registry.filterUnchangedBlueOsStateTheme(blueSession, new JSONObject(skyDay.toString())));

        // Variant or theme change is delivered once and then deduplicated again
        JSONObject skyNight = new JSONObject(skyDay.toString()).put("variant", "night");
        assertNotNull(registry.filterUnchangedBlueOsStateTheme(blueSession, skyNight));
        assertNull(registry.filterUnchangedBlueOsStateTheme(blueSession, new JSONObject(skyNight.toString())));

        // Fresh hello or disconnect clears session cache so reconnecting watch always receives initial theme
        registry.onDisconnected(blueSession);
        assertNotNull(registry.filterUnchangedBlueOsStateTheme(blueSession, skyNight));
    }
}
