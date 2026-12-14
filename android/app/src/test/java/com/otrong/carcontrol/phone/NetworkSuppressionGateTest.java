package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public final class NetworkSuppressionGateTest {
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

    @Test public void blocksAutomationOnlyWhenEnabledAndConnectedToConfiguredSsid() {
        var gate = new NetworkSuppressionGate();
        List<String> configured = List.of("Home-5G", "Office");

        assertTrue(gate.updateSsid("\"Home-5G\""));
        assertTrue(gate.blocksAutomation(true, configured));
        assertFalse(gate.blocksAutomation(false, configured));
        assertFalse(gate.blocksAutomation(true, List.of()));

        assertFalse(gate.updateSsid("Home-5G"));
        assertTrue(gate.updateSsid("\"Cafe-Guest\""));
        assertFalse(gate.blocksAutomation(true, configured));

        assertTrue(gate.updateSsid("<unknown ssid>"));
        assertEquals("", gate.connectedSsid());
        assertFalse(gate.blocksAutomation(true, configured));
    }

    @Test public void statusSummaryReflectsToggleAndCurrentConnection() {
        assertEquals("当前：已关闭",
                NetworkSuppressionGate.statusSummary(false, List.of("Home-5G"), "Home-5G"));
        assertEquals("当前：已开启 · 暂未指定网络",
                NetworkSuppressionGate.statusSummary(true, List.of(), "Home-5G"));
        assertEquals("当前：已连接「Home-5G」· 已抑制自动解闭锁",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"), "\"Home-5G\""));
        assertEquals("当前：已开启（2 个网络 · 当前为「Cafe」）",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G", "Office"), "Cafe"));
        assertEquals("当前：已开启（1 个网络 · 未连接 Wi-Fi）",
                NetworkSuppressionGate.statusSummary(true, List.of("Home-5G"), ""));
    }
}
