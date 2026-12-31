package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WearSessionRegistryTest {
    @Test
    public void tracksWatchHelloWithoutApplyingVelaClassification() {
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
        assertFalse(registry.hasVersionedHello(spp));
        assertEquals(3, registry.trackedSessionCount());
        registry.onDisconnected(spp);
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

        // Regression FB-261225-L2SL: 0.8.0+ Full Vela RPK (e.g. REDMI Watch 6 v0.9.5 lite=false)
        // must NEVER be misclassified as Lite when cold BLE wake exceeds 2s hello timeout and first
        // status omits themeSync, and switching from Lite -> Full on the same session clears Lite.
        WearTransport.Session redmiWatch6 = new WearTransport.Session(ModuleRegistry.Wear.VELA, "2262365049", 13L);
        registry.recordHello(redmiWatch6, "0.9.5", true);
        assertTrue(registry.isLiteSession(redmiWatch6));
        assertFalse(registry.hasExplicitFullHello(redmiWatch6));

        registry.recordHello(redmiWatch6, "0.9.5", false);
        assertFalse(registry.isLiteSession(redmiWatch6));
        assertTrue(registry.hasExplicitFullHello(redmiWatch6));
        WearSessionRegistry.StatusLiteDecision slowHelloFallbackStatus =
                registry.resolveStatusLiteMode(redmiWatch6, false);
        assertFalse(slowHelloFallbackStatus.isLiteSession());
        assertEquals(WearSessionRegistry.LiteTransition.CLEAR_LITE, slowHelloFallbackStatus.transition());
        assertFalse(registry.isLiteSession(redmiWatch6));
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

        // Merely building a reply must not suppress retries after a failed or trimmed send.
        JSONObject skyNight = new JSONObject(skyDay.toString()).put("variant", "night");
        assertNotNull(registry.filterUnchangedBlueOsStateTheme(blueSession, skyNight));
        assertNotNull(registry.filterUnchangedBlueOsStateTheme(blueSession, new JSONObject(skyNight.toString())));
        assertNull(registry.filterUnchangedBlueOsStateTheme(blueSession, skyDay));

        registry.recordBlueOsTheme(blueSession, skyNight);
        assertNull(registry.filterUnchangedBlueOsStateTheme(blueSession, new JSONObject(skyNight.toString())));

        // Fresh hello or disconnect clears session cache so reconnecting watch always receives initial theme
        registry.onDisconnected(blueSession);
        assertNotNull(registry.filterUnchangedBlueOsStateTheme(blueSession, skyNight));
    }

    @Test
    public void expiresVelaActiveSessionAfter45SecondsToRestoreLazyWidgetParsingWhileKeepingConfirmedHistory() {
        assertEquals(45_000L, WearSessionRegistry.VELA_ACTIVE_SESSION_WINDOW_MS);
        assertEquals(45_000L, WearLink.VELA_ACTIVE_SESSION_WINDOW_MS);

        AtomicReference<WearLink> linkRef = new AtomicReference<>();
        WearLink link = new WearLink(
                null, null, null,
                (session, payload) -> linkRef.get().confirm(session),
                ignored -> {},
                () -> {},
                (title, detail, warning) -> {});
        linkRef.set(link);

        assertFalse(link.hasConfirmedSessions());
        assertFalse(link.hasActiveWearSessions(10_000L));

        // 1. User opens Vela app on Xiaomi band at t = 10_000ms -> immediate widget parse enabled
        link.deliverInbound(ModuleRegistry.Wear.VELA, "vela-node-1",
                "{\"id\":\"1\",\"type\":\"hello\"}".getBytes(StandardCharsets.UTF_8), 10_000L);
        assertTrue(link.hasConfirmedSessions());
        assertEquals(Set.of(ModuleRegistry.Wear.VELA), link.confirmedTransports());
        assertTrue(link.hasActiveWearSessions(10_000L));
        assertTrue(link.hasActiveWearSessions(55_000L));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(
                false, false, false, link.hasActiveWearSessions(55_000L), false, false));

        // 2. Band exits via $app.exit() without XiaomiLink onDisconnect: after 45s window (t = 55_001ms),
        //    hasActiveWearSessions drops to false so background RemoteViews updates hibernate lazily,
        //    while confirmedSessions / confirmedTransports remain intact for version & discovery UI.
        assertFalse(link.hasActiveWearSessions(55_001L));
        assertFalse(ControlPolicy.shouldParseWidgetImmediately(
                false, false, false, link.hasActiveWearSessions(55_001L), false, false));
        assertTrue(link.hasConfirmedSessions());
        assertEquals(Set.of(ModuleRegistry.Wear.VELA), link.confirmedTransports());

        // 3. Reopening the Vela band app at t = 120_000ms immediately reactivates the session
        link.deliverInbound(ModuleRegistry.Wear.VELA, "vela-node-1",
                "{\"id\":\"2\",\"type\":\"status\"}".getBytes(StandardCharsets.UTF_8), 120_000L);
        assertTrue(link.hasActiveWearSessions(120_000L));
        assertTrue(link.hasActiveWearSessions(165_000L));
        assertFalse(link.hasActiveWearSessions(165_001L));

        // 4. Connection-lifecycle transports (SPP / BLUEOS_BLE / ZEPP_LOOPBACK) remain active while confirmed
        WearTransport.Session blueOsSession = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blueos:AA:BB", 99L);
        link.attachSession(blueOsSession, null);
        link.confirm(blueOsSession);
        assertTrue(link.hasActiveWearSessions(3_600_000L));
    }
}
