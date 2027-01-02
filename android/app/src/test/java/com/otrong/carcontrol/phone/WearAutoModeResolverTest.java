package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearAutoModeResolverTest {

    private static WearAutoModeResolver.Peer peer(
            String addr,
            String name,
            boolean bonded,
            boolean connected) {
        return new WearAutoModeResolver.Peer(
                addr,
                name,
                bonded,
                connected,
                WearDeviceClassifier.classify(name));
    }

    @Test
    public void huaweiRemainsSelectableAndUsesItsOwnChannelAfterMigration() {
        WearDeviceMode[] modes = WearAutoModeResolver.policyChoiceModes();
        String[] labels = WearAutoModeResolver.policyChoiceLabels();
        assertEquals(modes.length, labels.length);
        assertEquals(WearDeviceMode.AUTO, modes[0]);
        assertEquals(EnumSet.allOf(WearDeviceMode.class), EnumSet.copyOf(Arrays.asList(modes)));
        int index = Arrays.asList(modes).indexOf(WearDeviceMode.HUAWEI);
        assertEquals(WearDeviceMode.HUAWEI.choiceLabel, labels[index]);
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("", modes[index].id));
        ModuleRegistry.Wear channel = ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
        assertEquals(channel, WearAutoModeResolver.transportForConcreteMode(modes[index]));
        assertEquals(modes[index], WearAutoModeResolver.modeForTransport(channel));
        assertEquals(channel, WearConnectionReview.Signal.waiting(modes[index],
                XiaomiNodeDiscovery.Result.INACTIVE, Collections.<String>emptySet(), "").channel());
    }

    @Test
    public void autoDetectsPairedHuaweiWatchGt7IntoHuaweiChannelWithoutFalseUnsupportedNotice() {
        assertTrue(WearDeviceMode.HUAWEI.choiceLabel.contains("GT 3–7"));

        WearAutoModeResolver.Resolution gt7Paired = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        Collections.<ModuleRegistry.Wear>emptySet(),
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        "",
                        false,
                        Collections.singletonList(peer("C0:11:22:33:44:55", "HUAWEI WATCH GT 7-E64", true, false)),
                        false,
                        false,
                        false,
                        false,
                        true,
                        false,
                        ""));
        assertEquals(WearDeviceMode.HUAWEI, gt7Paired.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L3_BLUETOOTH_HARDWARE, gt7Paired.confidenceLevel());
        assertEquals("HUAWEI WATCH GT 7-E64", gt7Paired.matchedDeviceLabel());
        assertNull(gt7Paired.unsupportedOnlyPeer());
        assertTrue(gt7Paired.effectiveTarget().runsHuawei());
        String cardSummary = WearableCardModel.modeCardSummary(gt7Paired, gt7Paired.effectiveTarget());
        assertTrue(cardSummary.contains("已匹配 HUAWEI WATCH GT 7-E64"));
        assertFalse(cardSummary.contains("未开放第三方车控应用"));
        assertEquals("自动识别 · 华为运动手表（GT / FIT）（点击可手动锁定）",
                WearableCardModel.modeButtonLabel(gt7Paired, gt7Paired.effectiveTarget()));
        assertTrue(WearDeviceMode.HUAWEI.choiceLabel.contains("WATCH 5"));

        WearAutoModeResolver.Resolution watch5Paired = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        Collections.<ModuleRegistry.Wear>emptySet(),
                        false, false, false, null, Long.MAX_VALUE, null, "",
                        false, "", false, "", "", false,
                        Collections.singletonList(peer("C1:11:22:33:44:55", "HUAWEI WATCH 5-A3F", true, true)),
                        false, false, false, false, true, false, ""));
        assertEquals(WearDeviceMode.HUAWEI, watch5Paired.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L3_BLUETOOTH_HARDWARE, watch5Paired.confidenceLevel());
        assertEquals("HUAWEI WATCH 5-A3F", watch5Paired.matchedDeviceLabel());
        assertNull(watch5Paired.unsupportedOnlyPeer());

        // L1 live Wear Engine session & L4 third-party ROM Huawei Health fallback (while Huawei/Honor ROM preinstall stays standby)
        WearAutoModeResolver.Resolution liveHuawei = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        EnumSet.of(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE),
                        false, false, false, null, Long.MAX_VALUE, null, "",
                        false, "", false, "", "HUAWEI WATCH GT 7-E64", false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        false, false, false, false, true, false, ""));
        assertEquals(WearDeviceMode.HUAWEI, liveHuawei.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L1_ACTIVE_SESSION, liveHuawei.confidenceLevel());
        assertEquals("HUAWEI WATCH GT 7-E64", liveHuawei.matchedDeviceLabel());

        WearAutoModeResolver.Resolution thirdPartyHuaweiHealthOnly = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        Collections.<ModuleRegistry.Wear>emptySet(),
                        false, false, false, null, Long.MAX_VALUE, null, "",
                        false, "", false, "", "", false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        false, false, false, false, true, false, ""));
        assertEquals(WearDeviceMode.HUAWEI, thirdPartyHuaweiHealthOnly.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L4_COMPANION_ECOSYSTEM, thirdPartyHuaweiHealthOnly.confidenceLevel());

        WearAutoModeResolver.Resolution huaweiRomPreinstallNoWatch = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        Collections.<ModuleRegistry.Wear>emptySet(),
                        false, false, false, null, Long.MAX_VALUE, null, "",
                        false, "", false, "", "", false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        false, false, false, false, true, true, ""));
        assertEquals(WearDeviceMode.AUTO, huaweiRomPreinstallNoWatch.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L5_DEFAULT_STANDBY, huaweiRomPreinstallNoWatch.confidenceLevel());
    }

    @Test
    public void migratesLegacyPreferencesLosslesslyBetweenAutoDetectAndManualLocked() {
        assertEquals(WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                WearAutoModeResolver.resolvePolicy("", ""));
        assertEquals(WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                WearAutoModeResolver.resolvePolicy("", "auto"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("", "vela"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("", "android_watch"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("", "blueos"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("", "zepp"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                WearAutoModeResolver.resolvePolicy("auto", "vela"));
        assertEquals(WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                WearAutoModeResolver.resolvePolicy("manual", "blueos"));
    }

    @Test
    public void evaluatesFiveLevelWaterfallAcrossSessionsReceiptsBluetoothAndCompanionApps() {
        Set<ModuleRegistry.Wear> noLive = Collections.<ModuleRegistry.Wear>emptySet();

        // L3a: Single paired/connected vivo WATCH 6 -> BLUEOS + zero-tap BlueOS auto-bind
        WearAutoModeResolver.Resolution blueAuto = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("C4:12:34:56:CD:03", "vivo WATCH 6 C5F", true, false)),
                        true,
                        true,
                        true,
                        false,
                        ""));
        assertEquals(WearDeviceMode.BLUEOS, blueAuto.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L3_BLUETOOTH_HARDWARE, blueAuto.confidenceLevel());
        assertNotNull(blueAuto.blueOsAutoBind());
        assertEquals("C4:12:34:56:CD:03", blueAuto.blueOsAutoBind().address());
        assertEquals("vivo WATCH 6 C5F", blueAuto.blueOsAutoBind().name());

        // L2: Fresh installer flash receipt for Android Watch overrides older history immediately
        WearAutoModeResolver.Resolution freshFlash = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        WearDeviceMode.XIAOMI_VELA,
                        noLive,
                        false,
                        false,
                        false,
                        ModuleRegistry.Wear.VELA,
                        3_600_000L,
                        ModuleRegistry.Wear.SPP,
                        "OPPO Watch 4 Pro",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        true,
                        false,
                        false,
                        false,
                        ""));
        assertEquals(WearDeviceMode.ANDROID_WATCH, freshFlash.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L2_INSTALLER_RECEIPT, freshFlash.confidenceLevel());
        assertEquals("OPPO Watch 4 Pro", freshFlash.matchedDeviceLabel());

        // L1d vs L3b: Recent pure-BLE Mi Band handshake (within 7d) beats a disconnected drawer Android watch,
        //             whereas actively wearing/connecting the Android watch immediately switches to ANDROID_WATCH!
        WearAutoModeResolver.Resolution bandBeatsDrawerWatch = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        WearDeviceMode.XIAOMI_VELA,
                        noLive,
                        false,
                        false,
                        false,
                        ModuleRegistry.Wear.VELA,
                        12L * 3600L * 1000L,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("11:22:33:44:55:66", "Galaxy Watch6", true, false)),
                        true,
                        false,
                        false,
                        false,
                        ""));
        assertEquals(WearDeviceMode.XIAOMI_VELA, bandBeatsDrawerWatch.effectiveTarget());

        WearAutoModeResolver.Resolution connectedWatchWins = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        WearDeviceMode.XIAOMI_VELA,
                        noLive,
                        false,
                        false,
                        false,
                        ModuleRegistry.Wear.VELA,
                        12L * 3600L * 1000L,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("11:22:33:44:55:66", "Galaxy Watch6", true, true)),
                        true,
                        false,
                        false,
                        false,
                        ""));
        assertEquals(WearDeviceMode.ANDROID_WATCH, connectedWatchWins.effectiveTarget());

        // L4: Pure-BLE hidden Mi Band (0 bonded BT peers + Mi Fitness installed) -> XIAOMI_VELA
        WearAutoModeResolver.Resolution hiddenBleBand = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        true,
                        true,
                        true, // vivo OriginOS preinstalled vivo Health is ignored -> Mi Fitness is unique!
                        false,
                        ""));
        assertEquals(WearDeviceMode.XIAOMI_VELA, hiddenBleBand.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L4_COMPANION_ECOSYSTEM, hiddenBleBand.confidenceLevel());

        // L4 guard: vivo OriginOS host with ONLY preinstalled com.vivo.health and 0 paired watches
        //           must NOT false-positive into BLUEOS!
        WearAutoModeResolver.Resolution vivoPhoneNoWatch = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        false,
                        true,
                        true,
                        false,
                        ""));
        assertEquals(WearDeviceMode.AUTO, vivoPhoneNoWatch.effectiveTarget());
        assertEquals(WearAutoModeResolver.ConfidenceLevel.L5_DEFAULT_STANDBY, vivoPhoneNoWatch.confidenceLevel());

        // L4 Zepp-only host projects to ZEPP_OS so top-level pairing CTA surfaces without manual mode switch
        WearAutoModeResolver.Resolution zeppOnlyHost = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.<WearAutoModeResolver.Peer>emptyList(),
                        false,
                        false,
                        false,
                        true,
                        ""));
        assertEquals(WearDeviceMode.ZEPP_OS, zeppOnlyHost.effectiveTarget());
    }

    @Test
    public void handlesMultiEcosystemStabilityUnsupportedOnlyNoticeAndManualLockSuggestion() {
        Set<ModuleRegistry.Wear> noLive = Collections.<ModuleRegistry.Wear>emptySet();

        // L3d: Multi-ecosystem simultaneous connection sticks to previousAutoTarget (zero background ping-pong)
        WearAutoModeResolver.Resolution dualConnected = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        WearDeviceMode.BLUEOS,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        true,
                        "vivo WATCH 6",
                        false,
                        "",
                        false,
                        Arrays.asList(
                                peer("AA:BB:CC:DD:EE:01", "OPPO Watch X2", true, true),
                                peer("AA:BB:CC:DD:EE:02", "vivo WATCH 6", true, true)),
                        false,
                        false,
                        false,
                        false,
                        ""));
        assertEquals(WearDeviceMode.BLUEOS, dualConnected.effectiveTarget());
        assertTrue(dualConnected.hasMultiEcosystemAmbiguity());
        assertEquals(2, dualConnected.ambiguousModes().size());

        // Unsupported-only closed-RTOS peer exposes friendly notice
        WearAutoModeResolver.Resolution unsupportedOnly = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.AUTO,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("AA:11:22:33:44:55", "HUAWEI WATCH GT 2-8AB", true, true)),
                        true,
                        false,
                        false,
                        false,
                        ""));
        assertNotNull(unsupportedOnly.unsupportedOnlyPeer());
        assertTrue(WearableCardModel.formatUnsupportedPeerNotice(unsupportedOnly.unsupportedOnlyPeer())
                .contains("HUAWEI WATCH GT 2-8AB"));

        // MANUAL_LOCKED emits dismissible suggestion when locked mode is offline and another watch connects
        WearAutoModeResolver.Resolution manualSuggest = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                        WearDeviceMode.XIAOMI_VELA,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("AA:BB:CC:DD:EE:99", "OPPO Watch 4 Pro", true, true)),
                        true,
                        false,
                        false,
                        false,
                        ""));
        assertEquals(WearDeviceMode.XIAOMI_VELA, manualSuggest.effectiveTarget());
        assertNotNull(manualSuggest.switchSuggestion());
        assertEquals(WearDeviceMode.ANDROID_WATCH, manualSuggest.switchSuggestion().suggestedMode());

        // Dismissed suggestion key suppresses repeat banner for the same device
        WearAutoModeResolver.Resolution dismissed = WearAutoModeResolver.evaluate(
                new WearAutoModeResolver.Input(
                        WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED,
                        WearDeviceMode.XIAOMI_VELA,
                        null,
                        noLive,
                        false,
                        false,
                        false,
                        null,
                        Long.MAX_VALUE,
                        null,
                        "",
                        false,
                        "",
                        false,
                        "",
                        false,
                        Collections.singletonList(peer("AA:BB:CC:DD:EE:99", "OPPO Watch 4 Pro", true, true)),
                        true,
                        false,
                        false,
                        false,
                        manualSuggest.switchSuggestion().dismissKey()));
        assertNull(dismissed.switchSuggestion());
    }

    @Test
    public void parsesHelloScreenTokenAndResolvesFourTierDialStudioBezelAccurately() throws Exception {
        String helloJson = "{\"v\":1,\"id\":\"hello_01\",\"type\":\"hello\",\"bandApp\":\"1.1.4\",\"lite\":false,\"screen\":\"square\"}";
        BandMessage decoded = BandMessage.decode(helloJson.getBytes(StandardCharsets.UTF_8));
        assertNotNull(decoded);
        assertEquals("square", decoded.screenForm());

        Map<String, String> backing = new HashMap<String, String>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);
        assertTrue(WearVersionTracker.recordHello(
                store, ModuleRegistry.Wear.SPP, "1.1.4", false, decoded.screenForm(), 10_000L));
        assertEquals("square", WearVersionTracker.resolveRememberedScreenForm(
                store, WearDeviceMode.ANDROID_WATCH, EnumSet.of(ModuleRegistry.Wear.SPP), false, false));

        // Tier 1: Wire-reported screen overrides generic connected device label
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.ANDROID_WATCH,
                        Collections.singletonList("Android Watch · 蓝牙直连"),
                        "square",
                        ""));

        // Tier 2: Connected device hardware fingerprint fixes OPPO Watch 4 Pro (SQUARE) vs Huawei GT / Amazfit GTR (ROUND)
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.ANDROID_WATCH,
                        Collections.singletonList("OPPO Watch 4 Pro · 蓝牙直连")));
        assertEquals(WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.ZEPP_OS,
                        Collections.singletonList("Amazfit GTR 4")));
        assertEquals(WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.ANDROID_WATCH,
                        Collections.singletonList("HUAWEI WATCH GT 4")));

        // Tier 3: Offline fallback uses paired/auto-detected device model hint (e.g. Mi Band 10 -> CAPSULE, vivo WATCH GT -> SQUARE)
        assertEquals(WearDialStudioModel.PreviewFrame.CAPSULE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA,
                        Collections.<String>emptyList(),
                        "",
                        "小米手环 10 NFC"));
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.BLUEOS,
                        Collections.<String>emptyList(),
                        "",
                        "vivo WATCH GT 2"));
    }
}
