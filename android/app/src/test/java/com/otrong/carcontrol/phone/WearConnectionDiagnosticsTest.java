package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothClass;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearConnectionDiagnosticsTest {

    @Test
    public void classifiesXiaomiVelaWearOsClosedRtosOtherEcosystemsAndFiltersAudioOrCarPeers() {
        // Supported SPP V1 Vela models (Band 8 Pro / Watch H1)
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_SPP_V1,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Smart Band 8 Pro 3A1C", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_SPP_V1,
                WearConnectionDiagnostics.classifyPeerFamily("小米手环 8 Pro NFC版", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_SPP_V1,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch H1", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_SPP_V1,
                WearConnectionDiagnostics.classifyPeerFamily("lchz.watch.m67", 0, 0));

        // Redmi Watch 4 is explicitly flagged as unsupported due to missing official Mi Fitness XMS nodes
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 4 32DA", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 4 F945", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("红米手表 4", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("lchz.watch.n65", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("M2314W1", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4,
                WearConnectionDiagnostics.classifyPeerFamily("M2315W1", 0, 0));

        // Vela V2 models (must distinguish Watch S5 from Watch 5, and standard/Pro from Active/Lite)
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("REDMI Watch 5 88AB", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("REDMI Watch 6", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S3", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S4 41mm", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S5 46mm", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S4 eSIM 15周年纪念版", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("REDMI Watch 5 eSIM", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("小米手环 9 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("小米手环10 NFC版", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Smart Band 10 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.VELA_V2,
                WearConnectionDiagnostics.classifyPeerFamily("小米手环11 NFC版", 0, 0));

        // Xiaomi Android / Wear OS full-smart watches
        assertEquals(WearConnectionDiagnostics.PeerFamily.XIAOMI_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch 5", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.XIAOMI_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("小米 Watch 5 eSIM", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.XIAOMI_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch 2 Pro", 0, 0));

        // Unsupported closed-RTOS / Active / Lite Xiaomi & Redmi wearables
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Smart Band 8 4F2A", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("小米手环 7 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 3", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 4 Active", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 5 Active", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Redmi Watch 5 Lite", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("REDMI 手环 3", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S1 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("Xiaomi Watch S2_3F4E", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("小米手表 Color 2", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("小米手表 2019", 0, 0));

        // BlueOS, Zepp, Android/Wear OS, and unsupported non-Xiaomi RTOS
        assertEquals(WearConnectionDiagnostics.PeerFamily.BLUEOS_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("vivo WATCH GT 5A2C", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.ZEPP_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("Amazfit Balance", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.OTHER_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("OPPO Watch 4 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.OTHER_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("Galaxy Watch6 (A1B2)", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.OTHER_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("SM-R930", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.OTHER_ANDROID_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH 4 Pro", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.HUAWEI_LITE_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH GT 4-8AB", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.HUAWEI_LITE_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH GT 7-E64", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.HUAWEI_LITE_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH FIT 3-A12", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.HUAWEI_STAGE_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH 5-A3F", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.HUAWEI_STAGE_WATCH,
                WearConnectionDiagnostics.classifyPeerFamily("RTS-AL00", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_OTHER_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("HUAWEI WATCH GT 2-8AB", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_OTHER_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("OPPO Watch Free", 0, 0));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_OTHER_RTOS,
                WearConnectionDiagnostics.classifyPeerFamily("SM-R840", 0, 0));

        // Non-wearable audio & car infotainment devices are excluded
        assertNull(WearConnectionDiagnostics.classifyPeerFamily("Redmi Buds 5 Pro", 0, 0));
        assertNull(WearConnectionDiagnostics.classifyPeerFamily("AirPods Pro", 0, 0));
        assertNull(WearConnectionDiagnostics.classifyPeerFamily("LYNK&CO Vehicle", 0, 0));
        assertNull(WearConnectionDiagnostics.classifyPeerFamily(
                "My Car", BluetoothClass.Device.Major.AUDIO_VIDEO, BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO));
        assertEquals(WearConnectionDiagnostics.PeerFamily.UNKNOWN_WEARABLE,
                WearConnectionDiagnostics.classifyPeerFamily("Custom Wrist", BluetoothClass.Device.Major.WEARABLE, 0));
    }

    @Test
    public void suggestTheXiaomiChannelForKnownVelaModelsOnly() {
        assertTrue(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("REDMI Watch 5"));
        assertTrue(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("小米手环 8 Pro"));
        assertTrue(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("lchz.watch.m67"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("Redmi Watch 4"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("lchz.watch.n65"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("WATCH 4"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("Redmi Watch 4 Active"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs("vivo WATCH GT 2"));
        assertFalse(WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs(""));
    }

    @Test
    public void band8ProSppV1OnlyReportsEmptyNodesAfterAnActualEmptyListAndRedmiWatch4ReportsUnsupported() {
        WearConnectionDiagnostics.ObservedWearablePeer band8ProBleOnly =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "小米手环 8 Pro",
                        "F9:45",
                        true,
                        false,
                        true,
                        "DUAL",
                        WearConnectionDiagnostics.PeerFamily.VELA_SPP_V1);
        WearConnectionDiagnostics.CompanionAppSnapshot miHealthRestricted =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.mi.health",
                        "小米运动健康",
                        true,
                        "3.62.0",
                        36200L,
                        false,
                        true,
                        false);
        WearConnectionDiagnostics.RuntimeSnapshot snap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true,
                        true,
                        Collections.singletonList(band8ProBleOnly),
                        miHealthRestricted,
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.vivo.health", "vivo 运动健康"),
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.huami.watch.hmwatchmanager", "Zepp"),
                        Collections.singletonList("表盘自定义工具"),
                        true,
                        "1.0.1",
                        "小米手环 8 Pro");

        WearConnectionDiagnostics.Diagnosis diag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA,
                true,
                XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接",
                false,
                false,
                snap);

        assertEquals(WearConnectionDiagnostics.Verdict.VELA_XMS_EMPTY_SPP_V1,
                diag.verdict());
        assertTrue(diag.warning());
        assertTrue(diag.hasModalGuidance());
        assertTrue(diag.headline().contains("小米手环 8 Pro"));
        assertTrue(diag.headline().contains("设备列表为空"));
        assertFalse(diag.detail().contains("通道尚未挂载"));
        assertTrue(diag.detail().contains("车控安装助手 / 表盘自定义工具"));
        assertTrue(diag.detail().contains("手动同步"));
        assertTrue(diag.detail().contains("穿戴固件版本"));
        assertEquals("com.mi.health", diag.quickActionPackage());
        assertFalse(diag.quickActionButtonLabel().contains("强行停止"));

        String section = WearConnectionDiagnostics.formatDiagnosticSection(snap, diag);
        assertTrue(section.contains("小米手环 8 Pro(**:**:**:**:F9:45, VELA_SPP_V1, DUAL, bonded=true, acl=false, gatt=true)"));
        assertTrue(section.contains("小米运动健康(com.mi.health v3.62.0, 无限制=false, 启用=true, 强停=false)"));
        assertTrue(section.contains("同机第三方工具=表盘自定义工具"));
        assertTrue(section.contains("待首握刷入=v1.0.1(小米手环 8 Pro)"));
        assertTrue(section.contains("[VELA_XMS_EMPTY_SPP_V1]"));
        WearConnectionDiagnostics.RuntimeSnapshot receiptOnly = new WearConnectionDiagnostics.RuntimeSnapshot(
                true, false, Collections.<WearConnectionDiagnostics.ObservedWearablePeer>emptyList(),
                miHealthRestricted, null, null, Collections.<String>emptyList(),
                true, "1.0.1", "lchz.watch.m67");
        WearConnectionDiagnostics.Diagnosis afterInstall = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA, true,
                XiaomiNodeDiscovery.Result.EMPTY, "等待手环连接", false, false, receiptOnly);
        assertEquals(WearConnectionDiagnostics.Verdict.VELA_XMS_EMPTY_SPP_V1, afterInstall.verdict());
        assertTrue(afterInstall.headline().contains("安装回执"));
        assertFalse(afterInstall.headline().contains("蓝牙已连接"));

        // Redmi Watch 4 reports explicit official XMS node limitation both from Bluetooth peer and legacy receipt
        WearConnectionDiagnostics.ObservedWearablePeer rw4Peer =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "Redmi Watch 4 32DA", "32:DA", true, true, true, "DUAL",
                        WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_REDMI_WATCH_4);
        WearConnectionDiagnostics.RuntimeSnapshot rw4Snap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(rw4Peer), miHealthRestricted,
                        null, null, Collections.<String>emptyList(), false, "", "");
        WearConnectionDiagnostics.Diagnosis rw4Diag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接", false, false, rw4Snap);
        assertEquals(WearConnectionDiagnostics.Verdict.DEVICE_UNSUPPORTED_REDMI_WATCH_4, rw4Diag.verdict());
        assertTrue(rw4Diag.warning());
        assertTrue(rw4Diag.headline().contains("Redmi Watch 4 32DA"));
        assertTrue(rw4Diag.detail().contains("REDMI Watch 5 / 6"));
        assertEquals("", rw4Diag.quickActionPackage());

        WearConnectionDiagnostics.RuntimeSnapshot rw4ReceiptOnly =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, false, Collections.<WearConnectionDiagnostics.ObservedWearablePeer>emptyList(),
                        miHealthRestricted, null, null, Collections.<String>emptyList(),
                        false, "", "REDMI Watch 4");
        WearConnectionDiagnostics.Diagnosis rw4FromReceipt = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.AUTO, true, XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接", false, false, rw4ReceiptOnly);
        assertEquals(WearConnectionDiagnostics.Verdict.DEVICE_UNSUPPORTED_REDMI_WATCH_4, rw4FromReceipt.verdict());

        for (XiaomiNodeDiscovery.Result result : XiaomiNodeDiscovery.Result.values()) {
            if (result == XiaomiNodeDiscovery.Result.EMPTY) continue;
            WearConnectionDiagnostics.Diagnosis actual = WearConnectionDiagnostics.evaluate(
                    WearDeviceMode.XIAOMI_VELA, true, result, "等待手环连接", false, false, snap);
            assertFalse(result.name(), actual.verdict().name().contains("XMS_EMPTY"));
            assertFalse(result.name(), actual.detail().contains("表盘自定义工具"));
        }
        assertTrue(WearConnectionDiagnostics.evaluate(WearDeviceMode.XIAOMI_VELA, true,
                XiaomiNodeDiscovery.Result.BIND_TIMEOUT, "等待小米运动健康连接", false, false, snap)
                .headline().contains("绑定超时"));
        assertTrue(WearConnectionDiagnostics.evaluate(WearDeviceMode.XIAOMI_VELA, true,
                XiaomiNodeDiscovery.Result.QUERY_TIMEOUT, "等待小米运动健康连接", false, false, snap)
                .headline().contains("查询超时"));
        assertEquals(WearConnectionDiagnostics.Verdict.VELA_NODE_VISIBLE_CHECKING,
                WearConnectionDiagnostics.evaluate(WearDeviceMode.AUTO, true,
                        XiaomiNodeDiscovery.Result.VISIBLE, "手环已连接，正在恢复消息监听", false, false, snap).verdict());
        assertEquals(WearConnectionDiagnostics.Verdict.VELA_NODE_VISIBLE_NEEDS_AUTH,
                WearConnectionDiagnostics.evaluate(WearDeviceMode.AUTO, true,
                        XiaomiNodeDiscovery.Result.VISIBLE, "等待手环连接", true, false, snap).verdict());
    }

    @Test
    public void distinguishesBluetoothDisconnectedModelMismatchAndUnsupportedRtosFromEmptyXmsNodes() {
        WearConnectionDiagnostics.CompanionAppSnapshot miHealthOk =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.mi.health", "小米运动健康", true, "3.62.0", 36200L, true, true, false);

        // 1. Paired Vela watch is completely disconnected at OS Bluetooth layer
        WearConnectionDiagnostics.ObservedWearablePeer rw6Disconnected =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "REDMI Watch 6", "12:34", true, false, false, "DUAL",
                        WearConnectionDiagnostics.PeerFamily.VELA_V2);
        WearConnectionDiagnostics.Diagnosis btDisc = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA,
                true,
                XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接",
                false,
                false,
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(rw6Disconnected), miHealthOk,
                        null, null, Collections.<String>emptyList(), true, "1.0.1", "REDMI Watch 6"));
        assertEquals(WearConnectionDiagnostics.Verdict.VELA_XMS_EMPTY_BT_DISCONNECTED, btDisc.verdict());
        assertTrue(btDisc.headline().contains("当前未连接"));
        assertTrue(btDisc.detail().contains("重配对后设备尚未回连"));

        // 2. Xiaomi Watch 5 (Wear OS) bound in Mi Fitness -> directs user to Android Watch SPP mode + APK
        WearConnectionDiagnostics.ObservedWearablePeer watch5 =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "Xiaomi Watch 5", "AA:BB", true, true, false, "CLASSIC",
                        WearConnectionDiagnostics.PeerFamily.XIAOMI_ANDROID_WATCH);
        WearConnectionDiagnostics.Diagnosis wearOsMismatch = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA,
                true,
                XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接",
                false,
                false,
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(watch5), miHealthOk,
                        null, null, Collections.<String>emptyList(), false, "", ""));
        assertEquals(WearConnectionDiagnostics.Verdict.CHANNEL_MISMATCH_XIAOMI_ANDROID_WATCH,
                wearOsMismatch.verdict());
        assertTrue(wearOsMismatch.detail().contains("安卓手表（蓝牙直连）"));

        // 3. Closed-RTOS model (Xiaomi Smart Band 8 standard) -> clear unsupported verdict
        WearConnectionDiagnostics.ObservedWearablePeer band8 =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "Xiaomi Smart Band 8", "CC:DD", true, true, true, "LE",
                        WearConnectionDiagnostics.PeerFamily.UNSUPPORTED_XIAOMI_RTOS);
        WearConnectionDiagnostics.Diagnosis unsupported = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA,
                true,
                XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接",
                false,
                false,
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(band8), miHealthOk,
                        null, null, Collections.<String>emptyList(), false, "", ""));
        assertEquals(WearConnectionDiagnostics.Verdict.DEVICE_UNSUPPORTED_XIAOMI_RTOS, unsupported.verdict());
        assertTrue(unsupported.headline().contains("封闭轻智能固件"));

        // 4. vivo WATCH GT paired while user selected Xiaomi Vela mode
        WearConnectionDiagnostics.ObservedWearablePeer vivoGt =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "vivo WATCH GT", "EE:FF", true, false, true, "LE",
                        WearConnectionDiagnostics.PeerFamily.BLUEOS_WATCH);
        WearConnectionDiagnostics.Diagnosis blueMismatch = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA,
                true,
                XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接",
                false,
                false,
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(vivoGt), miHealthOk,
                        null, null, Collections.<String>emptyList(), false, "", ""));
        assertEquals(WearConnectionDiagnostics.Verdict.CHANNEL_MISMATCH_BLUEOS_WATCH, blueMismatch.verdict());
        assertTrue(blueMismatch.detail().contains("蓝河手表（vivo / iQOO）"));
    }

    @Test
    public void matchesCompetingToolsAndEmbedsSanitizedRadarIntoWearablePeerSection() {
        assertEquals("表盘自定义工具",
                WearConnectionDiagnostics.matchCompetingVelaToolName("com.bandbbs.watchface", "表盘工具"));
        assertEquals("AstroBox",
                WearConnectionDiagnostics.matchCompetingVelaToolName("com.example.tool", "AstroBox"));
        assertEquals("OronBox",
                WearConnectionDiagnostics.matchCompetingVelaToolName("cn.oron.oronbox", "OronBox"));
        assertEquals("",
                WearConnectionDiagnostics.matchCompetingVelaToolName("com.xiangan.watch4manager", "Watch 4 快应用管理"));
        assertEquals("",
                WearConnectionDiagnostics.matchCompetingVelaToolName(AppUpdater.INSTALLER_PACKAGE, "车控安装助手"));

        assertEquals("F9:45", WearConnectionDiagnostics.maskAddressSuffix("aa:bb:cc:dd:f9:45"));

        WearConnectionDiagnostics.ObservedWearablePeer piiNamedPeer =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "REDMI Watch 5 粤B12345D",
                        "F9:45",
                        true,
                        true,
                        false,
                        "CLASSIC",
                        WearConnectionDiagnostics.PeerFamily.VELA_V2);
        WearConnectionDiagnostics.CompanionAppSnapshot mi =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.mi.health", "小米运动健康", true, "3.62.0", 36200L, true, true, false);
        WearConnectionDiagnostics.RuntimeSnapshot snap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Arrays.asList(piiNamedPeer), mi, null, null,
                        Arrays.asList("表盘自定义工具", "AstroBox"), false, "", "");
        WearConnectionDiagnostics.Diagnosis diag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.EMPTY,
                "等待手环连接", false, false, snap);

        String peerSection = WearDiagnostics.formatWearablePeerSection(
                WearDeviceMode.XIAOMI_VELA,
                new WearVersionTracker.Snapshot("", WearVersionTracker.LABEL_VELA, false, "1.0.1", "REDMI Watch 5", false),
                Collections.<String>emptyList(),
                "经典 · 日景",
                false,
                "",
                false,
                "",
                "",
                WearConnectionDiagnostics.formatDiagnosticSection(snap, diag));

        assertTrue(peerSection.contains("系统蓝牙穿戴雷达:"));
        assertTrue(peerSection.contains("[PLATE_REDACTED]"));
        assertFalse(peerSection.contains("粤B12345D"));
        assertTrue(peerSection.contains("**:**:**:**:F9:45"));
    }
}
