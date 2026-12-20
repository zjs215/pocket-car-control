package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public final class NetworkSuppressionGateTest {
    @Test public void choicesPinCurrentKeepOfflineAndDeduplicateInSignalOrder() {
        assertEquals(List.of("Home", "Office", "Cafe", "Guest"),
                NetworkSuppressionGate.choices("Home", List.of("Office", "Home"),
                        List.of("Cafe", "Home", "Cafe", "<unknown ssid>", "", "Guest")));
        assertEquals(List.of("Office"), NetworkSuppressionGate.choices("", List.of("Office"), List.of()));
        assertTrue(NetworkSuppressionGate.choices("", List.of(), List.of()).isEmpty());
    }

    @Test public void normalizeSsidStripsQuotesAndRejectsUnknownTokens() {
        assertEquals("Home-5G", NetworkSuppressionGate.normalizeSsid("\"Home-5G\""));
        assertEquals("Office WiFi", NetworkSuppressionGate.normalizeSsid("  Office WiFi  "));
        assertEquals("", NetworkSuppressionGate.normalizeSsid(null));
        assertEquals("", NetworkSuppressionGate.normalizeSsid("   "));
        assertEquals("", NetworkSuppressionGate.normalizeSsid("\"<unknown ssid>\""));
        assertEquals("", NetworkSuppressionGate.normalizeSsid("<unknown ssid>"));
        assertEquals("", NetworkSuppressionGate.normalizeSsid("0x"));
    }

    @Test public void encodeAndParseNetworksDeduplicatesAndPreservesOrder() {
        String encoded = NetworkSuppressionGate.encodeNetworks(List.of(
                "\"Home-5G\"", "Office", "Home-5G", "<unknown ssid>", "  "));
        assertEquals(List.of("Home-5G", "Office"), NetworkSuppressionGate.parseNetworks(encoded));
        assertEquals(List.of("Alpha", "Beta"), NetworkSuppressionGate.parseNetworks("Alpha\n\"Beta\"\nAlpha"));
        assertEquals(List.of(), NetworkSuppressionGate.parseNetworks(""));
    }

    @Test public void blocksAutomationOnlyWhenEnabledAndConnectedToHealthyConfiguredSsid() {
        var gate = new NetworkSuppressionGate();
        List<String> configured = List.of("Home-5G", "Office");

        assertTrue(gate.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -62, true)));
        assertTrue(gate.blocksAutomation(true, configured));
        assertFalse(gate.blocksAutomation(false, configured));
        assertFalse(gate.blocksAutomation(true, List.of()));

        // Weak Wi-Fi in underground garage (< -75 dBm) must stop suppressing auto unlock/lock.
        assertTrue(gate.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -76, true)));
        assertFalse(gate.blocksAutomation(true, configured));

        // Unvalidated Wi-Fi without working internet must stop suppressing auto unlock/lock.
        assertTrue(gate.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -60, false)));
        assertFalse(gate.blocksAutomation(true, configured));

        // Threshold -75 dBm itself with validated internet remains suppressed.
        assertTrue(gate.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -75, true)));
        assertTrue(gate.blocksAutomation(true, configured));

        assertTrue(gate.updateSsid("\"Cafe-Guest\""));
        assertFalse(gate.blocksAutomation(true, configured));

        assertTrue(gate.updateSsid("<unknown ssid>"));
        assertEquals("", gate.connectedSsid());
        assertFalse(gate.blocksAutomation(true, configured));
    }

    @Test public void statusSummaryReflectsToggleHealthAndCurrentConnection() {
        assertEquals("当前：已关闭",
                NetworkSuppressionGate.statusSummary(false, List.of("Home-5G"), "Home-5G"));
        assertEquals("当前：已开启 · 暂未指定网络",
                NetworkSuppressionGate.statusSummary(true, List.of(), "Home-5G"));
        assertEquals("当前：已连接「Home-5G」· 已抑制自动解闭锁",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"), "\"Home-5G\""));
        assertEquals("当前：已连「Home-5G」但无有效网络 · 未抑制",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"),
                        new NetworkSuppressionGate.WifiSnapshot("Home-5G", -65, false)));
        assertEquals("当前：已连「Home-5G」但信号弱（-80 dBm）· 未抑制",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"),
                        new NetworkSuppressionGate.WifiSnapshot("Home-5G", -80, true)));
        assertEquals("当前：已开启（2 个网络 · 当前为「Cafe」）",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G", "Office"), "Cafe"));
        assertEquals("当前：已开启（1 个网络 · 未连接 Wi-Fi）",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"), ""));
        assertEquals("当前：已连「Home-5G」但信号弱（-72 dBm）· 未抑制",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"),
                        new NetworkSuppressionGate.WifiSnapshot("Home-5G", -72, true), -70));
    }

    @Test public void customRssiThresholdControlsSuppressionBoundaryAndClampsBounds() {
        assertEquals(-85, NetworkSuppressionGate.clampThresholdDbm(-95));
        assertEquals(-65, NetworkSuppressionGate.clampThresholdDbm(-50));
        assertEquals(-72, NetworkSuppressionGate.clampThresholdDbm(-72));

        var gate = new NetworkSuppressionGate();
        List<String> configured = List.of("Home-5G");
        assertTrue(gate.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home-5G", -78, true)));
        assertFalse(gate.blocksAutomation(true, configured, -75));
        assertTrue(gate.blocksAutomation(true, configured, -80));
    }

    @Test public void suppressesSmallStrongWifiJitterWhilePreservingImmediateDecisionBandUpdates() {
        var strongA = new NetworkSuppressionGate.WifiSnapshot("Home-5G", -46, true);
        var strongB = new NetworkSuppressionGate.WifiSnapshot("Home-5G", -48, true);
        var strongSwing = new NetworkSuppressionGate.WifiSnapshot("Home-5G", -52, true);
        assertFalse(NetworkSuppressionGate.shouldNotifyChange(strongA, strongB));
        assertTrue(NetworkSuppressionGate.shouldNotifyChange(strongA, strongSwing));

        // Entering or moving inside the [-86, -54] dBm decision band notifies on every 1 dBm step.
        var edge = new NetworkSuppressionGate.WifiSnapshot("Home-5G", -54, true);
        var edgeDrop = new NetworkSuppressionGate.WifiSnapshot("Home-5G", -55, true);
        assertTrue(NetworkSuppressionGate.shouldNotifyChange(strongB, edge));
        assertTrue(NetworkSuppressionGate.shouldNotifyChange(edge, edgeDrop));

        // SSID or validation state changes always notify immediately.
        assertTrue(NetworkSuppressionGate.shouldNotifyChange(strongA,
                new NetworkSuppressionGate.WifiSnapshot("Home-5G", -46, false)));
        assertTrue(NetworkSuppressionGate.shouldNotifyChange(strongA,
                new NetworkSuppressionGate.WifiSnapshot("Office", -46, true)));
    }
}
